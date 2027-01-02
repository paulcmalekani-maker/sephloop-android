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
  markStorageObjectsDeleted,
  releaseStorageReservation,
  reserveStorageCapacity,
} from "../_shared/b2-storage.ts";

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  });

function safeEqual(left: string, right: string): boolean {
  const a = new TextEncoder().encode(left);
  const b = new TextEncoder().encode(right);
  if (a.length !== b.length) return false;
  let difference = 0;
  for (let index = 0; index < a.length; index++) difference |= a[index] ^ b[index];
  return difference === 0;
}

function isUuid(value: unknown): value is string {
  return typeof value === "string" &&
    /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(value);
}

function outputKeys(storageKey: string) {
  const slash = storageKey.lastIndexOf("/");
  const base = slash >= 0 ? storageKey.slice(0, slash) : storageKey;
  return {
    playback_360: `${base}/processed/playback-360.mp4`,
    playback_540: `${base}/processed/playback-540.mp4`,
    playback_720: `${base}/processed/playback-720.mp4`,
    thumbnail: `${base}/processed/thumbnail.jpg`,
    branded_download: `${base}/processed/branded-download.mp4`,
  };
}

function retryDelayMs(attempts: number) {
  return Math.min(4 * 60_000, 30_000 * (2 ** Math.max(0, attempts - 1)));
}

async function createAdminClient() {
  const url = Deno.env.get("SUPABASE_URL");
  const serviceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  if (!url || !serviceRoleKey) throw new Error("Supabase worker credentials are not configured.");
  return createClient(url, serviceRoleKey, {
    auth: { persistSession: false, autoRefreshToken: false },
  });
}

async function cleanupFailedOutputs(admin: ReturnType<typeof createClient>, video: any, reservationId: string | null) {
  if (!reservationId || !video?.storage_key) return;
  const { data: reservation, error: reservationError } = await admin.from("storage_reservations")
    .select("status,storage_account_id")
    .eq("id", reservationId)
    .maybeSingle();
  if (reservationError) throw reservationError;
  if (reservation?.status !== "reserved" || !reservation.storage_account_id) return;

  // Delete every partial output before releasing its capacity reservation.
  // If B2 deletion fails, keep the reservation so storage is never under-counted.
  const storage = await getStorageConnection(admin, reservation.storage_account_id);
  const keys = outputKeys(video.storage_key);
  await Promise.all(Object.values(keys).map((key) => deleteAllStorageObjectVersions(storage, key)));
  await releaseStorageReservation(admin, reservationId);
}

async function failClaim(admin: ReturnType<typeof createClient>, job: any, video: any, message: string) {
  const { data, error } = await admin.rpc("fail_video_processing_job", {
    p_job_id: job.id,
    p_error: message.slice(0, 1500),
  });
  if (error) throw error;
  if (data?.terminal) await cleanupFailedOutputs(admin, video, data.reservation_id ?? null);
}

