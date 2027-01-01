import { createClient } from "npm:@supabase/supabase-js@2.121.0";

const PLATFORM_USER_ID = "500d6b63-f718-41a0-8cf1-4ea4a558b0dc";
const PRIMARY_ACCOUNT_ID = "00000000-0000-0000-0000-000000000001";
const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "content-type, x-sephloop-admin-token",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};
const json = (status: number, body: unknown) => new Response(JSON.stringify(body), {
  status, headers: { ...corsHeaders, "Content-Type": "application/json" },
});
const encoder = new TextEncoder();

async function digest(value: string): Promise<Uint8Array> {
  return new Uint8Array(await crypto.subtle.digest("SHA-256", encoder.encode(value)));
}
async function tokenMatches(a: string, b: string): Promise<boolean> {
  const left = await digest(a), right = await digest(b);
  let diff = 0;
  for (let i = 0; i < left.length; i++) diff |= left[i] ^ right[i];
  return diff === 0;
}
function extensionFor(mime: string) {
  return mime === "video/quicktime" ? "mov" : mime === "video/webm" ? "webm" : "mp4";
}
function isUuid(value: string) {
  return /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(value);
}
async function b2Request(url: string, token: string, body?: unknown) {
  const response = await fetch(url, {
    method: body === undefined ? "GET" : "POST",
    headers: { Authorization: token, ...(body === undefined ? {} : { "Content-Type": "application/json" }) },
    ...(body === undefined ? {} : { body: JSON.stringify(body) }),
  });
  const text = await response.text();
  let data: any;
  try { data = JSON.parse(text); } catch { data = { message: text.slice(0, 300) }; }
  if (!response.ok) {
    const error = new Error(String(data?.code ?? data?.message ?? "Backblaze API request failed."));
    (error as any).b2Status = response.status;
    (error as any).b2Code = data?.code ?? "unknown";
    throw error;
  }
  return data;
}
async function getB2Context(admin: ReturnType<typeof createClient>, storageAccountId: string) {
  const { data, error } = await admin.from("storage_accounts")
    .select("id,account_code,bucket,credential_prefix,enabled")
    .eq("id", storageAccountId).maybeSingle();
  if (error || !data || !data.enabled) throw new Error("Storage account is unavailable.");
  const prefix = String(data.credential_prefix ?? "");
  if (!/^[A-Z][A-Z0-9_]{1,50}$/.test(prefix)) throw new Error("Invalid storage credential reference.");
  const primary = data.id === PRIMARY_ACCOUNT_ID || data.account_code === "b2_primary";
  const keyId = Deno.env.get(primary ? "B2_KEY_ID" : prefix + "_KEY_ID");
  const appKey = Deno.env.get(primary ? "B2_APPLICATION_KEY" : prefix + "_APPLICATION_KEY");
  const bucketName = data.bucket ?? Deno.env.get(primary ? "B2_BUCKET" : prefix + "_BUCKET");
  if (!keyId || !appKey || !bucketName) throw new Error("B2 key or bucket configuration is missing.");
  const basic = btoa(keyId + ":" + appKey);
  const authResponse = await fetch("https://api.backblazeb2.com/b2api/v4/b2_authorize_account", {
    headers: { Authorization: "Basic " + basic },
  });
  const authText = await authResponse.text();
  let auth: any;
  try { auth = JSON.parse(authText); } catch { throw new Error("Backblaze authorization returned an unreadable response."); }
  if (!authResponse.ok) throw new Error("Backblaze authorization failed: " + String(auth.code ?? auth.message ?? authResponse.status));
  const apiUrl = auth.apiInfo?.storageApi?.apiUrl;
  if (!apiUrl || !auth.authorizationToken || !auth.accountId) throw new Error("Backblaze authorization response was incomplete.");
  const bucketResult = await b2Request(apiUrl + "/b2api/v4/b2_list_buckets", auth.authorizationToken, {
    accountId: auth.accountId, bucketName,
  });
  const bucket = (bucketResult.buckets ?? []).find((item: any) => item.bucketName === bucketName);
  if (!bucket?.bucketId) throw new Error("The configured B2 bucket was not found or the key cannot list buckets.");
  return { apiUrl, accountToken: auth.authorizationToken, accountId: auth.accountId, bucketId: bucket.bucketId, bucketName, storageAccountId };
}
async function reserve(admin: ReturnType<typeof createClient>, bytes: number, videoId: string, expiresAt: string) {
  const { data, error } = await admin.rpc("reserve_b2_storage", {
    p_requested_bytes: bytes, p_video_id: videoId, p_expires_at: expiresAt,
  });
  if (error) throw new Error("Unable to reserve video storage capacity.");
  const result = Array.isArray(data) ? data[0] : data;
  if (!result?.reservation_id || !result?.storage_account_id) throw new Error("Storage reservation was incomplete.");
  return result as { reservation_id: string; storage_account_id: string };
}
async function release(admin: ReturnType<typeof createClient>, reservationId: string) {
  const { error } = await admin.rpc("release_b2_storage_reservation", {
    p_reservation_id: reservationId, p_expired: false,
  });
  if (error) console.error("Unable to release storage reservation.");
}
async function finalize(admin: ReturnType<typeof createClient>, reservationId: string, bytes: number, objectKey: string, mime: string) {
  const { error } = await admin.rpc("finalize_b2_storage_reservation", {
    p_reservation_id: reservationId, p_actual_bytes: bytes,
    p_objects: [{ object_key: objectKey, object_kind: "video_source", size_bytes: bytes, content_type: mime }],
  });
  if (error) throw new Error("Unable to finalize video storage reservation.");
}

