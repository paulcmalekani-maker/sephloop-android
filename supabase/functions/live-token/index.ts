import { createClient } from "npm:@supabase/supabase-js@2.121.0";
import { AccessToken, RoomServiceClient, EgressClient } from "npm:livekit-server-sdk@2.21.0";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, x-client-info, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};
const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { ...corsHeaders, "Content-Type": "application/json" } });

function liveKitHost(url: string): string {
  return url.replace(/^wss:/i, "https:").replace(/^ws:/i, "http:");
}

Deno.serve(async (request) => {
  if (request.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (request.method !== "POST") return json(405, { error: "method_not_allowed" });

  try {
    const supabaseUrl = Deno.env.get("SUPABASE_URL");
    const anonKey = Deno.env.get("SUPABASE_ANON_KEY");
    const serviceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
    const liveKitUrl = Deno.env.get("LIVEKIT_URL");
    const liveKitApiKey = Deno.env.get("LIVEKIT_API_KEY");
    const liveKitApiSecret = Deno.env.get("LIVEKIT_API_SECRET");
    const authorization = request.headers.get("Authorization");

    if (!supabaseUrl || !anonKey || !serviceRoleKey || !authorization) {
      return json(401, { error: "unauthorized" });
    }

    const authClient = createClient(supabaseUrl, anonKey, {
      global: { headers: { Authorization: authorization } },
      auth: { persistSession: false, autoRefreshToken: false },
    });
    const { data: userData, error: userError } = await authClient.auth.getUser();
    if (userError || !userData.user) return json(401, { error: "unauthorized" });

    if (!liveKitUrl || !liveKitApiKey || !liveKitApiSecret) {
      return json(503, { error: "live_streaming_not_configured" });
    }

    const admin = createClient(supabaseUrl, serviceRoleKey, {
      auth: { persistSession: false, autoRefreshToken: false },
    });
    const roomService = new RoomServiceClient(liveKitHost(liveKitUrl), liveKitApiKey, liveKitApiSecret);
    const egress = new EgressClient(liveKitHost(liveKitUrl), liveKitApiKey, liveKitApiSecret);
    const body = await request.json();
    const action = String(body?.action ?? "");
    const userId = userData.user.id;

    if (action === "start") {
      const title = typeof body.title === "string" ? body.title.trim() : "";
      const visibility = String(body.visibility ?? "public");
      const category = typeof body.category === "string" ? body.category.trim().slice(0, 50) : null;
      const maxViewers = Number.isInteger(body.max_viewers)
        ? Math.max(10, Math.min(1000, body.max_viewers))
        : 100;
      const maxGuestSlots = Number.isInteger(body.max_guest_slots)
        ? Math.max(1, Math.min(4, body.max_guest_slots))
        : 3;

      if (!title || title.length > 100) return json(400, { error: "invalid_title" });
      if (!["public", "followers", "private"].includes(visibility)) {
        return json(400, { error: "invalid_visibility" });
      }

      const { data: active, error: activeError } = await admin.from("live_sessions")
        .select("id").eq("creator_id", userId).eq("status", "live").maybeSingle();
      if (activeError) throw activeError;
      if (active) return json(409, { error: "creator_already_live" });

      const roomName = `sephloop-${crypto.randomUUID()}`;
      await roomService.createRoom({
        name: roomName,
        maxParticipants: maxViewers + maxGuestSlots + 1,
        emptyTimeout: 60,
        departureTimeout: 20,
      });

      const { data: session, error: insertError } = await admin.from("live_sessions").insert({
        creator_id: userId,
        room_name: roomName,
        title,
        category,
        visibility,
        max_viewers: maxViewers,
        max_guest_slots: maxGuestSlots,
      }).select("id,creator_id,room_name,title,visibility,status,max_viewers,max_guest_slots,started_at").single();

      if (insertError) {
        await roomService.deleteRoom(roomName).catch(() => {});
        if (insertError.code === "23505") return json(409, { error: "creator_already_live" });
        console.error("live start insert failed", insertError);
        return json(500, { error: "live_session_create_failed" });
      }

      if (visibility !== "private") {
        const { data: followers, error: followersError } = await admin.from("follows")
          .select("follower_id").eq("following_id", userId).limit(5000);
        if (!followersError && followers?.length) {
          await admin.from("live_notifications").upsert(
            followers.map((row: { follower_id: string }) => ({
              user_id: row.follower_id, actor_id: userId, live_session_id: session.id, kind: "creator_live",
            })),
            { onConflict: "user_id,live_session_id,kind", ignoreDuplicates: true },
          );
        }
      }

      const displayName = String(
        userData.user.user_metadata?.display_name ??
        userData.user.user_metadata?.username ??
        userData.user.email ??
        "SephLoop creator"
      ).slice(0, 80);
      const participantToken = new AccessToken(liveKitApiKey, liveKitApiSecret, {
        identity: userId, name: displayName, ttl: "10m",
      });
      participantToken.addGrant({
        roomJoin: true, room: roomName, canPublish: true, canSubscribe: true, canPublishData: true,
      });
      return json(200, {
        live_session_id: session.id, room_name: roomName, title: session.title,
        server_url: liveKitUrl, participant_token: await participantToken.toJwt(),
        role: "host", expires_in: 600,
      });
    }

    if (action === "join") {
      const sessionId = String(body.live_session_id ?? "");
      if (!/^[0-9a-f-]{36}$/i.test(sessionId)) return json(400, { error: "invalid_live_session_id" });
      const { data: session, error } = await admin.from("live_sessions")
        .select("id,creator_id,room_name,title,visibility,status,max_viewers")
        .eq("id", sessionId).maybeSingle();
      if (error || !session) return json(404, { error: "live_session_not_found" });
      if (session.status !== "live") return json(409, { error: "live_session_ended" });

      const isHost = session.creator_id === userId;
      let isSessionModerator = false;
      if (!isHost) {
        const { data: moderator } = await admin.from("live_moderators").select("user_id")
          .eq("live_session_id", session.id).eq("user_id", userId).maybeSingle();
        isSessionModerator = Boolean(moderator);
      }
      if (!isHost && !isSessionModerator && session.visibility === "private") {
        return json(403, { error: "live_session_private" });
      }
      if (!isHost && !isSessionModerator && session.visibility === "followers") {
        const { data: follow, error: followError } = await admin.from("follows")
          .select("follower_id").eq("follower_id", userId).eq("following_id", session.creator_id).maybeSingle();
        if (followError || !follow) return json(403, { error: "live_session_followers_only" });
      }

      const { data: ban } = await admin.from("live_bans")
        .select("user_id").eq("live_session_id", session.id).eq("user_id", userId).maybeSingle();
      if (ban) return json(403, { error: "removed_from_live" });

      let isGuest = false;
      let isSessionModerator = false;
      if (!isHost) {
        const { data: guestRequest } = await admin.from("live_guest_requests")
          .select("status").eq("live_session_id", session.id).eq("guest_id", userId).maybeSingle();
        isGuest = guestRequest?.status === "approved";
      }

      const displayName = String(
        userData.user.user_metadata?.display_name ??
        userData.user.user_metadata?.username ??
        userData.user.email ??
        "SephLoop user"
      ).slice(0, 80);
      const participantToken = new AccessToken(liveKitApiKey, liveKitApiSecret, {
        identity: userId, name: displayName, ttl: "10m",
      });
      participantToken.addGrant({
        roomJoin: true,
        room: session.room_name,
        canPublish: isHost || isGuest,
        canSubscribe: true,
        canPublishData: true,
      });
      return json(200, {
        live_session_id: session.id, room_name: session.room_name, title: session.title,
        server_url: liveKitUrl, participant_token: await participantToken.toJwt(),
        role: isHost ? "host" : isGuest && isSessionModerator ? "moderator_guest"
          : isSessionModerator ? "moderator" : isGuest ? "guest" : "viewer",
        expires_in: 600,
      });
    }

    if (action === "end") {
      const sessionId = String(body.live_session_id ?? "");
      if (!/^[0-9a-f-]{36}$/i.test(sessionId)) return json(400, { error: "invalid_live_session_id" });
      const { data: session, error } = await admin.from("live_sessions")
        .select("id,creator_id,room_name,status,recording_egress_id")
        .eq("id", sessionId).maybeSingle();
      if (error || !session) return json(404, { error: "live_session_not_found" });
      if (session.creator_id !== userId) return json(403, { error: "only_creator_can_end_live" });
      if (session.status !== "live") return json(409, { error: "live_session_already_ended" });

      if (session.recording_egress_id) {
        await egress.stopEgress(session.recording_egress_id).catch((stopError) => {
          console.warn("Could not stop Live egress cleanly", stopError);
        });
        await admin.from("live_replays").update({ status: "processing" })
          .eq("egress_id", session.recording_egress_id).eq("creator_id", userId);
      }
      const { error: endError } = await admin.from("live_sessions").update({
        status: "ended", ended_at: new Date().toISOString(),
        recording_enabled: false, recording_egress_id: null,
      }).eq("id", session.id).eq("creator_id", userId).eq("status", "live");
      if (endError) throw endError;
      await roomService.deleteRoom(session.room_name).catch((deleteError) => {
        console.warn("Could not delete ended LiveKit room", deleteError);
      });
      return json(200, { live_session_id: session.id, status: "ended" });
    }

    return json(400, { error: "unsupported_action" });
  } catch (error) {
    console.error("live-token error", error);
    return json(500, { error: "internal_error" });
  }
});