async function claimJob(admin: ReturnType<typeof createClient>) {
  // Clean up jobs whose final worker attempt died without reporting a failure.
  const staleBefore = new Date(Date.now() - 20 * 60_000).toISOString();
  const { data: staleJobs, error: staleError } = await admin.from("video_processing_jobs")
    .select("id,video_id,output_reservation_id")
    .eq("status", "processing")
    .gte("attempts", 5)
    .lt("claimed_at", staleBefore);
  if (staleError) throw staleError;
  for (const staleJob of staleJobs ?? []) {
    const { data: staleVideo, error: staleVideoError } = await admin.from("videos")
      .select("id,storage_key,storage_account_id")
      .eq("id", staleJob.video_id)
      .maybeSingle();
    if (staleVideoError) throw staleVideoError;
    await failClaim(admin, staleJob, staleVideo, "The processing worker stopped before completing the final attempt.");
  }

  const { data, error } = await admin.rpc("claim_video_processing_job");
  if (error) throw error;
  const job = Array.isArray(data) ? data[0] : data;
  if (!job) return null;

  const { data: video, error: videoError } = await admin.from("videos")
    .select("id,user_id,storage_key,storage_account_id,file_size_bytes,thumbnail_storage_key,status,media_type,upload_completed_at")
    .eq("id", job.video_id)
    .maybeSingle();
  if (videoError) throw videoError;
  if (!video || video.status !== "processing" || !video.upload_completed_at || video.media_type !== "video") {
    if (video?.storage_key) {
      await cleanupFailedOutputs(admin, video, job.output_reservation_id ?? null);
    }
    await admin.from("video_processing_jobs").update({
      status: "failed", claimed_at: null, output_reservation_id: null,
      last_error: "The source post is no longer eligible for processing.",
      updated_at: new Date().toISOString(),
    }).eq("id", job.id);
    return null;
  }

  try {
    const { data: profile, error: profileError } = await admin.from("profiles")
      .select("username")
      .eq("id", video.user_id)
      .maybeSingle();
    if (profileError) throw profileError;
    const username = String(profile?.username ?? "creator").replace(/[^A-Za-z0-9._-]/g, "").slice(0, 30) || "creator";
    const keys = outputKeys(video.storage_key);
    const storage = await getStorageConnection(admin, video.storage_account_id);

    let reservationId = job.output_reservation_id as string | null;
    if (reservationId) {
      const { data: reservation, error: reservationError } = await admin.from("storage_reservations")
        .select("status")
        .eq("id", reservationId)
        .maybeSingle();
      if (reservationError) throw reservationError;
      if (!reservation || !["reserved", "committed"].includes(reservation.status)) reservationId = null;
    }
    if (!reservationId) {
      // Budget for three playback renditions, the branded download and
      // a thumbnail, with headroom for variable source codecs and bitrates.
      // Finalization can atomically top this up if a real output is larger.
      const requestedBytes = Math.ceil(Number(video.file_size_bytes || 0) * 5 + 32 * 1024 * 1024);
      const { data: reserved, error: reserveError } = await admin.rpc("reserve_b2_storage_for_account", {
        p_storage_account_id: video.storage_account_id,
        p_requested_bytes: requestedBytes,
        p_video_id: video.id,
        p_expires_at: new Date(Date.now() + 24 * 60 * 60_000).toISOString(),
      });
      if (reserveError || !reserved) {
        throw new Error(reserveError?.message || "Could not reserve storage for processed video files.");
      }
      reservationId = String(reserved);
      const { error: saveReservationError } = await admin.from("video_processing_jobs")
        .update({ output_reservation_id: reservationId, updated_at: new Date().toISOString() })
        .eq("id", job.id);
      if (saveReservationError) throw saveReservationError;
    }

    const { error: assetError } = await admin.from("video_download_assets").upsert({
      video_id: video.id,
      storage_account_id: video.storage_account_id,
      object_key: keys.branded_download,
      status: "processing",
      creator_username: username,
      watermark_version: "moving-v1",
      last_error: null,
      next_retry_at: null,
      updated_at: new Date().toISOString(),
    }, { onConflict: "video_id" });
    if (assetError) throw assetError;

    const sourceUrl = await getSignedUrl(
      storage.client,
      new GetObjectCommand({ Bucket: storage.bucket, Key: video.storage_key }),
      { expiresIn: 3600 },
    );
    const outputNames = ["playback_360", "playback_540", "playback_720"];
    if (!video.thumbnail_storage_key) outputNames.push("thumbnail");
    outputNames.push("branded_download");

    const outputs = await Promise.all(outputNames.map(async (name) => {
      const key = keys[name as keyof typeof keys];
      const contentType = name === "thumbnail" ? "image/jpeg" : "video/mp4";
      const uploadUrl = await getSignedUrl(
        storage.client,
        new PutObjectCommand({ Bucket: storage.bucket, Key: key, ContentType: contentType }),
        { expiresIn: 3600 },
      );
      return { name, object_key: key, content_type: contentType, upload_url: uploadUrl };
    }));

    return {
      job_id: job.id,
      video_id: video.id,
      username,
      source_url: sourceUrl,
      outputs,
    };
  } catch (error) {
    const message = error instanceof Error ? error.message : "Could not prepare the video processing job.";
    await failClaim(admin, job, video, message);
    return null;
  }
}

