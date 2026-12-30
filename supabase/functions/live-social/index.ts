import { createClient } from "npm:@supabase/supabase-js@2.121.0";
import {
  EgressClient, EncodedFileOutput, S3Upload, RoomServiceClient,
} from "npm:livekit-server-sdk@2.21.0";
import { S3Client, HeadObjectCommand, GetObjectCommand } from "npm:@aws-sdk/client-s3@3.850.0";
import { getSignedUrl } from "npm:@aws-sdk/s3-request-presigner@3.850.0";

const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, x-client-info, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};
const reply = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { ...cors, "Content-Type": "application/json" } });
const liveHost = (url: string) => url.replace(/^wss:/i, "https:").replace(/^ws:/i, "http:");

function getS3(): S3Client | null {
  const endpoint = Deno.env.get("B2_ENDPOINT");
  const region = Deno.env.get("B2_REGION");
  const accessKeyId = Deno.env.get("B2_KEY_ID");
  const secretAccessKey = Deno.env.get("B2_APPLICATION_KEY");
  if (!endpoint || !region || !accessKeyId || !secretAccessKey) return null;
  return new S3Client({
    region, endpoint, forcePathStyle: true,
    credentials: { accessKeyId, secretAccessKey },
  });
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (req.method !== "POST") return reply(405, { error: "method_not_allowed" });

  try {
    const url = Deno.env.get("SUPABASE_URL");
    const anon = Deno.env.get("SUPABASE_ANON_KEY");
    const service = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
    const authorization = req.headers.get("Authorization");
    if (!url || !anon || !service || !authorization) return reply(401, { error: "unauthorized" });

    const auth = createClient(url, anon, {
      global: { headers: { Authorization: authorization } },
      auth: { persistSession: false, autoRefreshToken: false },
    });
    const { data: authData, error: authError } = await auth.auth.getUser();
    const user = authData.user;
    if (authError || !user) return reply(401, { error: "invalid_session" });

    const admin = createClient(url, service, { auth: { persistSession: false, autoRefreshToken: false } });
    const body = await req.json();
    const action = String(body.action ?? "");
    const me = user.id;
    const liveUrl = Deno.env.get("LIVEKIT_URL");
    const liveKey = Deno.env.get("LIVEKIT_API_KEY");
    const liveSecret = Deno.env.get("LIVEKIT_API_SECRET");
    const roomService = liveUrl && liveKey && liveSecret
      ? new RoomServiceClient(liveHost(liveUrl), liveKey, liveSecret)
      : null;
    const egress = liveUrl && liveKey && liveSecret
      ? new EgressClient(liveHost(liveUrl), liveKey, liveSecret)
      : null;

    const getSession = async (id: string) => {
      if (!/^[0-9a-f-]{36}$/i.test(id)) throw new Error("invalid_live_session_id");
      const { data, error } = await admin.from("live_sessions").select("*").eq("id", id).maybeSingle();
      if (error) throw error;
      if (!data) throw new Error("live_session_not_found");
      return data;
    };
    const isModerator = async (sessionId: string) => {
      const { data } = await admin.from("live_moderators").select("user_id")
        .eq("live_session_id", sessionId).eq("user_id", me).maybeSingle();
      return Boolean(data);
    };
    const requireHostOrModerator = async (session: Record<string, any>) => {
      const host = session.creator_id === me;
      const moderator = !host && await isModerator(session.id);
      if (!host && !moderator) throw new Error("moderation_permission_required");
      return { host, moderator };
    };
    const isBanned = async (sessionId: string) => {
      const { data } = await admin.from("live_bans").select("user_id")
        .eq("live_session_id", sessionId).eq("user_id", me).maybeSingle();
      return Boolean(data);
    };

    const assertCanView = async (session: Record<string, any>) => {
      if (session.creator_id === me || await isModerator(session.id)) return;
      if (session.visibility === "private") throw new Error("live_session_private");
      if (session.visibility === "followers") {
        const { data: follow, error } = await admin.from("follows").select("follower_id")
          .eq("follower_id", me).eq("following_id", session.creator_id).maybeSingle();
        if (error || !follow) throw new Error("live_session_followers_only");
      }
    };

    if (action === "discover_live") {
      const { data: follows, error: followsError } = await admin.from("follows")
        .select("following_id").eq("follower_id", me);
      if (followsError) throw followsError;
      const following = new Set((follows ?? []).map((f: { following_id: string }) => f.following_id));
      const { data: rows, error } = await admin.from("live_sessions")
        .select("id,creator_id,room_name,title,category,visibility,status,viewer_count,max_viewers,started_at")
        .eq("status", "live").in("visibility", ["public", "followers"])
        .order("started_at", { ascending: false }).limit(50);
      if (error) throw error;
      const visible = (rows ?? []).filter((row: Record<string, any>) =>
        row.visibility === "public" || following.has(row.creator_id) || row.creator_id === me);
      const ids = [...new Set(visible.map((row: Record<string, any>) => row.creator_id))];
      const { data: profiles } = ids.length
        ? await admin.from("profiles").select("id,username,display_name,avatar_url").in("id", ids)
        : { data: [] };
      const profileMap = new Map((profiles ?? []).map((p: Record<string, any>) => [p.id, p]));
      const sessions = visible.map((row: Record<string, any>) => ({
        ...row,
        viewer_count: Number(row.viewer_count ?? 0),
        creator: profileMap.get(row.creator_id) ?? null,
      }));
      return reply(200, { live_sessions: sessions });
    }

    if (action === "request_guest") {
      const session = await getSession(String(body.live_session_id ?? ""));
      if (session.status !== "live") return reply(409, { error: "live_session_ended" });
      if (session.creator_id === me) return reply(400, { error: "creator_already_on_stage" });
      if (await isBanned(session.id)) return reply(403, { error: "removed_from_live" });
      if (session.visibility === "private") return reply(403, { error: "live_session_private" });
      if (session.visibility === "followers") {
        const { data: follow } = await admin.from("follows").select("follower_id")
          .eq("follower_id", me).eq("following_id", session.creator_id).maybeSingle();
        if (!follow) return reply(403, { error: "live_session_followers_only" });
      }
      const { data: existing } = await admin.from("live_guest_requests").select("id,status")
        .eq("live_session_id", session.id).eq("guest_id", me).maybeSingle();
      if (existing?.status === "approved") return reply(200, { status: "approved" });
      if (existing?.status === "pending") return reply(200, { status: "pending" });
      const { data, error } = await admin.from("live_guest_requests").upsert({
        live_session_id: session.id, guest_id: me, status: "pending", updated_at: new Date().toISOString(),
      }, { onConflict: "live_session_id,guest_id" }).select("id,status").single();
      if (error) throw error;
      await admin.from("live_notifications").upsert({
        user_id: session.creator_id, actor_id: me, live_session_id: session.id, kind: "guest_request",
      }, { onConflict: "user_id,live_session_id,kind", ignoreDuplicates: true });
      return reply(200, { request: data });
    }

    if (action === "guest_status") {
      const session = await getSession(String(body.live_session_id ?? ""));
      const { data } = await admin.from("live_guest_requests").select("status")
        .eq("live_session_id", session.id).eq("guest_id", me).maybeSingle();
      return reply(200, { status: data?.status ?? "none" });
    }

    if (action === "list_guest_requests") {
      const session = await getSession(String(body.live_session_id ?? ""));
      await requireHostOrModerator(session);
      const { data, error } = await admin.from("live_guest_requests")
        .select("id,guest_id,status,created_at,is_muted").eq("live_session_id", session.id)
        .in("status", ["pending", "approved"]).order("created_at", { ascending: true });
      if (error) throw error;
      const ids = [...new Set((data ?? []).map((r: Record<string, any>) => r.guest_id))];
      const { data: profiles } = ids.length
        ? await admin.from("profiles").select("id,username,display_name,avatar_url").in("id", ids)
        : { data: [] };
      const profileMap = new Map((profiles ?? []).map((p: Record<string, any>) => [p.id, p]));
      const { data: moderatorRows } = await admin.from("live_moderators").select("user_id")
        .eq("live_session_id", session.id);
      const moderatorIds = new Set((moderatorRows ?? []).map((m: { user_id: string }) => m.user_id));
      return reply(200, { requests: (data ?? []).map((r: Record<string, any>) => ({
        ...r, profile: profileMap.get(r.guest_id) ?? null, is_moderator: moderatorIds.has(r.guest_id),
      })) });
    }

    if (action === "approve_guest" || action === "reject_guest") {
      const session = await getSession(String(body.live_session_id ?? ""));
      await requireHostOrModerator(session);
      const guestId = String(body.guest_id ?? "");
      if (!/^[0-9a-f-]{36}$/i.test(guestId)) return reply(400, { error: "invalid_guest_id" });
      if (action === "approve_guest") {
        const { count, error: countError } = await admin.from("live_guest_requests")
          .select("id", { count: "exact", head: true })
          .eq("live_session_id", session.id).eq("status", "approved");
        if (countError) throw countError;
        if ((count ?? 0) >= Number(session.max_guest_slots ?? 3)) return reply(409, { error: "guest_stage_full" });
      }
      const nextStatus = action === "approve_guest" ? "approved" : "rejected";
      const { data, error } = await admin.from("live_guest_requests").update({
        status: nextStatus, updated_at: new Date().toISOString(),
      }).eq("live_session_id", session.id).eq("guest_id", guestId).eq("status", "pending")
        .select("guest_id,status").maybeSingle();
      if (error) throw error;
      if (!data) return reply(404, { error: "guest_request_not_found" });
      if (nextStatus === "approved") {
        await admin.from("live_notifications").upsert({
          user_id: guestId, actor_id: me, live_session_id: session.id, kind: "guest_approved",
        }, { onConflict: "user_id,live_session_id,kind", ignoreDuplicates: true });
      }
      return reply(200, { guest: data });
    }

    if (action === "leave_guest") {
      const session = await getSession(String(body.live_session_id ?? ""));
      const { error } = await admin.from("live_guest_requests").update({
        status: "removed", updated_at: new Date().toISOString(),
      }).eq("live_session_id", session.id).eq("guest_id", me).eq("status", "approved");
      if (error) throw error;
      return reply(200, { status: "removed" });
    }

    if (action === "kick_guest") {
      const session = await getSession(String(body.live_session_id ?? ""));
      await requireHostOrModerator(session);
      const guestId = String(body.guest_id ?? "");
      if (guestId === session.creator_id || guestId === me) return reply(400, { error: "invalid_guest_target" });
      const { error } = await admin.from("live_guest_requests").update({
        status: "removed", updated_at: new Date().toISOString(),
      }).eq("live_session_id", session.id).eq("guest_id", guestId);
      if (error) throw error;
      await admin.from("live_bans").upsert({
        live_session_id: session.id, user_id: guestId, reason: "Removed by Live host or moderator", banned_by: me,
      });
      if (roomService) await roomService.removeParticipant(session.room_name, guestId).catch(() => {});
      return reply(200, { removed: true });
    }

    if (action === "mute_guest") {
      const session = await getSession(String(body.live_session_id ?? ""));
      await requireHostOrModerator(session);
      if (!roomService) return reply(503, { error: "live_server_not_configured" });
      const guestId = String(body.guest_id ?? "");
      const participant = await roomService.getParticipant(session.room_name, guestId);
      const audioTrack = participant.tracks?.find((track: Record<string, any>) =>
        track.type === "AUDIO" || track.type === 0);
      if (!audioTrack) return reply(404, { error: "guest_audio_track_not_found" });
      await roomService.mutePublishedTrack(session.room_name, guestId, audioTrack.sid, body.muted !== false);
      await admin.from("live_guest_requests").update({ is_muted: body.muted !== false })
        .eq("live_session_id", session.id).eq("guest_id", guestId).eq("status", "approved");
      return reply(200, { muted: body.muted !== false });
    }

    if (action === "set_moderator") {
      const session = await getSession(String(body.live_session_id ?? ""));
      if (session.creator_id !== me) return reply(403, { error: "only_host_can_manage_moderators" });
      const targetId = String(body.user_id ?? "");
      if (!/^[0-9a-f-]{36}$/i.test(targetId) || targetId === me) return reply(400, { error: "invalid_moderator" });
      if (body.enabled === false) {
        const { error } = await admin.from("live_moderators").delete()
          .eq("live_session_id", session.id).eq("user_id", targetId);
        if (error) throw error;
      } else {
        const { error } = await admin.from("live_moderators").upsert({
          live_session_id: session.id, user_id: targetId, granted_by: me,
        });
        if (error) throw error;
        await admin.from("live_notifications").upsert({
          user_id: targetId, actor_id: me, live_session_id: session.id, kind: "moderator_added",
          read_at: null,
        }, { onConflict: "user_id,live_session_id,kind" });
      }
      return reply(200, { updated: true });
    }

    if (action === "send_comment") {
      const session = await getSession(String(body.live_session_id ?? ""));
      if (session.status !== "live") return reply(409, { error: "live_session_ended" });
      await assertCanView(session);
      if (await isBanned(session.id)) return reply(403, { error: "removed_from_live" });
      const text = String(body.body ?? "").trim().replace(/[\u0000-\u0008\u000B\u000C\u000E-\u001F]/g, "").slice(0, 500);
      if (!text) return reply(400, { error: "comment_required" });
      const { data: previous } = await admin.from("live_comments").select("created_at")
        .eq("live_session_id", session.id).eq("user_id", me)
        .order("created_at", { ascending: false }).limit(1).maybeSingle();
      const slowMode = Number(session.slow_mode_seconds ?? 2);
      if (previous && slowMode > 0 && Date.now() - new Date(previous.created_at).getTime() < slowMode * 1000) {
        return reply(429, { error: "live_slow_mode", retry_after_seconds: slowMode });
      }
      const { data: profile } = await admin.from("profiles")
        .select("username,display_name,avatar_url").eq("id", me).maybeSingle();
      const { data, error } = await admin.from("live_comments").insert({
        live_session_id: session.id, user_id: me, body: text,
        sender_name: profile?.display_name ?? profile?.username ?? "Viewer",
        sender_username: profile?.username ?? "",
      }).select("id,user_id,body,created_at,sender_name,sender_username").single();
      if (error) throw error;
      return reply(200, { comment: { ...data, profile } });
    }

    if (action === "list_comments") {
      const session = await getSession(String(body.live_session_id ?? ""));
      await assertCanView(session);
      const { data, error } = await admin.from("live_comments").select("id,user_id,body,created_at,sender_name,sender_username")
        .eq("live_session_id", session.id).eq("is_hidden", false)
        .order("created_at", { ascending: false }).limit(60);
      if (error) throw error;
      const ids = [...new Set((data ?? []).map((c: Record<string, any>) => c.user_id))];
      const { data: profiles } = ids.length
        ? await admin.from("profiles").select("id,username,display_name,avatar_url").in("id", ids)
        : { data: [] };
      const profileMap = new Map((profiles ?? []).map((p: Record<string, any>) => [p.id, p]));
      return reply(200, {
        comments: (data ?? []).reverse().map((c: Record<string, any>) => ({
          ...c, profile: profileMap.get(c.user_id) ?? null,
        })),
      });
    }

    if (action === "live_stats") {
      const session = await getSession(String(body.live_session_id ?? ""));
      await assertCanView(session);
      let viewerCount = Number(session.viewer_count ?? 0);
      let reactionCount = Number(session.reaction_count ?? 0);
      if (session.creator_id === me && roomService) {
        try {
          const participants = await roomService.listParticipants(session.room_name);
          const { count: guests } = await admin.from("live_guest_requests")
            .select("id", { count: "exact", head: true })
            .eq("live_session_id", session.id).eq("status", "approved");
          viewerCount = Math.max(0, participants.length - 1 - (guests ?? 0));
          const { count: reactions } = await admin.from("live_reactions")
            .select("id", { count: "exact", head: true }).eq("live_session_id", session.id);
          reactionCount = reactions ?? reactionCount;
          await admin.from("live_sessions").update({
            viewer_count: viewerCount, reaction_count: reactionCount,
          }).eq("id", session.id);
        } catch (statsError) {
          console.warn("Could not refresh Live audience stats", statsError);
        }
      }
      return reply(200, { viewer_count: viewerCount, reaction_count: reactionCount });
    }

    if (action === "react") {
      const session = await getSession(String(body.live_session_id ?? ""));
      if (session.status !== "live") return reply(409, { error: "live_session_ended" });
      await assertCanView(session);
      if (await isBanned(session.id)) return reply(403, { error: "removed_from_live" });
      const emoji = String(body.emoji ?? "❤️");
      if (!["❤️", "👏", "😂", "🔥", "💜"].includes(emoji)) return reply(400, { error: "invalid_reaction" });
      const { data: previous } = await admin.from("live_reactions").select("created_at")
        .eq("live_session_id", session.id).eq("user_id", me)
        .order("created_at", { ascending: false }).limit(1).maybeSingle();
      if (previous && Date.now() - new Date(previous.created_at).getTime() < 700) {
        return reply(429, { error: "reaction_rate_limited" });
      }
      const { error } = await admin.from("live_reactions").insert({
        live_session_id: session.id, user_id: me, emoji,
      });
      if (error) throw error;
      return reply(200, { sent: true });
    }


    if (action === "send_gift") {
      const session = await getSession(String(body.live_session_id ?? ""));
      if (session.status !== "live") return reply(409, { error: "live_session_ended" });
      await assertCanView(session);
      if (await isBanned(session.id)) return reply(403, { error: "removed_from_live" });
      const giftCode = String(body.gift_code ?? "");
      if (!["heart", "flower", "star", "fire", "crown"].includes(giftCode)) {
        return reply(400, { error: "invalid_gift" });
      }
      const { data: previous } = await admin.from("live_gifts").select("created_at")
        .eq("live_session_id", session.id).eq("sender_id", me)
        .order("created_at", { ascending: false }).limit(1).maybeSingle();
      if (previous && Date.now() - new Date(previous.created_at).getTime() < 1500) {
        return reply(429, { error: "gift_rate_limited" });
      }
      const { data, error } = await admin.from("live_gifts").insert({
        live_session_id: session.id, sender_id: me, gift_code: giftCode,
      }).select("id,sender_id,gift_code,created_at").single();
      if (error) throw error;
      const { data: profile } = await admin.from("profiles")
        .select("username,display_name").eq("id", me).maybeSingle();
      return reply(200, { gift: { ...data, profile } });
    }

    if (action === "list_gifts") {
      const session = await getSession(String(body.live_session_id ?? ""));
      await assertCanView(session);
      const { data, error } = await admin.from("live_gifts")
        .select("id,sender_id,gift_code,created_at,sender_name,sender_username")
        .eq("live_session_id", session.id)
        .order("created_at", { ascending: false }).limit(20);
      if (error) throw error;
      const ids = [...new Set((data ?? []).map((g: Record<string, any>) => g.sender_id))];
      const { data: profiles } = ids.length
        ? await admin.from("profiles").select("id,username,display_name").in("id", ids)
        : { data: [] };
      const profileMap = new Map((profiles ?? []).map((p: Record<string, any>) => [p.id, p]));
      return reply(200, { gifts: (data ?? []).reverse().map((g: Record<string, any>) => ({
        ...g, profile: profileMap.get(g.sender_id) ?? null,
      })) });
    }

    if (action === "hide_comment") {
      const session = await getSession(String(body.live_session_id ?? ""));
      await requireHostOrModerator(session);
      const commentId = String(body.comment_id ?? "");
      const { error } = await admin.from("live_comments").update({ is_hidden: true })
        .eq("id", commentId).eq("live_session_id", session.id);
      if (error) throw error;
      return reply(200, { hidden: true });
    }

    if (action === "report_live") {
      const session = await getSession(String(body.live_session_id ?? ""));
      await assertCanView(session);
      const reason = String(body.reason ?? "").trim().slice(0, 500);
      if (reason.length < 3) return reply(400, { error: "report_reason_required" });
      const { error } = await admin.from("live_reports").insert({
        live_session_id: session.id, reporter_id: me, reason,
      });
      if (error) throw error;
      return reply(200, { reported: true });
    }

    if (action === "list_notifications") {
      const { data, error } = await admin.from("live_notifications")
        .select("id,actor_id,live_session_id,kind,read_at,created_at")
        .eq("user_id", me).order("created_at", { ascending: false }).limit(40);
      if (error) throw error;
      const ids = [...new Set((data ?? []).map((n: Record<string, any>) => n.actor_id))];
      const { data: profiles } = ids.length
        ? await admin.from("profiles").select("id,username,display_name,avatar_url").in("id", ids)
        : { data: [] };
      const profileMap = new Map((profiles ?? []).map((p: Record<string, any>) => [p.id, p]));
      return reply(200, { notifications: (data ?? []).map((n: Record<string, any>) => ({
        ...n, actor: profileMap.get(n.actor_id) ?? null,
      })) });
    }

    if (action === "mark_notification_read") {
      const id = String(body.notification_id ?? "");
      const { data, error } = await admin.from("live_notifications").update({ read_at: new Date().toISOString() })
        .eq("id", id).eq("user_id", me).select("id").maybeSingle();
      if (error) throw error;
      return reply(200, { read: Boolean(data) });
    }

    if (action === "start_recording") {
      const session = await getSession(String(body.live_session_id ?? ""));
      if (session.creator_id !== me) return reply(403, { error: "only_host_can_record" });
      if (session.status !== "live") return reply(409, { error: "live_session_ended" });
      if (!egress || !liveUrl || !liveKey || !liveSecret) return reply(503, { error: "live_recording_not_configured" });
      if (session.recording_egress_id) return reply(409, { error: "recording_already_active" });
      const s3 = getS3();
      const bucket = Deno.env.get("B2_BUCKET");
      const accessKey = Deno.env.get("B2_KEY_ID");
      const secret = Deno.env.get("B2_APPLICATION_KEY");
      const endpoint = Deno.env.get("B2_ENDPOINT");
      const region = Deno.env.get("B2_REGION");
      if (!s3 || !bucket || !accessKey || !secret || !endpoint || !region) {
        return reply(503, { error: "replay_storage_not_configured" });
      }
      const storageKey = `live-replays/${me}/${session.id}/${Date.now()}.mp4`;
      const output = new EncodedFileOutput({
        filepath: storageKey,
        output: {
          case: "s3",
          value: new S3Upload({
            accessKey, secret, endpoint, region, bucket, forcePathStyle: true,
          }),
        },
      });
      const info = await egress.startRoomCompositeEgress(session.room_name, { file: output });
      const { error: replayError } = await admin.from("live_replays").insert({
        live_session_id: session.id, creator_id: me, egress_id: info.egressId,
        storage_key: storageKey, status: "recording",
      });
      if (replayError) {
        await egress.stopEgress(info.egressId).catch(() => {});
        throw replayError;
      }
      await admin.from("live_sessions").update({
        recording_egress_id: info.egressId, recording_enabled: true,
      }).eq("id", session.id);
      return reply(200, { recording: true, egress_id: info.egressId });
    }

    if (action === "stop_recording") {
      const session = await getSession(String(body.live_session_id ?? ""));
      if (session.creator_id !== me) return reply(403, { error: "only_host_can_record" });
      if (!egress || !session.recording_egress_id) return reply(409, { error: "no_active_recording" });
      await egress.stopEgress(session.recording_egress_id);
      await admin.from("live_replays").update({ status: "processing" })
        .eq("egress_id", session.recording_egress_id).eq("creator_id", me);
      await admin.from("live_sessions").update({
        recording_egress_id: null, recording_enabled: false,
      }).eq("id", session.id);
      return reply(200, { recording: false });
    }

    if (action === "list_replays") {
      const { data, error } = await admin.from("live_replays").select("id,live_session_id,storage_key,status,created_at,completed_at")
        .eq("creator_id", me).order("created_at", { ascending: false }).limit(30);
      if (error) throw error;
      const s3 = getS3();
      const bucket = Deno.env.get("B2_BUCKET");
      const replays = [];
      for (const replay of data ?? []) {
        let status = replay.status;
        let playbackUrl: string | null = null;
        if (s3 && bucket && status !== "recording" && status !== "failed") {
          try {
            await s3.send(new HeadObjectCommand({ Bucket: bucket, Key: replay.storage_key }));
            status = "ready";
            playbackUrl = await getSignedUrl(s3, new GetObjectCommand({
              Bucket: bucket, Key: replay.storage_key,
            }), { expiresIn: 900 });
            if (replay.status !== "ready") {
              await admin.from("live_replays").update({
                status: "ready", completed_at: new Date().toISOString(),
              }).eq("id", replay.id);
            }
          } catch {
            status = "processing";
          }
        }
        replays.push({ ...replay, status, playback_url: playbackUrl });
      }
      return reply(200, { replays });
    }

    return reply(400, { error: "unknown_action" });
  } catch (error) {
    console.error("live-social", error);
    const message = error instanceof Error ? error.message : "request_failed";
    const status = message === "moderation_permission_required" ? 403
      : message === "live_session_not_found" ? 404
      : message === "live_session_private" || message === "live_session_followers_only" ? 403
      : message === "invalid_live_session_id" ? 400 : 500;
    return reply(status, { error: message });
  }
});
