import { createClient } from "npm:@supabase/supabase-js@2.121.0";
import { AccessToken } from "npm:livekit-server-sdk@2.21.0";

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
  role: "host" | "viewer",
) {
  const token = new AccessToken(config.key, config.secret, {
    identity,
    name: displayName.slice(0, 64),
    ttl: "10m",
  });
  token.addGrant({
    roomJoin: true,
    room: roomName,
    canPublish: role === "host",
    canPublishData: role === "host",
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
      const { error: expireError } = await admin.from("live_streams")
        .update({ status: "ended", ended_at: now, participant_count: 0 })
        .eq("status", "live").lt("last_heartbeat_at", staleCutoff);
      if (expireError) throw expireError;
      const { data, error } = await admin.from("live_streams")
        .select("id,host_id,title,description,participant_count,created_at")
        .eq("status", "live").order("created_at", { ascending: false }).limit(50);
      if (error) throw error;
      return json(200, { streams: data ?? [] });
    }

    if (action === "create_live") {
      const title = typeof body.title === "string" ? body.title.trim() : "";
      const description = typeof body.description === "string" ? body.description.trim() : "";
      if (!title || title.length > 100 || description.length > 500) return json(400, { error: "invalid_stream_details" });
      const config = liveKitConfig();
      const roomName = `sephloop-${crypto.randomUUID()}`;
      const { data: stream, error } = await admin.from("live_streams").insert({
        host_id: user.id, room_name: roomName, title, description, status: "live", participant_count: 1, last_heartbeat_at: new Date().toISOString(),
      }).select("id,host_id,title,description,participant_count,created_at").single();
      if (error || !stream) throw error ?? new Error("stream_create_failed");
      const { error: participantError } = await admin.from("live_stream_participants").upsert({
        stream_id: stream.id, user_id: user.id, role: "host", joined_at: new Date().toISOString(),
        last_seen_at: new Date().toISOString(), left_at: null,
      });
      if (participantError) throw participantError;
      const participantToken = await mintToken(config, user.id, user.user_metadata?.display_name ?? "SephLoop creator", roomName, "host");
      return json(200, { stream, server_url: config.url, participant_token: participantToken, role: "host" });
    }

    if (action === "join_live") {
      const streamId = String(body.stream_id ?? "");
      if (!/^[0-9a-f-]{36}$/i.test(streamId)) return json(400, { error: "invalid_stream_id" });
      const config = liveKitConfig();
      const { data: stream, error } = await admin.from("live_streams")
        .select("id,host_id,title,description,room_name,participant_count,created_at")
        .eq("id", streamId).eq("status", "live").maybeSingle();
      if (error || !stream) return json(404, { error: "live_stream_not_found" });
      const role = stream.host_id === user.id ? "host" : "viewer";
      const now = new Date().toISOString();
      const { error: participantError } = await admin.from("live_stream_participants").upsert({
        stream_id: stream.id, user_id: user.id, role, joined_at: now, last_seen_at: now, left_at: null,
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
        return json(200, { ended: true });
      }
      const leftAt = new Date().toISOString();
      await admin.from("live_stream_participants").update({ left_at: leftAt, last_seen_at: leftAt })
        .eq("stream_id", streamId).eq("user_id", user.id);
      const recentCutoff = new Date(Date.now() - 60_000).toISOString();
      const { count } = await admin.from("live_stream_participants").select("user_id", { count: "exact", head: true })
        .eq("stream_id", streamId).is("left_at", null).gt("last_seen_at", recentCutoff);
      await admin.from("live_streams").update({ participant_count: count ?? 0 }).eq("id", streamId).eq("status", "live");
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