async function completeJob(admin: ReturnType<typeof createClient>, body: any) {
  if (!isUuid(body.job_id) || !isUuid(body.video_id)) return json(400, { error: "invalid_job" });
  const { data: job, error: jobError } = await admin.from("video_processing_jobs")
    .select("id,video_id,status,output_reservation_id")
    .eq("id", body.job_id)
    .maybeSingle();
  if (jobError) throw jobError;
  if (!job) return json(404, { error: "processing_job_not_found" });
  if (job.status === "completed") return json(200, { ok: true, already_completed: true });
  if (job.status !== "processing" || job.video_id !== body.video_id) return json(409, { error: "processing_job_not_active" });

  const { data: video, error: videoError } = await admin.from("videos")
    .select("id,user_id,storage_key,storage_account_id,thumbnail_storage_key,status,upload_completed_at")
    .eq("id", job.video_id)
    .maybeSingle();
  if (videoError) throw videoError;
  if (!video || video.status !== "processing" || !video.upload_completed_at) return json(409, { error: "video_not_processing" });

  const keys = outputKeys(video.storage_key);
  const reported = body.outputs && typeof body.outputs === "object" ? body.outputs : {};
  const renditionInput = body.playback_renditions && typeof body.playback_renditions === "object"
    ? body.playback_renditions : {};
  const renditions: Record<string, string> = {};
  for (const height of ["360", "540", "720"]) {
    const name = `playback_${height}`;
    if (renditionInput[height] === keys[name as keyof typeof keys] && reported[name]?.object_key === renditionInput[height]) {
      renditions[height] = renditionInput[height];
    }
  }
  const preferredPlaybackKey = renditions["720"] ?? renditions["540"] ?? renditions["360"];
  if (!preferredPlaybackKey || !reported.branded_download || reported.branded_download.object_key !== keys.branded_download) {
    return json(400, { error: "required_processed_outputs_missing" });
  }
  if (!video.thumbnail_storage_key && reported.thumbnail?.object_key !== keys.thumbnail) {
    return json(400, { error: "generated_thumbnail_missing" });
  }

  const storage = await getStorageConnection(admin, video.storage_account_id);
  const verifiedObjects: Array<{ object_key: string; object_kind: string; size_bytes: number; content_type: string }> = [];
  const names = Object.keys(reported);
  for (const name of names) {
    if (!["playback_360", "playback_540", "playback_720", "thumbnail", "branded_download"].includes(name)) {
      return json(400, { error: "unexpected_processed_output" });
    }
    const key = keys[name as keyof typeof keys];
    const expectedType = name === "thumbnail" ? "image/jpeg" : "video/mp4";
    const item = reported[name];
    if (!item || item.object_key !== key || item.content_type !== expectedType ||
        !Number.isSafeInteger(Number(item.size_bytes)) || Number(item.size_bytes) < 1) {
      return json(400, { error: "invalid_processed_output_metadata" });
    }
    const head = await storage.client.send(new HeadObjectCommand({ Bucket: storage.bucket, Key: key }));
    const actualSize = Number(head.ContentLength);
    const actualType = String(head.ContentType ?? "").split(";")[0].trim().toLowerCase();
    if (!Number.isSafeInteger(actualSize) || actualSize !== Number(item.size_bytes) || actualType !== expectedType) {
      return json(400, { error: "processed_output_verification_failed" });
    }
    const oldBytes = await deleteSupersededStorageObjectVersions(storage, key, head.VersionId);
    if (oldBytes > 0) await markStorageObjectsDeleted(admin, video.storage_account_id, [key], oldBytes);
    verifiedObjects.push({
      object_key: key,
      object_kind: name.startsWith("playback_") ? "video_playback" :
        name === "thumbnail" ? "video_thumbnail" : "video_download_watermarked",
      size_bytes: actualSize,
      content_type: expectedType,
    });
  }

  const reservationId = job.output_reservation_id;
  if (!reservationId) return json(409, { error: "output_storage_reservation_missing" });
  const actualBytes = verifiedObjects.reduce((sum, item) => sum + item.size_bytes, 0);
  await finalizeStorageReservation(admin, reservationId, actualBytes, verifiedObjects);

  const thumbnailKey = video.thumbnail_storage_key ?? keys.thumbnail;
  const duration = Math.min(600, Math.max(0, Number(body.duration_seconds) || 0));
  const brandedSize = Number(reported.branded_download.size_bytes);
  const { data: completed, error: completionError } = await admin.rpc("complete_video_processing_job", {
    p_job_id: job.id,
    p_video_id: video.id,
    p_playback_key: preferredPlaybackKey,
    p_playback_renditions: renditions,
    p_thumbnail_key: thumbnailKey,
    p_branded_size: brandedSize,
    p_duration_seconds: duration,
  });
  if (completionError) throw completionError;
  if (completed !== true) throw new Error("The post changed before processing could finish.");

  return json(200, { ok: true, video_id: video.id, status: "published", download_ready: true });
}

