import { createClient } from "npm:@supabase/supabase-js@2.121.0";
import {
  DeleteObjectCommand,
  GetObjectCommand,
  HeadObjectCommand,
  ListObjectVersionsCommand,
  PutObjectCommand,
  S3Client,
} from "npm:@aws-sdk/client-s3@3.850.0";
import { getSignedUrl } from "npm:@aws-sdk/s3-request-presigner@3.850.0";

const PLATFORM_USER_ID = "500d6b63-f718-41a0-8cf1-4ea4a558b0dc";
const PRIMARY_ACCOUNT_ID = "00000000-0000-0000-0000-000000000001";
const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "content-type, x-sephloop-admin-token",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};
const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json" },
  });

function extensionFor(mime: string) {
  return mime === "video/quicktime" ? "mov" : mime === "video/webm" ? "webm" : "mp4";
}
function isUuid(value: string): boolean {
  return /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(value);
}
function requiredEnv(name: string): string {
  const value = Deno.env.get(name);
  if (!value) throw new Error("Storage configuration is missing.");
  return value;
}
async function digest(value: string): Promise<Uint8Array> {
  return new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value)));
}
async function tokenMatches(a: string, b: string): Promise<boolean> {
  const left = await digest(a);
  const right = await digest(b);
  let diff = 0;
  for (let i = 0; i < left.length; i++) diff |= left[i] ^ right[i];
  return diff === 0;
}
async function getStorage(admin: ReturnType<typeof createClient>, storageAccountId: string) {
  const { data, error } = await admin.from("storage_accounts")
    .select("id,account_code,endpoint,region,bucket,credential_prefix,enabled")
    .eq("id", storageAccountId).maybeSingle();
  if (error || !data || !data.enabled) throw new Error("Storage account is unavailable.");
  const prefix = String(data.credential_prefix ?? "");
  if (!/^[A-Z][A-Z0-9_]{1,50}$/.test(prefix)) throw new Error("Invalid storage credential reference.");
  const primary = data.id === PRIMARY_ACCOUNT_ID || data.account_code === "b2_primary";
  const endpoint = data.endpoint ?? Deno.env.get(primary ? "B2_ENDPOINT" : prefix + "_ENDPOINT");
  const region = data.region ?? Deno.env.get(primary ? "B2_REGION" : prefix + "_REGION");
  const bucket = data.bucket ?? Deno.env.get(primary ? "B2_BUCKET" : prefix + "_BUCKET");
  const accessKeyId = requiredEnv(primary ? "B2_KEY_ID" : prefix + "_KEY_ID");
  const secretAccessKey = requiredEnv(primary ? "B2_APPLICATION_KEY" : prefix + "_APPLICATION_KEY");
  if (!endpoint?.startsWith("https://") || !region || !bucket) throw new Error("Storage endpoint configuration is missing.");
  return {
    bucket,
    client: new S3Client({ region, endpoint, forcePathStyle: true, credentials: { accessKeyId, secretAccessKey } }),
  };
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
async function finalize(
  admin: ReturnType<typeof createClient>,
  reservationId: string,
  bytes: number,
  objectKey: string,
  mime: string,
) {
  const { error } = await admin.rpc("finalize_b2_storage_reservation", {
    p_reservation_id: reservationId,
    p_actual_bytes: bytes,
    p_objects: [{ object_key: objectKey, object_kind: "video_source", size_bytes: bytes, content_type: mime }],
  });
  if (error) throw new Error("Unable to finalize video storage reservation.");
}
async function keepLatestObjectVersion(
  client: S3Client, bucket: string, key: string, keepVersionId?: string,
): Promise<number> {
  const versions: Array<{ id: string; size: number; keep: boolean }> = [];
  let keyMarker: string | undefined;
  let versionMarker: string | undefined;
  do {
    const page = await client.send(new ListObjectVersionsCommand({
      Bucket: bucket, Prefix: key, KeyMarker: keyMarker, VersionIdMarker: versionMarker, MaxKeys: 1000,
    }));
    for (const v of page.Versions ?? []) {
      if (v.Key === key && v.VersionId) versions.push({
        id: v.VersionId, size: Number(v.Size ?? 0),
        keep: keepVersionId ? v.VersionId === keepVersionId : v.IsLatest === true,
      });
    }
    for (const v of page.DeleteMarkers ?? []) {
      if (v.Key === key && v.VersionId) versions.push({ id: v.VersionId, size: 0, keep: false });
    }
    if (!page.IsTruncated) break;
    keyMarker = page.NextKeyMarker ?? undefined;
    versionMarker = page.NextVersionIdMarker ?? undefined;
    if (!keyMarker && !versionMarker) throw new Error("Incomplete B2 object-version cursor.");
  } while (true);
  if (!versions.some(v => v.keep)) throw new Error("Uploaded B2 object version could not be identified.");
  let removed = 0;
  for (const v of versions) {
    if (v.keep) continue;
    await client.send(new DeleteObjectCommand({ Bucket: bucket, Key: key, VersionId: v.id }));
    removed += v.size;
  }
  return removed;
}

Deno.serve(async (request) => {
  if (request.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (request.method !== "POST") return json(405, { error: "method_not_allowed" });

  const configuredToken = Deno.env.get("SEPHLOOP_PLATFORM_ADMIN_TOKEN");
  if (!configuredToken || configuredToken.length < 32) return json(503, { error: "platform_admin_not_configured" });
  const suppliedToken = request.headers.get("x-sephloop-admin-token") ?? "";
  if (!suppliedToken || !await tokenMatches(suppliedToken, configuredToken)) {
    return json(401, { error: "unauthorized" });
  }

  try {
    const url = Deno.env.get("SUPABASE_URL");
    const serviceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
    if (!url || !serviceRoleKey) return json(503, { error: "server_not_configured" });
    const admin = createClient(url, serviceRoleKey, { auth: { persistSession: false, autoRefreshToken: false } });
    const body = await request.json();

    if (body?.action === "create_upload") {
      const fileSize = Number(body.file_size_bytes);
      const duration = Number(body.duration_seconds);
      const mime = String(body.mime_type ?? "").toLowerCase();
      const caption = typeof body.caption === "string" ? body.caption.trim() : "";
      if (!Number.isSafeInteger(fileSize) || fileSize < 1 || fileSize > 500 * 1024 * 1024) {
        return json(400, { error: "invalid_file_size", message: "Video must be between 1 byte and 500 MB." });
      }
      if (!["video/mp4", "video/quicktime", "video/webm"].includes(mime)) return json(400, { error: "unsupported_mime_type" });
      if (!Number.isFinite(duration) || duration <= 0 || duration > 600) return json(400, { error: "invalid_duration" });
      if (caption.length > 2200) return json(400, { error: "caption_too_long" });

      const videoId = crypto.randomUUID();
      const storageKey = `videos/${PLATFORM_USER_ID}/${videoId}/source.${extensionFor(mime)}`;
      const expiresAt = new Date(Date.now() + 10 * 60 * 1000).toISOString();
      let reservation: { reservation_id: string; storage_account_id: string } | null = null;
      let diagnosticStage = "inspect_storage_accounts";
      try {
        const { count, error: countError } = await admin.from("storage_accounts")
          .select("id", { count: "exact", head: true })
          .eq("enabled", true).eq("allocation_enabled", true).eq("provider_authorized", true)
          .eq("health_status", "healthy").eq("reconciliation_in_progress", false);
        if (countError) throw new Error("Unable to inspect storage accounts.");
        console.info("platform_upload_stage", { stage: diagnosticStage, healthy_accounts: count ?? 0 });
        let storage: Awaited<ReturnType<typeof getStorage>> | null = null;
        for (let attempt = 0; attempt < Math.max(1, count ?? 1); attempt++) {
          diagnosticStage = "reserve_capacity";
          reservation = await reserve(admin, fileSize, videoId, expiresAt);
          diagnosticStage = "load_storage_configuration";
          try {
            storage = await getStorage(admin, reservation.storage_account_id);
            diagnosticStage = "check_b2_connectivity";
            await storage.client.send(new ListObjectVersionsCommand({ Bucket: storage.bucket, MaxKeys: 1 }));
            diagnosticStage = "create_signed_upload_url";
            await admin.from("storage_accounts").update({
              health_status: "healthy", last_health_check_at: new Date().toISOString(), last_health_error: null,
            }).eq("id", reservation.storage_account_id);
            break;
          } catch (healthError) {
            console.error("Platform upload storage health check failed", healthError);
            await admin.from("storage_accounts").update({
              health_status: "unavailable", last_health_check_at: new Date().toISOString(),
              last_health_error: String(healthError).slice(0, 1000),
            }).eq("id", reservation.storage_account_id);
            await release(admin, reservation.reservation_id);
            reservation = null;
          }
        }
        if (!reservation || !storage) throw new Error("No reachable storage account is currently available.");
        diagnosticStage = "create_signed_upload_url";
        const uploadUrl = await getSignedUrl(
          storage.client, new PutObjectCommand({ Bucket: storage.bucket, Key: storageKey, ContentType: mime }),
          { expiresIn: 600 },
        );
        diagnosticStage = "create_video_record";
        const { error: insertError } = await admin.from("videos").insert({
          id: videoId, user_id: PLATFORM_USER_ID, caption: caption || null,
          storage_key: storageKey, storage_account_id: reservation.storage_account_id,
          storage_reservation_id: reservation.reservation_id, duration_seconds: duration,
          visibility: "public", status: "processing", country_code: "ZM",
          file_size_bytes: fileSize, mime_type: mime, upload_expires_at: expiresAt,
        });
        if (insertError) throw insertError;
        return json(200, {
          video_id: videoId, upload_url: uploadUrl,
          required_headers: { "Content-Type": mime }, expires_in: 600, upload_expires_at: expiresAt,
        });
      } catch (error) {
        if (reservation) await release(admin, reservation.reservation_id);
        const errorName = error instanceof Error ? error.name : "UnknownError";
        console.error("Platform upload creation failed", { stage: diagnosticStage, error_name: errorName });
        return json(503, { error: "storage_unavailable", diagnostic_stage: diagnosticStage });
      }
    }

    if (body?.action === "complete_upload") {
      const videoId = String(body.video_id ?? "");
      if (!isUuid(videoId)) return json(400, { error: "invalid_video_id" });
      const { data: video, error: selectError } = await admin.from("videos")
        .select("id,user_id,storage_key,storage_account_id,storage_reservation_id,file_size_bytes,mime_type,upload_expires_at,upload_completed_at")
        .eq("id", videoId).eq("user_id", PLATFORM_USER_ID).maybeSingle();
      if (selectError || !video) return json(404, { error: "video_not_found" });
      if (video.upload_completed_at) return json(200, { video_id: videoId, status: "processing", already_completed: true });
      if (!video.upload_expires_at || new Date(video.upload_expires_at).getTime() < Date.now()) return json(410, { error: "upload_url_expired" });
      if (!video.storage_account_id || !video.storage_reservation_id) return json(503, { error: "storage_location_missing" });

      const storage = await getStorage(admin, video.storage_account_id);
      let uploaded;
      try {
        uploaded = await storage.client.send(new HeadObjectCommand({ Bucket: storage.bucket, Key: video.storage_key }));
      } catch {
        return json(400, { error: "uploaded_file_missing" });
      }
      const actualSize = Number(uploaded.ContentLength);
      const actualMime = (uploaded.ContentType ?? "").toLowerCase();
      if (!Number.isSafeInteger(actualSize) || actualSize < 1 ||
          actualSize !== Number(video.file_size_bytes) || actualMime !== String(video.mime_type).toLowerCase()) {
        await admin.from("videos").update({
          status: "failed", processing_error: "Platform upload did not match its declared size or MIME type.",
        }).eq("id", videoId);
        return json(400, { error: actualSize !== Number(video.file_size_bytes) ? "file_size_mismatch" : "content_type_mismatch" });
      }
      const removedOldBytes = await keepLatestObjectVersion(
        storage.client, storage.bucket, video.storage_key, uploaded.VersionId,
      );
      if (removedOldBytes > 0) {
        const { error: inventoryError } = await admin.rpc("mark_b2_storage_objects_deleted", {
          p_storage_account_id: video.storage_account_id, p_object_keys: [video.storage_key],
          p_removed_bytes: removedOldBytes,
        });
        if (inventoryError) throw new Error("Unable to update B2 object inventory.");
      }
      await finalize(admin, video.storage_reservation_id, actualSize, video.storage_key, actualMime);
      const { error: updateError } = await admin.from("videos")
        .update({ upload_completed_at: new Date().toISOString(), status: "processing" })
        .eq("id", videoId).eq("user_id", PLATFORM_USER_ID);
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
    console.error("platform-video-upload error", error);
    return json(500, { error: "internal_error" });
  }
});