Deno.serve(async (request) => {
  if (request.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (request.method !== "POST") return json(405, { error: "method_not_allowed" });
  const configuredToken = Deno.env.get("SEPHLOOP_PLATFORM_ADMIN_TOKEN");
  if (!configuredToken || configuredToken.length < 32) return json(503, { error: "platform_admin_not_configured" });
  const suppliedToken = request.headers.get("x-sephloop-admin-token") ?? "";
  if (!suppliedToken || !await tokenMatches(suppliedToken, configuredToken)) return json(401, { error: "unauthorized" });

  try {
    const url = Deno.env.get("SUPABASE_URL"), serviceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
    if (!url || !serviceRoleKey) return json(503, { error: "server_not_configured" });
    const admin = createClient(url, serviceRoleKey, { auth: { persistSession: false, autoRefreshToken: false } });
    const body = await request.json();

    if (body?.action === "check_b2") {
      const { data, error } = await admin.from("storage_accounts")
        .select("id,account_code,enabled,health_status,allocation_enabled,provider_authorized,reconciliation_in_progress")
        .eq("enabled", true).eq("allocation_enabled", true).eq("provider_authorized", true)
        .eq("health_status", "healthy").eq("reconciliation_in_progress", false).limit(1).maybeSingle();
      if (error || !data) return json(503, { error: "no_healthy_storage_account" });
      try {
        const b2 = await getB2Context(admin, data.id);
        const upload = await b2Request(b2.apiUrl + "/b2api/v4/b2_get_upload_url?bucketId=" + encodeURIComponent(b2.bucketId), b2.accountToken);
        return json(200, { ready: true, bucket: b2.bucketName, upload_endpoint_ready: !!upload.uploadUrl });
      } catch (error) {
        const message = error instanceof Error ? error.message : "B2 check failed.";
        return json(503, { error: "b2_check_failed", message });
      }
    }

    if (body?.action === "create_upload") {
      const fileSize = Number(body.file_size_bytes), duration = Number(body.duration_seconds);
      const mime = String(body.mime_type ?? "").toLowerCase();
      const caption = typeof body.caption === "string" ? body.caption.trim() : "";
      if (!Number.isSafeInteger(fileSize) || fileSize < 1 || fileSize > 500 * 1024 * 1024) return json(400, { error: "invalid_file_size" });
      if (!["video/mp4", "video/quicktime", "video/webm"].includes(mime)) return json(400, { error: "unsupported_mime_type" });
      if (!Number.isFinite(duration) || duration <= 0 || duration > 600) return json(400, { error: "invalid_duration" });
      if (caption.length > 2200) return json(400, { error: "caption_too_long" });

      const videoId = crypto.randomUUID();
      const storageKey = `videos/${PLATFORM_USER_ID}/${videoId}/source.${extensionFor(mime)}`;
      const expiresAt = new Date(Date.now() + 24 * 60 * 60 * 1000).toISOString();
      let reservation: { reservation_id: string; storage_account_id: string } | null = null;
      try {
        reservation = await reserve(admin, fileSize, videoId, expiresAt);
        const b2 = await getB2Context(admin, reservation.storage_account_id);
        const upload = await b2Request(b2.apiUrl + "/b2api/v4/b2_get_upload_url?bucketId=" + encodeURIComponent(b2.bucketId), b2.accountToken);
        if (!upload.uploadUrl || !upload.authorizationToken) throw new Error("Backblaze did not return an upload endpoint.");
        const { error: insertError } = await admin.from("videos").insert({
          id: videoId, user_id: PLATFORM_USER_ID, caption: caption || null,
          storage_key: storageKey, storage_account_id: reservation.storage_account_id,
          storage_reservation_id: reservation.reservation_id, duration_seconds: duration,
          visibility: "public", status: "processing", country_code: "ZM",
          file_size_bytes: fileSize, mime_type: mime, upload_expires_at: expiresAt,
        });
        if (insertError) throw new Error("Unable to register the official profile video.");
        return json(200, {
          video_id: videoId, storage_key: storageKey, upload_url: upload.uploadUrl,
          upload_auth_token: upload.authorizationToken, upload_expires_at: expiresAt,
        });
      } catch (error) {
        if (reservation) await release(admin, reservation.reservation_id);
        const message = error instanceof Error ? error.message : "Upload preparation failed.";
        console.error("Native platform upload preparation failed", { message });
        return json(503, { error: "upload_preparation_failed", message });
      }
    }

    if (body?.action === "complete_upload") {
      const videoId = String(body.video_id ?? ""), fileId = String(body.file_id ?? "");
      if (!isUuid(videoId) || fileId.length < 10 || fileId.length > 200) return json(400, { error: "invalid_upload_reference" });
      const { data: video, error: selectError } = await admin.from("videos")
        .select("id,user_id,storage_key,storage_account_id,storage_reservation_id,file_size_bytes,mime_type,upload_expires_at,upload_completed_at")
        .eq("id", videoId).eq("user_id", PLATFORM_USER_ID).maybeSingle();
      if (selectError || !video) return json(404, { error: "video_not_found" });
      if (video.upload_completed_at) return json(200, { video_id: videoId, status: "processing", already_completed: true });
      if (!video.upload_expires_at || new Date(video.upload_expires_at).getTime() < Date.now()) return json(410, { error: "upload_expired" });
      if (!video.storage_account_id || !video.storage_reservation_id) return json(503, { error: "storage_location_missing" });
      const b2 = await getB2Context(admin, video.storage_account_id);
      const info = await b2Request(b2.apiUrl + "/b2api/v4/b2_get_file_info", b2.accountToken, { fileId });
      const expectedSize = Number(video.file_size_bytes), actualSize = Number(info.contentLength);
      const actualName = String(info.fileName ?? "");
      const actualMime = String(info.contentType ?? "").toLowerCase();
      if (info.action !== "upload" || info.bucketId !== b2.bucketId || actualName !== video.storage_key || actualSize !== expectedSize || actualMime !== String(video.mime_type).toLowerCase()) {
        await admin.from("videos").update({ status: "failed", processing_error: "Native B2 upload did not match the expected file metadata." }).eq("id", videoId);
        return json(400, { error: "uploaded_file_mismatch", received_name_matches: actualName === video.storage_key, received_size_matches: actualSize === expectedSize, received_type_matches: actualMime === String(video.mime_type).toLowerCase() });
      }
      await finalize(admin, video.storage_reservation_id, actualSize, video.storage_key, actualMime);
      const { error: updateError } = await admin.from("videos").update({
        upload_completed_at: new Date().toISOString(), status: "processing",
      }).eq("id", videoId).eq("user_id", PLATFORM_USER_ID);
      if (updateError) throw updateError;
      return json(200, { video_id: videoId, status: "processing" });
    }

    if (body?.action === "status") {
      const { data, error } = await admin.from("videos")
        .select("id,caption,duration_seconds,status,processing_error,created_at")
        .eq("user_id", PLATFORM_USER_ID).order("created_at", { ascending: false }).limit(20);
      if (error) throw error;
      return json(200, { videos: data ?? [] });
    }
    return json(400, { error: "unsupported_action" });
  } catch (error) {
    console.error("platform-video-upload-native error", error);
    return json(500, { error: "internal_error" });
  }
});