async function failJob(admin: ReturnType<typeof createClient>, body: any) {
  if (!isUuid(body.job_id)) return json(400, { error: "invalid_job_id" });
  const { data: job, error: jobError } = await admin.from("video_processing_jobs")
    .select("id,video_id,status")
    .eq("id", body.job_id)
    .maybeSingle();
  if (jobError) throw jobError;
  if (!job || job.status === "completed" || job.status === "failed") return json(200, { ok: true, ignored: true });

  const message = String(body.error ?? "Video processing failed.").slice(0, 1500);
  const { data: failure, error: failureError } = await admin.rpc("fail_video_processing_job", {
    p_job_id: job.id,
    p_error: message,
  });
  if (failureError) throw failureError;
  if (failure?.ignored) return json(200, { ok: true, ignored: true });

  if (failure?.terminal && failure.reservation_id) {
    const { data: video } = await admin.from("videos")
      .select("storage_key")
      .eq("id", job.video_id)
      .maybeSingle();
    if (video) await cleanupFailedOutputs(admin, video, failure.reservation_id).catch((error) => {
      console.error("Could not clean failed video outputs", error);
    });
  }
  return json(200, { ok: true, terminal: Boolean(failure?.terminal), retry_at: failure?.retry_at ?? null });
}

Deno.serve(async (request) => {
  if (request.method !== "POST") return json(405, { error: "method_not_allowed" });
  const expectedToken = Deno.env.get("FFMPEG_WORKER_TOKEN") ?? "";
  const suppliedToken = request.headers.get("x-worker-token") ?? "";
  if (!expectedToken || !safeEqual(suppliedToken, expectedToken)) {
    return json(401, { error: "unauthorized" });
  }

  try {
    const body = await request.json();
    const admin = await createAdminClient();
    switch (body?.action) {
      case "claim": {
        const job = await claimJob(admin);
        return json(200, { job });
      }
      case "heartbeat": {
        if (!isUuid(body.job_id)) return json(400, { error: "invalid_job_id" });
        const now = new Date().toISOString();
        const { data, error } = await admin.from("video_processing_jobs")
          .update({ claimed_at: now, updated_at: now })
          .eq("id", body.job_id)
          .eq("status", "processing")
          .select("id")
          .maybeSingle();
        if (error) throw error;
        if (data) return json(200, { ok: true });

        const { data: current, error: currentError } = await admin.from("video_processing_jobs")
          .select("status")
          .eq("id", body.job_id)
          .maybeSingle();
        if (currentError) throw currentError;
        if (current?.status === "failed") {
          const { error: acknowledgeError } = await admin.from("video_processing_jobs")
            .update({ claimed_at: null, updated_at: now })
            .eq("id", body.job_id)
            .eq("status", "failed");
          if (acknowledgeError) throw acknowledgeError;
          return json(200, { ok: true, cancelled: true });
        }
        return json(409, { error: "processing_job_not_active" });
      }
      case "complete":
        return await completeJob(admin, body);
      case "fail":
        return await failJob(admin, body);
      default:
        return json(400, { error: "unsupported_action" });
    }
  } catch (error) {
    console.error("video-processing error", error);
    return json(500, { error: "processing_service_error" });
  }
});
