import { sendLivePush } from "../_shared/live-push.ts";
import { createClient } from "npm:@supabase/supabase-js@2.121.0";
import { AccessToken, EgressClient } from "npm:livekit-server-sdk@2.21.0";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, x-client-info, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};
const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { ...corsHeaders, "Content-Type": "application/json" } });

function liveKitConfig() {
  const url = Deno.env.get("LIVEKIT_URL")?.trim();
  const key = Deno.env.get("LIVEKIT_API_KEY")?.trim();
  const secret = Deno.env.get("LIVEKIT_API_SECRET")?.trim();
  if (!url || !key || !secret) throw new Error("livekit_not_configured");
  if (!/^wss:\/\//i.test(url)) throw new Error("livekit_url_must_use_wss");
  return { url, key, secret };
}

async function mintToken(
  config: ReturnType<typeof liveKitConfig>,
  identity: string,
  displayName: string,
  roomName: string,
  role: "host" | "viewer" | "guest" | "moderator" | "muted_guest",
) {
  const token = new AccessToken(config.key, config.secret, {
    identity,
    name: displayName.slice(0, 64),
    ttl: "10m",
  });
  token.addGrant({
    roomJoin: true,
    room: roomName,
    canPublish: role === "host" || role === "guest",
    canPublishData: role === "host" || role === "guest",
    canSubscribe: true,
  });
  return await token.toJwt();
}

Deno.serve(async (request) => {
  if (request.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (request.method !== "POST") return json(405, { error: "method_not_allowed" });
  try {
    const supabaseUrl = Deno.env.get("SUPABASE_URL");
    const anonKey = Deno.env.get("SUPABASE_ANON_KEY");
    const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
    const authorization = request.headers.get("Authorization");
    if (!supabaseUrl || !anonKey || !serviceKey || !authorization) return json(401, { error: "unauthorized" });

    const userClient = createClient(supabaseUrl, anonKey, {
      global: { headers: { Authorization: authorization } },
      auth: { persistSession: false, autoRefreshToken: false },
    });
    const { data: authData, error: authError } = await userClient.auth.getUser();
    const user = authData.user;
    if (authError || !user) return json(401, { error: "unauthorized" });
    const admin = createClient(supabaseUrl, serviceKey, {
      auth: { persistSession: false, autoRefreshToken: false },
    });
    const body = await request.json();
    const action = String(body?.action ?? "");

    if (action === "list_live") {
      const staleCutoff = new Date(Date.now() - 90_000).toISOString();
      const now = new Date().toISOString();
      const { data: staleStreams, error: staleError } = await admin.from("live_streams")
        .select("id").eq("status", "live").lt("last_heartbeat_at", staleCutoff);
      if (staleError) throw staleError;
      const staleIds = (staleStreams ?? []).map((stream: any) => stream.id);
      if (staleIds.length) {
        const { error: expireError } = await admin.from("live_streams")
          .update({ status: "ended", ended_at: now, participant_count: 0 })
          .in("id", staleIds).eq("status", "live");
        if (expireError) throw expireError;
        const { error: participantsError } = await admin.from("live_stream_participants")
          .update({ left_at: now, last_seen_at: now })
          .in("stream_id", staleIds).is("left_at", null);
        if (participantsError) throw participantsError;

        const { data: staleReplays, error: replayError } = await admin.from("live_replays")
          .select("id,egress_id").in("stream_id", staleIds).eq("status", "recording");
        if (replayError) {
          console.warn("could not load stale LIVE recordings for cleanup", replayError);
        } else if (staleReplays?.length && Deno.env.get("LIVEKIT_URL") &&
          Deno.env.get("LIVEKIT_API_KEY") && Deno.env.get("LIVEKIT_API_SECRET")) {
          try {
            const config = liveKitConfig();
            const egress = new EgressClient(
              config.url.replace(/^wss:/i, "https:").replace(/^ws:/i, "http:"),
              config.key,
              config.secret,
            );
            for (const replay of staleReplays) {
              if (!replay.egress_id) continue;
              try {
                await egress.stopEgress(replay.egress_id);
                await admin.from("live_replays").update({ status: "processing", updated_at: new Date().toISOString() }).eq("id", replay.id);
              } catch (stopError) {
                console.warn("could not stop stale LIVE replay egress", stopError);
              }
            }
          } catch (cleanupError) {
            console.warn("stale LIVE replay cleanup unavailable", cleanupError);
          }
        }
      }
      const { data, error } = await admin.from("live_streams")
        .select("id,host_id,title,description,participant_count,created_at,visibility")
        .eq("status", "live").in("visibility", ["public", "followers"]).order("created_at", { ascending: false }).limit(50);
      if (error) throw error;
      const { data: follows, error: followsError } = await admin.from("follows")
        .select("following_id").eq("follower_id", user.id);
      if (followsError) throw followsError;
      const followed = new Set((follows ?? []).map((row: any) => row.following_id));
      const visible = (data ?? []).filter((stream: any) =>
        stream.visibility === "public" || stream.host_id === user.id || followed.has(stream.host_id));
      return json(200, { streams: visible });
    }

    if (action === "create_live") {
      const title = typeof body.title === "string" ? body.title.trim() : "";
      const description = typeof body.description === "string" ? body.description.trim() : "";
      const visibility = ["public", "followers", "private"].includes(String(body.visibility)) ? String(body.visibility) : "public";
      if (!title || title.length > 100 || description.length > 500) return json(400, { error: "invalid_stream_details" });
      const config = liveKitConfig();
      const roomName = `sephloop-${crypto.randomUUID()}`;
      const { data: stream, error } = await admin.from("live_streams").insert({
        host_id: user.id, room_name: roomName, title, description, visibility, status: "live", participant_count: 1, last_heartbeat_at: new Date().toISOString(),
      }).select("id,host_id,title,description,participant_count,created_at,visibility").single();
      if (error || !stream) throw error ?? new Error("stream_create_failed");
      const { error: participantError } = await admin.from("live_stream_participants").upsert({
        stream_id: stream.id, user_id: user.id, role: "host", joined_at: new Date().toISOString(),
        last_seen_at: new Date().toISOString(), left_at: null,
      });
      if (participantError) throw participantError;
      const { data: followers, error: followersError } = await admin.from("follows")
        .select("follower_id").eq("following_id", user.id);
      if (followersError) throw followersError;
      if (followers?.length && stream.visibility !== "private") {
        const { error: notificationError } = await admin.from("live_notifications").upsert(
          followers.map((follower: any) => ({
            user_id: follower.follower_id, actor_id: user.id, stream_id: stream.id, kind: "creator_live",
            read_at: null, created_at: new Date().toISOString(),
          })),
          { onConflict: "user_id,stream_id,kind,actor_id" },
        );
        if (notificationError) console.error("live creator notifications failed", notificationError);
        await sendLivePush(admin, followers.map((follower: any) => follower.follower_id), {
          title: "LIVE now",
          body: String(user.user_metadata?.display_name ?? "A creator you follow") + " started a LIVE stream.",
          data: { type: "creator_live", stream_id: stream.id },
        });
      }
      const participantToken = await mintToken(config, user.id, user.user_metadata?.display_name ?? "SephLoop creator", roomName, "host");
      return json(200, { stream, server_url: config.url, participant_token: participantToken, role: "host" });
    }

    if (action === "join_live") {
      const streamId = String(body.stream_id ?? "");
      if (!/^[0-9a-f-]{36}$/i.test(streamId)) return json(400, { error: "invalid_stream_id" });
      const config = liveKitConfig();
      const { data: stream, error } = await admin.from("live_streams")
        .select("id,host_id,title,description,room_name,participant_count,created_at,visibility")
        .eq("id", streamId).eq("status", "live").maybeSingle();
      if (error || !stream) return json(404, { error: "live_stream_not_found" });
      const { data: ban, error: banError } = await admin.from("live_bans").select("user_id")
        .eq("stream_id", stream.id).eq("user_id", user.id).maybeSingle();
      if (banError) throw banError;
      if (ban) return json(403, { error: "you_are_banned" });
      const { data: guestRequest, error: guestError } = await admin.from("live_guest_requests")
        .select("status,is_muted").eq("stream_id", stream.id).eq("guest_id", user.id).maybeSingle();
      if (guestError) throw guestError;
      const { data: moderator, error: moderatorError } = await admin.from("live_moderators")
        .select("user_id").eq("stream_id", stream.id).eq("user_id", user.id).maybeSingle();
      if (moderatorError) throw moderatorError;
      const { data: follow, error: followError } = stream.visibility === "followers" && stream.host_id !== user.id
        ? await admin.from("follows").select("follower_id").eq("follower_id", user.id).eq("following_id", stream.host_id).maybeSingle()
        : { data: true, error: null };
      if (followError) throw followError;
      const isHost = stream.host_id === user.id;
      const isApprovedGuest = guestRequest?.status === "approved";
      const isModerator = !!moderator;
      if (stream.visibility === "private" && !isHost && !isApprovedGuest && !isModerator) {
        return json(403, { error: "live_stream_private" });
      }
      if (stream.visibility === "followers" && !isHost && !isApprovedGuest && !isModerator && !follow) {
        return json(403, { error: "live_stream_followers_only" });
      }
      const role = isHost ? "host" : isApprovedGuest ? (guestRequest?.is_muted ? "muted_guest" : "guest") : isModerator ? "moderator" : "viewer";
      const participantRole = role === "host" ? "host" : role === "guest" ? "guest" : "viewer";
      if (isApprovedGuest) {
        const { count: guests, error: guestCountError } = await admin.from("live_guest_requests")
          .select("id", { count: "exact", head: true }).eq("stream_id", stream.id).eq("status", "approved");
        if (guestCountError) throw guestCountError;
        const { data: settings } = await admin.from("live_streams").select("max_guest_slots")
          .eq("id", stream.id).maybeSingle();
        if ((guests ?? 0) > (settings?.max_guest_slots ?? 3)) return json(409, { error: "guest_slots_full" });
      }
      const now = new Date().toISOString();
      const { error: participantError } = await admin.from("live_stream_participants").upsert({
        stream_id: stream.id, user_id: user.id, role: participantRole, joined_at: now, last_seen_at: now, left_at: null,
      });
      if (participantError) throw participantError;
      if (role === "host") await admin.from("live_streams").update({ last_heartbeat_at: now }).eq("id", stream.id);
      const recentCutoff = new Date(Date.now() - 60_000).toISOString();
      const { count, error: countError } = await admin.from("live_stream_participants")
        .select("user_id", { count: "exact", head: true })
        .eq("stream_id", stream.id).is("left_at", null).gt("last_seen_at", recentCutoff);
      if (countError) throw countError;
      await admin.from("live_streams").update({ participant_count: count ?? 1 }).eq("id", stream.id);
      const participantToken = await mintToken(config, user.id, user.user_metadata?.display_name ?? "SephLoop viewer", stream.room_name, role);
      return json(200, {
        stream: { id: stream.id, host_id: stream.host_id, title: stream.title, description: stream.description,
          participant_count: count ?? 1, created_at: stream.created_at },
        server_url: config.url, participant_token: participantToken, role,
      });
    }

    if (action === "heartbeat_live") {
      const streamId = String(body.stream_id ?? "");
      if (!/^[0-9a-f-]{36}$/i.test(streamId)) return json(400, { error: "invalid_stream_id" });
      const { data: stream, error } = await admin.from("live_streams")
        .select("id,host_id,status").eq("id", streamId).eq("status", "live").maybeSingle();
      if (error || !stream) return json(404, { error: "live_stream_not_found" });
      const now = new Date().toISOString();
      const { error: participantError } = await admin.from("live_stream_participants")
        .update({ last_seen_at: now }).eq("stream_id", streamId).eq("user_id", user.id).is("left_at", null);
      if (participantError) throw participantError;
      if (stream.host_id === user.id) {
        const { error: hostError } = await admin.from("live_streams")
          .update({ last_heartbeat_at: now }).eq("id", streamId).eq("host_id", user.id);
        if (hostError) throw hostError;
      }
      const recentCutoff = new Date(Date.now() - 60_000).toISOString();
      const { count, error: countError } = await admin.from("live_stream_participants")
        .select("user_id", { count: "exact", head: true })
        .eq("stream_id", streamId).is("left_at", null).gt("last_seen_at", recentCutoff);
      if (countError) throw countError;
      await admin.from("live_streams").update({ participant_count: count ?? 0 }).eq("id", streamId).eq("status", "live");
      return json(200, { heartbeat: true, participant_count: count ?? 0 });
    }

    if (action === "leave_live" || action === "end_live") {
      const streamId = String(body.stream_id ?? "");
      if (!/^[0-9a-f-]{36}$/i.test(streamId)) return json(400, { error: "invalid_stream_id" });
      const { data: stream, error: streamError } = await admin.from("live_streams")
        .select("id,host_id,status").eq("id", streamId).maybeSingle();
      if (streamError || !stream) return json(404, { error: "live_stream_not_found" });
      if (action === "end_live") {
        if (stream.host_id !== user.id) return json(403, { error: "host_only_action" });
        const endedAt = new Date().toISOString();
        const { error } = await admin.from("live_streams").update({ status: "ended", ended_at: endedAt, participant_count: 0 })
          .eq("id", streamId).eq("host_id", user.id);
        if (error) throw error;
        await admin.from("live_stream_participants").update({ left_at: endedAt, last_seen_at: endedAt })
          .eq("stream_id", streamId).is("left_at", null);
        const { data: replay } = await admin.from("live_replays")
          .select("id,egress_id,status").eq("stream_id", streamId).maybeSingle();
        if (replay?.status === "recording" && replay.egress_id) {
          try {
            const config = liveKitConfig();
            const egress = new EgressClient(config.url.replace(/^wss:/i, "https:").replace(/^ws:/i, "http:"), config.key, config.secret);
            await egress.stopEgress(replay.egress_id);
            await admin.from("live_replays").update({ status: "processing", updated_at: new Date().toISOString() }).eq("id", replay.id);
          } catch (stopError) {
            console.error("failed to stop LIVE replay egress after stream end", stopError);
          }
        }
        return json(200, { ended: true });
      }
      const leftAt = new Date().toISOString();
      const { error: participantLeaveError } = await admin.from("live_stream_participants")
        .update({ left_at: leftAt, last_seen_at: leftAt })
        .eq("stream_id", streamId).eq("user_id", user.id);
      if (participantLeaveError) throw participantLeaveError;
      const { error: guestLeaveError } = await admin.from("live_guest_requests")
        .update({ status: "left", updated_at: leftAt })
        .eq("stream_id", streamId).eq("guest_id", user.id).eq("status", "approved");
      if (guestLeaveError) throw guestLeaveError;
      const recentCutoff = new Date(Date.now() - 60_000).toISOString();
      const { count, error: countError } = await admin.from("live_stream_participants")
        .select("user_id", { count: "exact", head: true })
        .eq("stream_id", streamId).is("left_at", null).gt("last_seen_at", recentCutoff);
      if (countError) throw countError;
      const { error: participantCountError } = await admin.from("live_streams")
        .update({ participant_count: count ?? 0 }).eq("id", streamId).eq("status", "live");
      if (participantCountError) throw participantCountError;
      return json(200, { left: true });
    }

    return json(400, { error: "unsupported_action" });
  } catch (error) {
    const message = error instanceof Error ? error.message : "internal_error";
    if (message.startsWith("livekit_")) return json(503, { error: message });
    console.error("live-streams error", error);
    return json(500, { error: "internal_error" });
  }
});
