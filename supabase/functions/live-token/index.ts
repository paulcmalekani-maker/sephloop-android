import { createClient } from "npm:@supabase/supabase-js@2.121.0";
import { AccessToken } from "npm:livekit-server-sdk@2.21.0";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, x-client-info, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json" },
  });

type Action = "start" | "join" | "end";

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
    const body = await request.json();
    const action = String(body?.action ?? "") as Action;
    const userId = userData.user.id;

    let session: {
      id: string;
      creator_id: string;
      room_name: string;
      title: string;
      visibility: string;
      status: string;
    } | null = null;

    if (action === "start") {
      const title = typeof body.title === "string" ? body.title.trim() : "";
      const visibility = String(body.visibility ?? "public");
      const category = typeof body.category === "string" ? body.category.trim().slice(0, 50) : null;
      const maxViewers = Number.isInteger(body.max_viewers)
        ? Math.max(1, Math.min(1000, body.max_viewers))
        : 100;

      if (!title || title.length > 100) return json(400, { error: "invalid_title" });
      if (!["public", "followers", "private"].includes(visibility)) {
        return json(400, { error: "invalid_visibility" });
      }

      const roomName = `sephloop-${crypto.randomUUID()}`;
      const { data, error } = await admin.from("live_sessions").insert({
        creator_id: userId,
        room_name: roomName,
        title,
        category,
        visibility,
        max_viewers: maxViewers,
      }).select("id,creator_id,room_name,title,visibility,status").single();

      if (error) {
        if (error.code === "23505") return json(409, { error: "creator_already_live" });
        console.error("live start insert failed", error);
        return json(500, { error: "live_session_create_failed" });
      }
      session = data;
    } else if (action === "join" || action === "end") {
      const sessionId = String(body.live_session_id ?? "");
      if (!/^[0-9a-f-]{36}$/i.test(sessionId)) return json(400, { error: "invalid_live_session_id" });

      const { data, error } = await admin.from("live_sessions")
        .select("id,creator_id,room_name,title,visibility,status")
        .eq("id", sessionId)
        .maybeSingle();
      if (error || !data) return json(404, { error: "live_session_not_found" });
      session = data;

      if (action === "end") {
        if (session.creator_id !== userId) return json(403, { error: "only_creator_can_end_live" });
        if (session.status !== "live") return json(409, { error: "live_session_already_ended" });
        const { error: endError } = await admin.from("live_sessions")
          .update({ status: "ended", ended_at: new Date().toISOString() })
          .eq("id", session.id)
          .eq("creator_id", userId)
          .eq("status", "live");
        if (endError) throw endError;
        return json(200, { live_session_id: session.id, status: "ended" });
      }

      if (session.status !== "live") return json(409, { error: "live_session_ended" });
      if (session.creator_id !== userId && session.visibility === "private") {
        return json(403, { error: "live_session_private" });
      }
      if (session.creator_id !== userId && session.visibility === "followers") {
        const { data: follow, error: followError } = await admin.from("follows")
          .select("follower_id")
          .eq("follower_id", userId)
          .eq("following_id", session.creator_id)
          .maybeSingle();
        if (followError || !follow) return json(403, { error: "live_session_followers_only" });
      }
    } else {
      return json(400, { error: "unsupported_action" });
    }

    if (!session) return json(500, { error: "live_session_unavailable" });

    const isCreator = session.creator_id === userId;
    const displayName = String(
      userData.user.user_metadata?.display_name ??
      userData.user.user_metadata?.username ??
      userData.user.email ??
      "SephLoop user"
    ).slice(0, 80);

    const participantToken = new AccessToken(liveKitApiKey, liveKitApiSecret, {
      identity: userId,
      name: displayName,
      ttl: "10m",
    });
    participantToken.addGrant({
      roomJoin: true,
      room: session.room_name,
      canPublish: isCreator,
      canSubscribe: true,
      canPublishData: true,
    });

    const token = await participantToken.toJwt();
    return json(200, {
      live_session_id: session.id,
      room_name: session.room_name,
      title: session.title,
      server_url: liveKitUrl,
      participant_token: token,
      role: isCreator ? "host" : "viewer",
      expires_in: 600,
    });
  } catch (error) {
    console.error("live-token error", error);
    return json(500, { error: "internal_error" });
  }
});
