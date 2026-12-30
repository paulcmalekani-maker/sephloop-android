import { createClient } from "npm:@supabase/supabase-js@2.121.0";
import { S3Client, GetObjectCommand } from "npm:@aws-sdk/client-s3@3.850.0";
import { getSignedUrl } from "npm:@aws-sdk/s3-request-presigner@3.850.0";

const headers = { "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Headers": "authorization, apikey, x-client-info, content-type", "Access-Control-Allow-Methods": "POST, OPTIONS" };
const json = (status: number, body: unknown) => new Response(JSON.stringify(body), { status, headers: { ...headers, "Content-Type": "application/json" } });

Deno.serve(async (request) => {
  if (request.method === "OPTIONS") return new Response("ok", { headers });
  if (request.method !== "POST") return json(405, { error: "method_not_allowed" });
  try {
    const url = Deno.env.get("SUPABASE_URL");
    const anon = Deno.env.get("SUPABASE_ANON_KEY");
    const auth = request.headers.get("Authorization");
    if (!url || !anon || !auth) return json(401, { error: "unauthorized" });
    const client = createClient(url, anon, { global: { headers: { Authorization: auth } }, auth: { persistSession: false, autoRefreshToken: false } });
    const { data: userData, error: userError } = await client.auth.getUser();
    if (userError || !userData.user) return json(401, { error: "unauthorized" });
    const body = await request.json();
    const limit = Math.max(1, Math.min(50, Number.isInteger(body.limit) ? body.limit : 30));
    let query = client.from("sounds").select("id,source_video_id,creator_id,title,duration_seconds,use_count,created_at,audio_storage_key,source:videos!sounds_source_video_id_fkey(visibility,status)").order("use_count", { ascending: false }).order("created_at", { ascending: false }).limit(limit);
    if (typeof body.query === "string" && body.query.trim()) query = query.ilike("title", "%" + body.query.trim().slice(0, 80) + "%");
    if (typeof body.sound_id === "string") query = query.eq("id", body.sound_id);
    const { data, error } = await query;
    if (error) throw error;
    const endpoint = Deno.env.get("B2_ENDPOINT"), region = Deno.env.get("B2_REGION"), key = Deno.env.get("B2_KEY_ID"), secret = Deno.env.get("B2_APPLICATION_KEY"), bucket = Deno.env.get("B2_BUCKET");
    if (!endpoint || !region || !key || !secret || !bucket) return json(503, { error: "storage_not_configured" });
    const s3 = new S3Client({ region, endpoint, forcePathStyle: true, credentials: { accessKeyId: key, secretAccessKey: secret } });
    const sounds = await Promise.all((data ?? []).map(async (sound: Record<string, unknown>) => {
      const source = sound.source as { visibility?: string; status?: string } | null;
      if (source?.status !== "published" || (source.visibility !== "public" && sound.creator_id !== userData.user.id)) return null;
      const audioUrl = await getSignedUrl(s3, new GetObjectCommand({ Bucket: bucket, Key: sound.audio_storage_key as string }), { expiresIn: 900 });
      return { id: sound.id, source_video_id: sound.source_video_id, creator_id: sound.creator_id, title: sound.title, duration_seconds: sound.duration_seconds, use_count: sound.use_count, created_at: sound.created_at, audio_url: audioUrl };
    }));
    return json(200, { sounds: sounds.filter(Boolean) });
  } catch (error) {
    console.error("sound-library error", error);
    return json(500, { error: "sound_library_failed" });
  }
});
