import { sendLivePush } from "../_shared/live-push.ts";
import { createClient } from "npm:@supabase/supabase-js@2.121.0";
import { AccessToken } from "npm:livekit-server-sdk@2.21.0";
import { HeadObjectCommand, GetObjectCommand } from "npm:@aws-sdk/client-s3@3.850.0";
import { getSignedUrl } from "npm:@aws-sdk/s3-request-presigner@3.850.0";
import { getStorageConnection, finalizeStorageReservation, releaseStorageReservation, deleteAllStorageObjectVersions } from "../_shared/b2-storage.ts";

const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, x-client-info, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};
const reply = (status: number, body: unknown) => new Response(JSON.stringify(body), {
  status, headers: { ...cors, "Content-Type": "application/json" },
});
const uuid = (v: unknown) => typeof v === "string" && /^[0-9a-f-]{36}$/i.test(v);
const LIVEKIT = () => {
  const url = Deno.env.get("LIVEKIT_URL")?.trim();
  const key = Deno.env.get("LIVEKIT_API_KEY")?.trim();
  const secret = Deno.env.get("LIVEKIT_API_SECRET")?.trim();
  if (!url || !key || !secret || !/^wss:\/\//i.test(url)) throw new Error("livekit_not_configured");
  return { http: url.replace(/^wss:/i, "https:").replace(/^ws:/i, "http:"), key, secret };
};
async function liveKitRequest(config: ReturnType<typeof LIVEKIT>, method: string, payload: unknown) {
  const token = new AccessToken(config.key, config.secret, { identity: "sephloop-replay-service", ttl: "2m" });
  token.addGrant({ roomRecord: true });
  const response = await fetch(`${config.http}/twirp/livekit.Egress/${method}`, {
    method: "POST",
    headers: { Authorization: `Bearer ${await token.toJwt()}`, "Content-Type": "application/json" },
    body: JSON.stringify(payload),
  });
  const data = await response.json().catch(() => ({}));
  if (!response.ok) throw new Error(`egress_${method.toLowerCase()}_failed_${response.status}`);
  return data as Record<string, any>;
}
async function canView(admin: any, stream: any, userId: string) {
  const { data: ban, error: banError } = await admin.from("live_bans").select("user_id")
    .eq("stream_id", stream.id).eq("user_id", userId).maybeSingle();
  if (banError) throw banError;
  if (ban) return false;
  if (stream.host_id === userId) return true;
  const { data: moderator, error: moderatorError } = await admin.from("live_moderators")
    .select("user_id").eq("stream_id", stream.id).eq("user_id", userId).maybeSingle();
  if (moderatorError) throw moderatorError;
  const { data: guest, error: guestError } = await admin.from("live_guest_requests")
    .select("guest_id").eq("stream_id", stream.id).eq("guest_id", userId).eq("status", "approved").maybeSingle();
  if (guestError) throw guestError;
  if (moderator || guest) return true;
  if (stream.visibility === "private") return false;
  if (stream.visibility === "followers") {
    const { data, error } = await admin.from("follows").select("follower_id")
      .eq("follower_id", userId).eq("following_id", stream.host_id).maybeSingle();
    if (error) throw error;
    return !!data;
  }
  return true;
}
Deno.serve(async (request) => {
  if (request.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (request.method !== "POST") return reply(405, { error: "method_not_allowed" });
  let reservationId: string | null = null;
  try {
    const url = Deno.env.get("SUPABASE_URL");
    const anon = Deno.env.get("SUPABASE_ANON_KEY");
    const service = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
    const authorization = request.headers.get("Authorization");
    if (!url || !anon || !service || !authorization) return reply(401, { error: "unauthorized" });
    const userClient = createClient(url, anon, { global: { headers: { Authorization: authorization } }, auth: { persistSession: false, autoRefreshToken: false } });
    const { data: auth, error: authError } = await userClient.auth.getUser();
    if (authError || !auth.user) return reply(401, { error: "unauthorized" });
    const user = auth.user;
    const admin = createClient(url, service, { auth: { persistSession: false, autoRefreshToken: false } });
    const body = await request.json();
    const action = String(body?.action ?? "");
    const streamId = String(body?.stream_id ?? body?.replay_id ?? "");
    if (action === "list_my_replays") {
      const { data, error } = await admin.from("live_replays")
        .select("id,stream_id,status,size_bytes,duration_ms,created_at,ready_at")
        .eq("host_id", user.id)
        .order("created_at", { ascending: false }).limit(50);
      if (error) throw error;
      return reply(200, { replays: data ?? [] });
    }
    if (!uuid(streamId)) return reply(400, { error: "invalid_id" });

    if (action === "start_recording") {
      const { data: stream, error } = await admin.from("live_streams")
        .select("id,host_id,room_name,status,title").eq("id", streamId).maybeSingle();
      if (error) throw error;
      if (!stream || stream.status !== "live") return reply(404, { error: "live_stream_not_found" });
      if (stream.host_id !== user.id) return reply(403, { error: "host_only_action" });
      const config = LIVEKIT();
      const { data: existing, error: existingError } = await admin.from("live_replays")
        .select("id,status").eq("stream_id", streamId).maybeSingle();
      if (existingError) throw existingError;
      if (existing && !["failed","deleted"].includes(existing.status)) {
        return reply(409, { error: "recording_already_exists", replay: existing });
      }
      if (existing) {
        const { error: removeOldError } = await admin.from("live_replays").delete().eq("id", existing.id);
        if (removeOldError) throw removeOldError;
      }
      const reserved = await admin.rpc("reserve_b2_storage", {
        p_requested_bytes: 3221225472,
        p_video_id: null,
        p_expires_at: new Date(Date.now() + 6 * 60 * 60 * 1000).toISOString(),
      });
      if (reserved.error) throw new Error("replay_storage_capacity_unavailable");
      const allocation = Array.isArray(reserved.data) ? reserved.data[0] : reserved.data;
      if (!allocation?.reservation_id || !allocation?.storage_account_id) throw new Error("replay_storage_reservation_incomplete");
      reservationId = allocation.reservation_id;
      const storage = await getStorageConnection(admin, allocation.storage_account_id);
      const prefix = storage.account.credential_prefix;
      const primary = storage.account.account_code === "b2_primary";
      const accessKey = Deno.env.get(primary ? "B2_KEY_ID" : `${prefix}_KEY_ID`);
      const secretKey = Deno.env.get(primary ? "B2_APPLICATION_KEY" : `${prefix}_APPLICATION_KEY`);
      if (!accessKey || !secretKey) throw new Error("replay_storage_credentials_missing");
      const replayId = crypto.randomUUID();
      const objectKey = `live-replays/${user.id}/${replayId}.mp4`;
      const { data: replay, error: insertError } = await admin.from("live_replays").insert({
        id: replayId, stream_id: streamId, host_id: user.id,
        storage_account_id: allocation.storage_account_id, reservation_id: reservationId,
        object_key: objectKey, status: "reserved",
      }).select("id,status").single();
      if (insertError) throw insertError;
      let egressId: string | null = null;
      try {
        const egress = await liveKitRequest(config, "StartEgress", {
          room_name: stream.room_name,
          template: { layout: "speaker" },
          preset: "PORTRAIT_H264_720P_30",
          outputs: [{
            file: { filepath: objectKey, file_type: "MP4", disable_manifest: true },
            storage: { s3: {
              access_key: accessKey, secret: secretKey, bucket: storage.bucket,
              region: storage.region, endpoint: storage.endpoint, force_path_style: true,
            } },
          }],
        });
        egressId = typeof egress.egress_id === "string" ? egress.egress_id : null;
        if (!egressId) throw new Error("egress_id_missing");
        const { error: updateError } = await admin.from("live_replays").update({
          egress_id: egressId, status: "recording", started_at: new Date().toISOString(), updated_at: new Date().toISOString(),
        }).eq("id", replay.id);
        if (updateError) throw updateError;
        return reply(200, { replay_id: replay.id, status: "recording" });
      } catch (error) {
        if (egressId) {
          await liveKitRequest(config, "StopEgress", { egress_id: egressId }).catch((stopError) => {
            console.warn("could not stop Egress after replay state persistence failed", stopError);
          });
          const { error: recoveryError } = await admin.from("live_replays").update({
            egress_id: egressId, status: "processing", started_at: new Date().toISOString(), updated_at: new Date().toISOString(),
            failure_code: "egress_start_state_recovery",
          }).eq("id", replay.id);
          if (!recoveryError) {
            reservationId = null;
            return reply(202, { replay_id: replay.id, status: "processing" });
          }
        }
        await admin.from("live_replays").update({ status: "failed", failure_code: "egress_start_failed", updated_at: new Date().toISOString() }).eq("id", replay.id);
        await releaseStorageReservation(admin, reservationId);
        reservationId = null;
        throw error;
      }
    }

    if (action === "stop_stream_recording") {
      const { data: activeReplay, error: activeReplayError } = await admin.from("live_replays")
        .select("id,host_id,egress_id,status").eq("stream_id", streamId).maybeSingle();
      if (activeReplayError) throw activeReplayError;
      if (!activeReplay) return reply(200, { status: "none" });
      if (activeReplay.host_id !== user.id) return reply(403, { error: "host_only_action" });
      if (["recording", "processing"].includes(activeReplay.status) && activeReplay.egress_id) {
        await liveKitRequest(LIVEKIT(), "StopEgress", { egress_id: activeReplay.egress_id })
          .catch((stopError) => console.warn("Egress may already be stopped; continuing replay sync", stopError));
        const { error: updateError } = await admin.from("live_replays")
          .update({ status: "processing", updated_at: new Date().toISOString() }).eq("id", activeReplay.id);
        if (updateError) throw updateError;
      }
      return reply(200, { replay_id: activeReplay.id, status: "processing" });
    }
    const { data: replay, error: replayError } = await admin.from("live_replays")
      .select("id,stream_id,host_id,storage_account_id,reservation_id,object_key,egress_id,status,started_at,updated_at")
      .eq(action === "list_replays" ? "stream_id" : "id", streamId).maybeSingle();
    if (action === "list_replays") {
      const { data: stream, error: streamError } = await admin.from("live_streams")
        .select("id,host_id,visibility").eq("id", streamId).maybeSingle();
      if (streamError) throw streamError;
      if (!stream || !await canView(admin, stream, user.id)) return reply(403, { error: "live_stream_private" });
      let replayQuery = admin.from("live_replays")
        .select("id,stream_id,status,size_bytes,duration_ms,created_at,ready_at")
        .eq("stream_id", streamId);
      if (stream.host_id !== user.id) replayQuery = replayQuery.eq("status", "ready");
      const { data, error } = await replayQuery.maybeSingle();
      if (error) throw error;
      return reply(200, { replay: data ?? null });
    }
    if (replayError) throw replayError;
    if (!replay) return reply(404, { error: "replay_not_found" });
    const { data: stream, error: streamError } = await admin.from("live_streams")
      .select("id,host_id,visibility").eq("id", replay.stream_id).maybeSingle();
    if (streamError) throw streamError;
    if (!stream || !await canView(admin, stream, user.id)) return reply(403, { error: "live_stream_private" });
    if (action === "stop_recording") {
      if (replay.host_id !== user.id) return reply(403, { error: "host_only_action" });
      if (!["recording", "processing"].includes(replay.status) || !replay.egress_id) {
        return reply(409, { error: "recording_not_active" });
      }
      await liveKitRequest(LIVEKIT(), "StopEgress", { egress_id: replay.egress_id })
        .catch((stopError) => console.warn("Egress may already be stopped; continuing replay sync", stopError));
      const { error: updateError } = await admin.from("live_replays")
        .update({ status: "processing", updated_at: new Date().toISOString() }).eq("id", replay.id);
      if (updateError) throw updateError;
      return reply(200, { status: "processing" });
    }
    if (action === "sync_replay") {
      if (replay.host_id !== user.id) return reply(403, { error: "host_only_action" });
      if (!replay.egress_id || !["recording","processing"].includes(replay.status)) return reply(409, { error: "replay_not_syncable" });
      const egress = await liveKitRequest(LIVEKIT(), "ListEgress", {});
      const active = egress.items ?? egress.egresses ?? [];
      const info = active.find((item: any) => item.egress_id === replay.egress_id);
      if (info) {
        const status = String(info.status ?? "");
        if (["EGRESS_FAILED","EGRESS_ABORTED","4","5"].includes(status)) {
          const storage = await getStorageConnection(admin, replay.storage_account_id);
          await deleteAllStorageObjectVersions(storage, replay.object_key).catch(() => 0);
          await releaseStorageReservation(admin, replay.reservation_id);
          await admin.from("live_replays").update({ status: "failed", failure_code: "egress_failed", updated_at: new Date().toISOString() }).eq("id", replay.id);
          return reply(200, { status: "failed" });
        }
        if (!["EGRESS_COMPLETE", "EGRESS_LIMIT_REACHED", "3", "6"].includes(status)) {
          return reply(200, { status: "recording" });
        }
      }
      // ListEgress normally returns active jobs only. If a completed result is present, verify the final B2 object.
      const storage = await getStorageConnection(admin, replay.storage_account_id);
      let head;
      try {
        head = await storage.client.send(new HeadObjectCommand({ Bucket: storage.bucket, Key: replay.object_key }));
      } catch (headError) {
        const statusCode = (headError as any)?.$metadata?.httpStatusCode;
        if (statusCode !== 404) throw headError;
        const processingSince = Date.parse(replay.updated_at ?? replay.started_at ?? "");
        const uploadGraceMs = 30 * 60 * 1000;
        if (replay.status === "recording") {
          const { error: processingError } = await admin.from("live_replays").update({
            status: "processing", updated_at: new Date().toISOString(),
          }).eq("id", replay.id);
          if (processingError) throw processingError;
          return reply(200, { status: "processing" });
        }
        if (Number.isFinite(processingSince) && Date.now() - processingSince < uploadGraceMs) {
          return reply(200, { status: "processing" });
        }
        await releaseStorageReservation(admin, replay.reservation_id);
        await admin.from("live_replays").update({
          status: "failed", failure_code: "egress_finished_without_object", updated_at: new Date().toISOString(),
        }).eq("id", replay.id);
        return reply(200, { status: "failed" });
      }
      const size = Number(head.ContentLength ?? 0);
      if (size <= 0) throw new Error("replay_object_empty");
      if (size > 3221225472) {
        await deleteAllStorageObjectVersions(storage, replay.object_key);
        await releaseStorageReservation(admin, replay.reservation_id);
        await admin.from("live_replays").update({
          status: "failed", failure_code: "replay_exceeded_reserved_capacity", updated_at: new Date().toISOString(),
        }).eq("id", replay.id);
        return reply(200, { status: "failed", error: "replay_exceeded_reserved_capacity" });
      }
      const contentType = head.ContentType ?? "video/mp4";
      let reservationStatus: string | null = null;
      if (replay.reservation_id) {
        const { data: reservation, error: reservationError } = await admin.from("storage_reservations")
          .select("status").eq("id", replay.reservation_id).maybeSingle();
        if (reservationError) throw reservationError;
        reservationStatus = reservation?.status ?? null;
      }
      const recordReplayObject = async () => {
        const { error: inventoryError } = await admin.rpc("record_b2_storage_object", {
          p_storage_account_id: replay.storage_account_id,
          p_object_key: replay.object_key,
          p_object_kind: "live_replay",
          p_size_bytes: size,
          p_content_type: contentType,
          p_video_id: null,
        });
        if (inventoryError) throw inventoryError;
      };
      if (!reservationStatus || reservationStatus === "expired" || reservationStatus === "released") {
        // A long-idle replay may outlive its reservation. Account the verified
        // B2 object directly without charging an already-released reservation.
        await recordReplayObject();
      } else if (reservationStatus === "reserved" || reservationStatus === "committed") {
        await finalizeStorageReservation(admin, replay.reservation_id, size, [{
          object_key: replay.object_key, object_kind: "live_replay", size_bytes: size,
          content_type: contentType,
        }]);
      } else {
        throw new Error("replay_storage_reservation_state_invalid");
      }
      const { error } = await admin.from("live_replays").update({
        status: "ready", size_bytes: size, duration_ms: Math.max(0, Date.now() - Date.parse(replay.started_at ?? new Date().toISOString())),
        ready_at: new Date().toISOString(), failure_code: null, updated_at: new Date().toISOString(),
      }).eq("id", replay.id);
      if (error) throw error;
      const { error: notificationError } = await admin.from("live_notifications").upsert({
        user_id: replay.host_id, actor_id: replay.host_id, stream_id: replay.stream_id, kind: "replay_ready",
        read_at: null, created_at: new Date().toISOString(),
      }, { onConflict: "user_id,stream_id,kind,actor_id" });
      if (notificationError) console.warn("replay-ready notification record failed", notificationError);
      await sendLivePush(admin, [replay.host_id], {
        title: "Your LIVE replay is ready",
        body: "Your recording has finished processing and is ready to watch.",
        data: { type: "live_replay_ready", stream_id: replay.stream_id, replay_id: replay.id },
      });
      return reply(200, { status: "ready" });
    }
    if (action === "playback_url") {
      if (replay.status !== "ready") return reply(409, { error: "replay_not_ready" });
      const storage = await getStorageConnection(admin, replay.storage_account_id);
      const signedUrl = await getSignedUrl(storage.client, new GetObjectCommand({
        Bucket: storage.bucket, Key: replay.object_key, ResponseContentType: "video/mp4",
      }), { expiresIn: 21600 });
      return reply(200, { playback_url: signedUrl, expires_in: 21600 });
    }
    return reply(400, { error: "unsupported_action" });
  } catch (error) {
    if (reservationId) {
      const url = Deno.env.get("SUPABASE_URL");
      const service = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
      if (url && service) {
        const admin = createClient(url, service);
        await releaseStorageReservation(admin, reservationId).catch(() => {});
      }
    }
    console.error("live-replays error", error);
    const message = error instanceof Error ? error.message : "internal_error";
    return reply(message.includes("livekit_not_configured") ? 503 : 500, { error: message });
  }
});
