import { createClient } from "npm:@supabase/supabase-js@2.121.0";
import {
  GetObjectCommand,
  HeadObjectCommand,
  PutObjectCommand,
} from "npm:@aws-sdk/client-s3@3.850.0";
import { getSignedUrl } from "npm:@aws-sdk/s3-request-presigner@3.850.0";
import {
  deleteAllStorageObjectVersions,
  deleteSupersededStorageObjectVersions,
  finalizeStorageReservation,
  getStorageConnection,
  listStorageObjectKeysByPrefix,
  markStorageObjectsDeleted,
  markStorageObjectsPendingDelete,
  releaseStorageReservation,
  reserveStorageCapacity,
  verifyStorageAccountHealth,
} from "../_shared/b2-storage.ts";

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

function extensionFor(mime: string) {
  const extensions: Record<string, string> = {
    "video/mp4": "mp4", "video/quicktime": "mov", "video/webm": "webm",
    "image/jpeg": "jpg", "image/png": "png", "image/webp": "webp",
  };
  return extensions[mime] ?? "bin";
}

async function dispatchVideoWorker(admin: any, videoId: string): Promise<boolean> {
  const workerUrl = Deno.env.get("FFMPEG_WORKER_URL")?.trim().replace(/\/+$/, "");
  const workerToken = Deno.env.get("FFMPEG_WORKER_TOKEN");
  if (!workerUrl || !workerToken) {
    console.warn("FFmpeg worker is not configured; the processing job remains queued.");
    return false;
  }
  const { data: shouldDispatch, error: throttleError } = await admin.rpc(
    "touch_video_processing_dispatch",
    { p_video_id: videoId },
  );
  if (throttleError) {
    console.error("Video worker dispatch check failed", throttleError);
    return false;
  }
  if (!shouldDispatch) return false;
  try {
    const response = await fetch(`${workerUrl}/process`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "x-worker-token": workerToken,
      },
      body: "{}",
      signal: AbortSignal.timeout(12_000),
    });
    if (!response.ok) {
      console.error("Video worker dispatch returned", response.status);
      return false;
    }
    return true;
  } catch (error) {
    console.error("Video worker dispatch failed", error);
    return false;
  }
}

function isUuid(value: string): boolean {
  return /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(value);
}

Deno.serve(async (request) => {
  if (request.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (request.method !== "POST") return json(405, { error: "method_not_allowed" });

  try {
    const url = Deno.env.get("SUPABASE_URL");
    const anonKey = Deno.env.get("SUPABASE_ANON_KEY");
    const authorization = request.headers.get("Authorization") ?? `Bearer ${anonKey ?? ""}`;
    if (!url || !anonKey) return json(503, { error: "server_not_configured" });

    const supabase = createClient(url, anonKey, {
      global: { headers: { Authorization: authorization } },
      auth: { persistSession: false, autoRefreshToken: false },
    });
    const { data: userData, error: userError } = await supabase.auth.getUser();

    const body = await request.json();
    const action = body?.action;

    const serviceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
    if (!serviceRoleKey) return json(503, { error: "server_not_configured" });
    const admin = createClient(url, serviceRoleKey, {
      auth: { persistSession: false, autoRefreshToken: false },
    });

    // Public playback still goes through the caller's anon/authenticated client,
    // so videos RLS and private-creator rules decide whether the row is visible.
    if (action === "playback_url" && (userError || !userData.user)) {
      const videoId = String(body.video_id ?? "");
      if (!isUuid(videoId)) return json(400, { error: "invalid_video_id" });
      const { data: video, error: selectError } = await supabase
        .from("videos")
        .select("id,visibility,status,storage_account_id,storage_key,media_type,playback_storage_key,playback_renditions,thumbnail_storage_key")
        .eq("id", videoId)
        .maybeSingle();
      if (selectError || !video || video.visibility !== "public") {
        return json(404, { error: "video_not_found" });
      }
      const playbackKey = video.media_type === "image" ? null : (video.playback_storage_key ?? video.storage_key);
      const thumbnailKey = video.media_type === "image" ? video.storage_key : video.thumbnail_storage_key;
      if (video.status !== "published" || (!playbackKey && !thumbnailKey)) {
        return json(409, { error: "post_not_ready" });
      }
      if (!video.storage_account_id) return json(503, { error: "storage_location_missing" });
      const storage = await getStorageConnection(admin, video.storage_account_id);
      const playbackUrl = playbackKey ? await getSignedUrl(
        storage.client,
        new GetObjectCommand({ Bucket: storage.bucket, Key: playbackKey }),
        { expiresIn: 900 },
      ) : null;
      const thumbnailUrl = thumbnailKey
        ? await getSignedUrl(
            storage.client,
            new GetObjectCommand({ Bucket: storage.bucket, Key: thumbnailKey }),
            { expiresIn: 900 },
          )
        : null;
      const renditionEntries = Object.entries(video.playback_renditions ?? {})
        .filter(([height, key]) => ["360", "540", "720"].includes(height) && typeof key === "string");
      const signedRenditions = Object.fromEntries(await Promise.all(renditionEntries.map(async ([height, key]) => [
        height,
        await getSignedUrl(
          storage.client,
          new GetObjectCommand({ Bucket: storage.bucket, Key: String(key) }),
          { expiresIn: 900 },
        ),
      ])));
      return json(200, {
        video_id: videoId,
        playback_url: playbackUrl,
        playback_renditions: signedRenditions,
        thumbnail_url: thumbnailUrl,
        expires_in: 900,
      });
    }

    if (userError || !userData.user) return json(401, { error: "unauthorized" });

    if (action === "create_upload") {
      const fileSize = Number(body.file_size_bytes);
      const mediaType = String(body.media_type ?? "video").toLowerCase();
      const duration = mediaType === "image" ? 0 : Number(body.duration_seconds);
      const coverSize = body.has_custom_cover === true ? Number(body.cover_size_bytes) : 0;
      const mime = String(body.mime_type ?? "").toLowerCase();
      const visibility = String(body.visibility ?? "public");
      const caption = typeof body.caption === "string" ? body.caption.trim() : null;
      const soundId = body.sound_id == null || body.sound_id === "" ? null : String(body.sound_id);

      if (!Number.isSafeInteger(fileSize) || fileSize < 1 || fileSize > 500 * 1024 * 1024) {
        return json(400, { error: "invalid_file_size" });
      }
      if (!["video", "image"].includes(mediaType)) return json(400, { error: "unsupported_media_type" });
      const allowedMimes = mediaType === "image"
        ? ["image/jpeg", "image/png", "image/webp"]
        : ["video/mp4", "video/quicktime", "video/webm"];
      if (!allowedMimes.includes(mime)) return json(400, { error: "unsupported_mime_type" });
      const maxFileBytes = mediaType === "image" ? 50 * 1024 * 1024 : 500 * 1024 * 1024;
      if (fileSize > maxFileBytes) return json(400, { error: "invalid_file_size" });
      if (mediaType === "video" && (!Number.isFinite(duration) || duration <= 0 || duration > 600)) {
        return json(400, { error: "invalid_duration" });
      }
      if (mediaType === "image" && body.has_custom_cover === true) return json(400, { error: "photo_cover_not_supported" });
      if (!["public", "followers", "private"].includes(visibility)) {
        return json(400, { error: "invalid_visibility" });
      }
      if (caption && caption.length > 2200) return json(400, { error: "caption_too_long" });
      if (soundId && !isUuid(soundId)) return json(400, { error: "invalid_sound_id" });
      if (body.has_custom_cover === true &&
          (!Number.isSafeInteger(coverSize) || coverSize < 1 || coverSize > 5 * 1024 * 1024)) {
        return json(400, { error: "invalid_cover_size" });
      }

      if (soundId && mediaType !== "video") return json(400, { error: "sound_not_supported_for_photo" });
      if (soundId) {
        const { data: sound, error: soundError } = await admin
          .from("sounds")
          .select("id,source_video_id,creator_id")
          .eq("id", soundId)
          .maybeSingle();
        if (soundError || !sound) return json(404, { error: "sound_not_found" });
        const { data: source, error: sourceError } = await admin
          .from("videos")
          .select("id,status,visibility")
          .eq("id", sound.source_video_id)
          .maybeSingle();
        if (sourceError || !source || source.status !== "published" ||
            (source.visibility !== "public" && sound.creator_id !== userData.user.id)) {
          return json(403, { error: "sound_not_available" });
        }
      }

      const { data: profile, error: profileError } = await admin
        .from("profiles")
        .select("username")
        .eq("id", userData.user.id)
        .maybeSingle();
      if (profileError || !profile?.username ||
          !/^[A-Za-z0-9._-]{1,30}$/.test(profile.username)) {
        return json(409, { error: "creator_profile_unavailable" });
      }

      const videoId = crypto.randomUUID();
      const baseKey = `videos/${userData.user.id}/${videoId}`;
      const storageKey = `${baseKey}/original.${extensionFor(mime)}`;
      const coverKey = body.has_custom_cover === true ? `${baseKey}/custom-cover.jpg` : null;
      const expiresAt = new Date(Date.now() + 30 * 60 * 1000).toISOString();
      const reservedBytes = fileSize + coverSize;

      let reservation: Awaited<ReturnType<typeof reserveStorageCapacity>> | null = null;
      try {
        const { count: candidateCount, error: candidateError } = await admin
          .from("storage_accounts")
          .select("id", { count: "exact", head: true })
          .eq("enabled", true)
          .eq("allocation_enabled", true)
          .eq("provider_authorized", true)
          .eq("health_status", "healthy")
          .eq("reconciliation_in_progress", false);
        if (candidateError) throw new Error("Unable to inspect eligible storage accounts.");

        const maxAttempts = Math.max(1, candidateCount ?? 1);
        let storage: Awaited<ReturnType<typeof getStorageConnection>> | null = null;
        for (let attempt = 0; attempt < maxAttempts; attempt++) {
          reservation = await reserveStorageCapacity(admin, reservedBytes, videoId, expiresAt);
          try {
            storage = await verifyStorageAccountHealth(admin, reservation.storage_account_id);
            break;
          } catch (healthError) {
            console.error("B2 account health check failed", reservation.account_code, healthError);
            await releaseStorageReservation(admin, reservation.reservation_id);
            reservation = null;
          }
        }
        if (!reservation || !storage) throw new Error("No reachable storage account is currently available.");

        const signPut = (key: string, contentType: string) => getSignedUrl(
          storage!.client,
          new PutObjectCommand({ Bucket: storage!.bucket, Key: key, ContentType: contentType }),
          { expiresIn: 1800 },
        );
        const uploadUrl = await signPut(storageKey, mime);
        const coverUploadUrl = coverKey ? await signPut(coverKey, "image/jpeg") : null;

        const { error: insertError } = await admin.from("videos").insert({
          id: videoId,
          user_id: userData.user.id,
          caption,
          storage_key: storageKey,
          storage_account_id: reservation.storage_account_id,
          storage_reservation_id: reservation.reservation_id,
          duration_seconds: duration,
          media_type: mediaType,
          visibility,
          status: "processing",
          file_size_bytes: fileSize,
          mime_type: mime,
          upload_expires_at: expiresAt,
          sound_id: soundId,
          thumbnail_storage_key: mediaType === "image" ? storageKey : coverKey,
        });
        if (insertError) throw insertError;

        return json(200, {
          video_id: videoId,
          upload_url: uploadUrl,
          cover_upload_url: coverUploadUrl,
          required_headers: { "Content-Type": mime },
          expires_in: 1800,
          upload_expires_at: expiresAt,
        });
      } catch (error) {
        if (reservation) {
          await releaseStorageReservation(admin, reservation.reservation_id).catch((releaseError) => {
            console.error("storage reservation release failed", releaseError);
          });
        }
        console.error("video upload reservation failed", error);
        return json(503, { error: "storage_unavailable" });
      }
    }

    if (action === "refresh_upload") {
      const videoId = String(body.video_id ?? "");
      if (!isUuid(videoId)) return json(400, { error: "invalid_video_id" });
      const { data: video, error: videoError } = await supabase
        .from("videos")
        .select("id,user_id,storage_key,storage_account_id,storage_reservation_id,thumbnail_storage_key,mime_type,media_type,upload_completed_at,status")
        .eq("id", videoId)
        .eq("user_id", userData.user.id)
        .maybeSingle();
      if (videoError || !video) return json(404, { error: "video_not_found" });
      if (video.status === "published" && video.upload_completed_at) {
        return json(200, { video_id: videoId, status: "published", upload_complete: true });
      }
      if (video.upload_completed_at) {
        if (video.media_type === "video" && video.status === "processing") {
          await dispatchVideoWorker(admin, videoId);
        }
        return json(200, { video_id: videoId, status: video.status, upload_complete: true });
      }
      if (video.status !== "processing" || !video.storage_account_id || !video.storage_reservation_id) {
        return json(409, { error: "upload_not_resumable" });
      }
      const { data: reservation, error: reservationError } = await admin
        .from("storage_reservations")
        .select("status")
        .eq("id", video.storage_reservation_id)
        .maybeSingle();
      if (reservationError || reservation?.status !== "reserved") {
        return json(410, { error: "upload_reservation_expired" });
      }

      const storage = await getStorageConnection(admin, video.storage_account_id);
      const expiresAt = new Date(Date.now() + 60 * 60 * 1000).toISOString();
      const signPut = (key: string, contentType: string) => getSignedUrl(
        storage.client,
        new PutObjectCommand({ Bucket: storage.bucket, Key: key, ContentType: contentType }),
        { expiresIn: 3600 },
      );
      const uploadUrl = await signPut(video.storage_key, String(video.mime_type).toLowerCase());
      const coverUploadUrl = video.media_type === "video" && video.thumbnail_storage_key && video.thumbnail_storage_key !== video.storage_key
        ? await signPut(video.thumbnail_storage_key, "image/jpeg")
        : null;

      const { error: reservationUpdateError } = await admin
        .from("storage_reservations")
        .update({ expires_at: expiresAt, updated_at: new Date().toISOString() })
        .eq("id", video.storage_reservation_id)
        .eq("status", "reserved");
      if (reservationUpdateError) throw reservationUpdateError;
      const { error: videoUpdateError } = await admin
        .from("videos")
        .update({ upload_expires_at: expiresAt })
        .eq("id", videoId)
        .eq("user_id", userData.user.id)
        .eq("status", "processing")
        .is("upload_completed_at", null);
      if (videoUpdateError) throw videoUpdateError;
      return json(200, {
        video_id: videoId,
        status: "processing",
        upload_complete: false,
        upload_url: uploadUrl,
        cover_upload_url: coverUploadUrl,
        expires_in: 3600,
        upload_expires_at: expiresAt,
      });
    }

    if (action === "complete_upload") {
      const videoId = String(body.video_id ?? "");
      if (!isUuid(videoId)) return json(400, { error: "invalid_video_id" });

      const { data: video, error: selectError } = await supabase
        .from("videos")
        .select("id,user_id,storage_key,storage_account_id,storage_reservation_id,thumbnail_storage_key,file_size_bytes,mime_type,media_type,upload_expires_at,upload_completed_at,status")
        .eq("id", videoId)
        .eq("user_id", userData.user.id)
        .maybeSingle();
      if (selectError || !video) return json(404, { error: "video_not_found" });
      if (video.status === "published" && video.upload_completed_at) {
        return json(200, { video_id: videoId, status: "published", upload_complete: true });
      }
      if (video.upload_completed_at) {
        if (video.media_type === "video" && video.status === "processing") {
          await dispatchVideoWorker(admin, videoId);
        }
        return json(200, { video_id: videoId, status: video.status, upload_complete: true });
      }
      if (video.status !== "processing") return json(409, { error: "upload_not_active" });
      if (!video.upload_expires_at || new Date(video.upload_expires_at).getTime() < Date.now()) {
        return json(410, { error: "upload_url_expired" });
      }
      if (!video.storage_account_id || !video.storage_reservation_id) {
        return json(503, { error: "storage_location_missing" });
      }

      const storage = await getStorageConnection(admin, video.storage_account_id);
      const verified: Array<{ key: string; kind: string; size: number; mime: string; versionId?: string }> = [];
      const sourceMime = String(video.mime_type).toLowerCase();
      const sourceHead = await storage.client.send(
        new HeadObjectCommand({ Bucket: storage.bucket, Key: video.storage_key }),
      ).catch(() => null);
      if (!sourceHead) return json(400, { error: "uploaded_source_missing" });
      const sourceSize = Number(sourceHead.ContentLength);
      const receivedMime = (sourceHead.ContentType ?? "").toLowerCase();
      if (!Number.isSafeInteger(sourceSize) || sourceSize !== Number(video.file_size_bytes) ||
          receivedMime !== sourceMime) {
        return json(400, { error: "uploaded_source_invalid" });
      }
      verified.push({
        key: video.storage_key,
        kind: video.media_type === "image" ? "post_media" : "video_source",
        size: sourceSize,
        mime: sourceMime,
        versionId: sourceHead.VersionId,
      });

      if (video.thumbnail_storage_key && video.media_type !== "image" && video.thumbnail_storage_key !== video.storage_key) {
        const coverHead = await storage.client.send(
          new HeadObjectCommand({ Bucket: storage.bucket, Key: video.thumbnail_storage_key }),
        ).catch(() => null);
        if (!coverHead) return json(400, { error: "uploaded_cover_missing" });
        const coverSize = Number(coverHead.ContentLength);
        const coverMime = (coverHead.ContentType ?? "").toLowerCase();
        if (!Number.isSafeInteger(coverSize) || coverSize < 1 ||
            coverSize > 5 * 1024 * 1024 || coverMime !== "image/jpeg") {
          return json(400, { error: "uploaded_cover_invalid" });
        }
        verified.push({
          key: video.thumbnail_storage_key,
          kind: "video_thumbnail",
          size: coverSize,
          mime: coverMime,
          versionId: coverHead.VersionId,
        });
      }

      for (const item of verified) {
        const oldBytes = await deleteSupersededStorageObjectVersions(storage, item.key, item.versionId);
        if (oldBytes > 0) {
          await markStorageObjectsDeleted(admin, video.storage_account_id, [item.key], oldBytes);
        }
      }

      const actualBytes = verified.reduce((sum, item) => sum + item.size, 0);
      await finalizeStorageReservation(
        admin,
        video.storage_reservation_id,
        actualBytes,
        verified.map((item) => ({
          object_key: item.key,
          object_kind: item.kind,
          size_bytes: item.size,
          content_type: item.mime,
        })),
      );

      const completedAt = new Date().toISOString();
      const { data: updatedVideo, error: updateError } = await admin
        .from("videos")
        .update({
          upload_completed_at: completedAt,
          status: video.media_type === "image" ? "published" : "processing",
          playback_storage_key: null,
          thumbnail_storage_key: video.media_type === "image" ? video.storage_key : video.thumbnail_storage_key,
          thumbnail_key: video.media_type === "image" ? video.storage_key : video.thumbnail_storage_key,
          processing_error: null,
          processing_completed_at: video.media_type === "image" ? completedAt : null,
        })
        .eq("id", videoId)
        .eq("user_id", userData.user.id)
        .eq("status", "processing")
        .is("upload_completed_at", null)
        .select("id")
        .maybeSingle();
      if (updateError) throw updateError;
      if (!updatedVideo) {
        const { data: current } = await admin
          .from("videos")
          .select("status,upload_completed_at,media_type")
          .eq("id", videoId)
          .eq("user_id", userData.user.id)
          .maybeSingle();
        if (!current?.upload_completed_at) return json(409, { error: "upload_state_changed" });
        if (current.media_type === "video" && current.status === "processing") {
          await dispatchVideoWorker(admin, videoId);
        }
        return json(200, {
          video_id: videoId,
          status: current.status,
          upload_complete: true,
          already_completed: true,
        });
      }

      if (video.media_type === "video") {
        await dispatchVideoWorker(admin, videoId);
        return json(200, { video_id: videoId, status: "processing", upload_complete: true });
      }
      return json(200, { video_id: videoId, status: "published", upload_complete: true });
    }

    if (action === "upload_status") {
      const videoId = String(body.video_id ?? "");
      if (!isUuid(videoId)) return json(400, { error: "invalid_video_id" });
      const { data: video, error: statusError } = await supabase
        .from("videos")
        .select("id,status,upload_completed_at,processing_error,processing_completed_at,media_type")
        .eq("id", videoId)
        .eq("user_id", userData.user.id)
        .maybeSingle();
      if (statusError || !video) return json(404, { error: "video_not_found" });
      if (video.media_type === "video" && video.upload_completed_at && video.status === "processing") {
        await dispatchVideoWorker(admin, videoId);
      }
      return json(200, {
        video_id: videoId,
        status: video.status,
        upload_complete: video.upload_completed_at !== null,
        processing_error: video.processing_error,
        processing_completed_at: video.processing_completed_at,
      });
    }

    if (action === "delete_video") {
      const videoId = String(body.video_id ?? "");
      if (!isUuid(videoId)) return json(400, { error: "invalid_video_id" });
      const { data: video, error: selectError } = await supabase
        .from("videos")
        .select("id,user_id,storage_key,storage_account_id,storage_reservation_id,playback_storage_key,playback_renditions,thumbnail_storage_key")
        .eq("id", videoId)
        .eq("user_id", userData.user.id)
        .maybeSingle();
      if (selectError || !video) return json(404, { error: "video_not_found" });
      if (video.storage_key && !video.storage_account_id) {
        return json(503, { error: "storage_location_missing", message: "The original media storage location is missing. The post was not deleted." });
      }

      // Stop a queued or active FFmpeg job before sweeping the video's folder.
      // Active workers acknowledge cancellation through their next heartbeat.
      const { data: processingJob, error: jobError } = await admin
        .from("video_processing_jobs")
        .select("id,status,claimed_at")
        .eq("video_id", videoId)
        .maybeSingle();
      if (jobError) throw jobError;
      if (processingJob?.status === "pending") {
        const { error: cancelError } = await admin.from("video_processing_jobs")
          .update({
            status: "failed",
            claimed_at: null,
            last_error: "Cancelled because the creator deleted this post.",
            updated_at: new Date().toISOString(),
          })
          .eq("id", processingJob.id)
          .eq("status", "pending");
        if (cancelError) throw cancelError;
      } else if (processingJob?.status === "processing") {
        const { error: cancelError } = await admin.from("video_processing_jobs")
          .update({
            status: "failed",
            last_error: "Cancelled because the creator deleted this post.",
            updated_at: new Date().toISOString(),
          })
          .eq("id", processingJob.id)
          .eq("status", "processing");
        if (cancelError) throw cancelError;
      }

      // Re-read after the update to catch a worker that claimed the job at
      // the same moment deletion began.
      let jobToWaitFor: { status: string; claimed_at: string | null } | null = null;
      if (processingJob?.id) {
        const { data: currentJob, error: currentJobError } = await admin
          .from("video_processing_jobs")
          .select("status,claimed_at")
          .eq("id", processingJob.id)
          .maybeSingle();
        if (currentJobError) throw currentJobError;
        jobToWaitFor = currentJob;

        if (currentJob?.status === "processing") {
          const { error: lateCancelError } = await admin.from("video_processing_jobs")
            .update({
              status: "failed",
              last_error: "Cancelled because the creator deleted this post.",
              updated_at: new Date().toISOString(),
            })
            .eq("id", processingJob.id)
            .eq("status", "processing");
          if (lateCancelError) throw lateCancelError;
          const { data: cancelledJob, error: cancelledJobError } = await admin
            .from("video_processing_jobs")
            .select("status,claimed_at")
            .eq("id", processingJob.id)
            .maybeSingle();
          if (cancelledJobError) throw cancelledJobError;
          jobToWaitFor = cancelledJob;
        }
      }

      if (jobToWaitFor?.status === "processing" || jobToWaitFor?.claimed_at) {
        const deadline = Date.now() + 20_000;
        let workerStopped = false;
        while (Date.now() < deadline) {
          const { data: currentJob, error: currentJobError } = await admin
            .from("video_processing_jobs")
            .select("status,claimed_at")
            .eq("id", processingJob!.id)
            .maybeSingle();
          if (currentJobError) throw currentJobError;
          if (!currentJob || (currentJob.status !== "processing" && !currentJob.claimed_at)) {
            workerStopped = true;
            break;
          }
          if (currentJob.status === "failed" && currentJob.claimed_at) {
            const claimedAt = Date.parse(currentJob.claimed_at);
            if (Number.isFinite(claimedAt) && claimedAt < Date.now() - 20 * 60_000) {
              const { error: staleError } = await admin.from("video_processing_jobs")
                .update({ claimed_at: null, updated_at: new Date().toISOString() })
                .eq("id", processingJob!.id)
                .eq("status", "failed");
              if (staleError) throw staleError;
              workerStopped = true;
              break;
            }
          }
          await new Promise((resolve) => setTimeout(resolve, 250));
        }
        if (!workerStopped) {
          return json(503, {
            error: "processing_cancel_pending",
            message: "The video worker is still finishing an upload. Nothing has been removed yet. Please try deleting again shortly.",
          });
        }
      }

      let storageUsageCommitted = !video.storage_reservation_id;
      if (video.storage_reservation_id) {
        const { data: reservation, error: reservationError } = await admin
          .from("storage_reservations")
          .select("status")
          .eq("id", video.storage_reservation_id)
          .maybeSingle();
        if (reservationError) throw reservationError;
        storageUsageCommitted = reservation?.status === "committed";
      }

      const { data: sounds, error: soundError } = await admin
        .from("sounds")
        .select("audio_storage_key,storage_account_id")
        .eq("source_video_id", videoId);
      if (soundError) throw soundError;

      const { data: inventoryObjects, error: inventoryError } = await admin
        .from("storage_objects")
        .select("object_key,storage_account_id")
        .eq("video_id", videoId)
        .neq("status", "deleted");
      if (inventoryError) throw inventoryError;
      const { data: downloadAsset, error: downloadAssetError } = await admin
        .from("video_download_assets")
        .select("object_key,storage_account_id")
        .eq("video_id", videoId)
        .maybeSingle();
      if (downloadAssetError) throw downloadAssetError;

      const objectsByAccount = new Map<string, string[]>();
      const addObject = (accountId: string | null, key: unknown) => {
        if (!accountId || typeof key !== "string" || !key) return;
        const keys = objectsByAccount.get(accountId) ?? [];
        if (!keys.includes(key)) keys.push(key);
        objectsByAccount.set(accountId, keys);
      };
      for (const object of inventoryObjects ?? []) {
        addObject(object.storage_account_id, object.object_key);
      }
      addObject(video.storage_account_id, video.storage_key);
      addObject(video.storage_account_id, video.playback_storage_key);
      addObject(video.storage_account_id, video.thumbnail_storage_key);
      for (const key of Object.values(video.playback_renditions ?? {})) {
        addObject(video.storage_account_id, key);
      }
      addObject(downloadAsset?.storage_account_id ?? video.storage_account_id, downloadAsset?.object_key);
      for (const sound of sounds ?? []) addObject(sound.storage_account_id, sound.audio_storage_key);

      try {
        for (const [accountId, keys] of objectsByAccount) {
          const storage = await getStorageConnection(admin, accountId);
          if (storage.account.reconciliation_in_progress) {
            throw new Error("Storage is being reconciled; retry deletion shortly.");
          }

          // All original, playback, thumbnail, branded-download and custom-cover
          // objects live below this per-video folder. Include unregistered files too.
          if (accountId === video.storage_account_id && video.storage_key) {
            const slash = video.storage_key.lastIndexOf("/");
            const videoPrefix = slash >= 0 ? video.storage_key.slice(0, slash + 1) : "";
            if (!videoPrefix) throw new Error("The video's storage folder could not be identified.");
            const folderKeys = await listStorageObjectKeysByPrefix(storage, videoPrefix);
            for (const key of folderKeys) {
              if (!keys.includes(key)) keys.push(key);
            }
          }

          await markStorageObjectsPendingDelete(admin, accountId, keys);
          let removedBytes = 0;
          for (const key of keys) {
            removedBytes += await deleteAllStorageObjectVersions(storage, key);
          }
          await markStorageObjectsDeleted(
            admin,
            accountId,
            keys,
            storageUsageCommitted ? removedBytes : undefined,
          );
        }
      } catch (deleteError) {
        for (const [accountId, keys] of objectsByAccount) {
          await admin.from("storage_objects")
            .update({ status: "pending_delete" })
            .eq("storage_account_id", accountId)
            .in("object_key", keys)
            .neq("status", "deleted");
        }
        console.error("video storage deletion pending", deleteError);
        return json(503, { error: "storage_delete_pending", message: "Some stored files could not be removed. The post was kept so deletion can be retried safely." });
      }

      if (video.storage_reservation_id) {
        await releaseStorageReservation(admin, video.storage_reservation_id);
      }
      const { error: deleteError } = await admin
        .from("videos")
        .delete()
        .eq("id", videoId)
        .eq("user_id", userData.user.id);
      if (deleteError) {
        console.error("video delete failed", deleteError);
        return json(500, { error: "video_delete_failed" });
      }
      return json(200, { video_id: videoId, deleted: true, storage_objects_deleted: true });
    }

    if (action === "download_url") {
      const videoId = String(body.video_id ?? "");
      if (!isUuid(videoId)) return json(400, { error: "invalid_video_id" });
      const { data: video, error: selectError } = await supabase
        .from("videos")
        .select("id,user_id,visibility,status,storage_account_id,storage_key,mime_type,media_type")
        .eq("id", videoId)
        .maybeSingle();
      if (selectError || !video) return json(404, { error: "video_not_found" });
      if (video.user_id !== userData.user.id && video.visibility !== "public") {
        if (video.visibility !== "followers") return json(403, { error: "video_access_denied" });
        const { data: follow, error: followError } = await supabase
          .from("follows")
          .select("follower_id")
          .eq("follower_id", userData.user.id)
          .eq("following_id", video.user_id)
          .maybeSingle();
        if (followError || !follow) return json(403, { error: "video_access_denied" });
      }
      if (video.status === "processing") {
        return json(200, { video_id: videoId, ready: false, status: "preparing" });
      }
      if (video.status === "failed") {
        return json(200, {
          video_id: videoId, ready: false, status: "failed",
          message: "This post could not be prepared for download. Please try uploading it again.",
        });
      }
      if (video.status !== "published") return json(409, { error: "video_not_ready" });

      let downloadKey = video.storage_key;
      let downloadAccountId = video.storage_account_id;
      let mime = String(video.mime_type ?? (video.media_type === "image" ? "image/jpeg" : "video/mp4"));
      if (video.media_type === "video") {
        const { data: asset, error: assetError } = await admin
          .from("video_download_assets")
          .select("storage_account_id,object_key,status,content_type,last_error")
          .eq("video_id", videoId)
          .maybeSingle();
        if (assetError) throw assetError;
        if (!asset || asset.status === "pending" || asset.status === "processing") {
          return json(200, { video_id: videoId, ready: false, status: "preparing" });
        }
        if (asset.status === "failed") {
          return json(200, {
            video_id: videoId, ready: false, status: "failed",
            message: "The branded download could not be prepared. Please try again later.",
          });
        }
        if (asset.status !== "ready") return json(409, { error: "download_not_ready" });
        downloadKey = asset.object_key;
        downloadAccountId = asset.storage_account_id;
        mime = asset.content_type;
      }
      if (!downloadAccountId) return json(503, { error: "storage_location_missing" });

      const storage = await getStorageConnection(admin, downloadAccountId);
      const extension = video.media_type === "video" ? "mp4" : extensionFor(mime);
      const downloadUrl = await getSignedUrl(
        storage.client,
        new GetObjectCommand({
          Bucket: storage.bucket,
          Key: downloadKey,
          ResponseContentType: mime,
          ResponseContentDisposition: `attachment; filename="SephLoop-${video.id}.${extension}"`,
        }),
        { expiresIn: 300 },
      );
      return json(200, {
        video_id: videoId, ready: true, status: "ready",
        download_url: downloadUrl, file_name: `SephLoop-${video.id}.${extension}`,
        content_type: mime, expires_in: 300,
      });
    }

    if (action === "playback_url") {
      const videoId = String(body.video_id ?? "");
      if (!isUuid(videoId)) return json(400, { error: "invalid_video_id" });
      const { data: video, error: selectError } = await supabase
        .from("videos")
        .select("id,user_id,visibility,status,storage_account_id,storage_key,media_type,playback_storage_key,playback_renditions,thumbnail_storage_key")
        .eq("id", videoId)
        .maybeSingle();
      if (selectError || !video) return json(404, { error: "video_not_found" });
      if (video.user_id !== userData.user.id && video.visibility !== "public") {
        if (video.visibility !== "followers") return json(403, { error: "video_access_denied" });
        const { data: follow, error: followError } = await supabase
          .from("follows")
          .select("follower_id")
          .eq("follower_id", userData.user.id)
          .eq("following_id", video.user_id)
          .maybeSingle();
        if (followError || !follow) return json(403, { error: "video_access_denied" });
      }
      const playbackKey = video.media_type === "image" ? null : (video.playback_storage_key ?? video.storage_key);
      const thumbnailKey = video.media_type === "image" ? video.storage_key : video.thumbnail_storage_key;
      if (video.status !== "published" || (!playbackKey && !thumbnailKey)) {
        return json(409, { error: "post_not_ready" });
      }
      if (!video.storage_account_id) return json(503, { error: "storage_location_missing" });

      const storage = await getStorageConnection(admin, video.storage_account_id);
      const playbackUrl = playbackKey ? await getSignedUrl(
        storage.client,
        new GetObjectCommand({ Bucket: storage.bucket, Key: playbackKey }),
        { expiresIn: 900 },
      ) : null;
      const thumbnailUrl = thumbnailKey
        ? await getSignedUrl(
            storage.client,
            new GetObjectCommand({ Bucket: storage.bucket, Key: thumbnailKey }),
            { expiresIn: 900 },
          )
        : null;
      const renditionEntries = Object.entries(video.playback_renditions ?? {})
        .filter(([height, key]) => ["360", "540", "720"].includes(height) && typeof key === "string");
      const signedRenditions = Object.fromEntries(await Promise.all(renditionEntries.map(async ([height, key]) => [
        height,
        await getSignedUrl(
          storage.client,
          new GetObjectCommand({ Bucket: storage.bucket, Key: String(key) }),
          { expiresIn: 900 },
        ),
      ])));
      return json(200, {
        video_id: videoId,
        playback_url: playbackUrl,
        playback_renditions: signedRenditions,
        thumbnail_url: thumbnailUrl,
        expires_in: 900,
      });
    }

    return json(400, { error: "unsupported_action" });
  } catch (error) {
    console.error("video-upload error", error);
    const message = error instanceof Error ? error.message : "";
    if (message.includes("Missing storage configuration") ||
        message.includes("storage account") ||
        message.includes("storage connection")) {
      return json(503, { error: "storage_unavailable" });
    }
    return json(500, { error: "internal_error" });
  }
});
