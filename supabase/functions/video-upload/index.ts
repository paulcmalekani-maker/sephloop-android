import { createClient } from "npm:@supabase/supabase-js@2.121.0";
import {
  GetObjectCommand,
  HeadObjectCommand,
  PutObjectCommand,
} from "npm:@aws-sdk/client-s3@3.850.0";
import type { HeadObjectCommandOutput } from "npm:@aws-sdk/client-s3@3.850.0";
import { getSignedUrl } from "npm:@aws-sdk/s3-request-presigner@3.850.0";
import {
  deleteAllStorageObjectVersions,
  deleteSupersededStorageObjectVersions,
  finalizeStorageReservation,
  getStorageConnection,
  markStorageObjectsDeleted,
  markStorageObjectsPendingDelete,
  recordStorageObject,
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
  return mime === "video/quicktime" ? "mov" : mime === "video/webm" ? "webm" : "mp4";
}

function isUuid(value: string): boolean {
  return /^[0-9a-f-]{36}$/i.test(value);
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
        .select("id,visibility,status,storage_account_id,playback_storage_key,thumbnail_storage_key")
        .eq("id", videoId)
        .maybeSingle();
      if (selectError || !video || video.visibility !== "public") {
        return json(404, { error: "video_not_found" });
      }
      if (video.status !== "published" || !video.playback_storage_key) {
        return json(409, { error: "video_not_ready" });
      }
      if (!video.storage_account_id) return json(503, { error: "storage_location_missing" });
      const storage = await getStorageConnection(admin, video.storage_account_id);
      const playbackUrl = await getSignedUrl(
        storage.client,
        new GetObjectCommand({ Bucket: storage.bucket, Key: video.playback_storage_key }),
        { expiresIn: 900 },
      );
      const thumbnailUrl = video.thumbnail_storage_key
        ? await getSignedUrl(
            storage.client,
            new GetObjectCommand({ Bucket: storage.bucket, Key: video.thumbnail_storage_key }),
            { expiresIn: 900 },
          )
        : null;
      return json(200, {
        video_id: videoId,
        playback_url: playbackUrl,
        thumbnail_url: thumbnailUrl,
        expires_in: 900,
      });
    }

    if (userError || !userData.user) return json(401, { error: "unauthorized" });

    if (action === "create_upload") {
      const fileSize = Number(body.file_size_bytes);
      const duration = Number(body.duration_seconds);
      const mime = String(body.mime_type ?? "").toLowerCase();
      const visibility = String(body.visibility ?? "public");
      const caption = typeof body.caption === "string" ? body.caption.trim() : null;
      const soundId = body.sound_id == null || body.sound_id === "" ? null : String(body.sound_id);
      const hasCustomCover = body.has_custom_cover === true;

      if (soundId && !isUuid(soundId)) return json(400, { error: "invalid_sound_id" });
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

      if (!Number.isSafeInteger(fileSize) || fileSize < 1 || fileSize > 500 * 1024 * 1024) {
        return json(400, { error: "invalid_file_size", message: "Video must be between 1 byte and 500 MB." });
      }
      if (!["video/mp4", "video/quicktime", "video/webm"].includes(mime)) {
        return json(400, { error: "unsupported_mime_type" });
      }
      if (!Number.isFinite(duration) || duration <= 0 || duration > 600) {
        return json(400, { error: "invalid_duration", message: "Video duration must be at most 10 minutes." });
      }
      if (!["public", "followers", "private"].includes(visibility)) {
        return json(400, { error: "invalid_visibility" });
      }
      if (caption && caption.length > 2200) return json(400, { error: "caption_too_long" });

      const videoId = crypto.randomUUID();
      const storageKey = `videos/${userData.user.id}/${videoId}/source.${extensionFor(mime)}`;
      const expiresAt = new Date(Date.now() + 10 * 60 * 1000).toISOString();
      const coverStorageKey = hasCustomCover
        ? `videos/${userData.user.id}/${videoId}/custom-cover.jpg`
        : null;
      const reservedBytes = fileSize + (hasCustomCover ? 5 * 1024 * 1024 : 0);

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
        if (!reservation || !storage) {
          throw new Error("No reachable storage account is currently available.");
        }

        const uploadUrl = await getSignedUrl(
          storage.client,
          new PutObjectCommand({
            Bucket: storage.bucket,
            Key: storageKey,
            ContentType: mime,
          }),
          { expiresIn: 600 },
        );
        const coverUploadUrl = coverStorageKey
          ? await getSignedUrl(
              storage.client,
              new PutObjectCommand({
                Bucket: storage.bucket,
                Key: coverStorageKey,
                ContentType: "image/jpeg",
              }),
              { expiresIn: 600 },
            )
          : null;

        const { error: insertError } = await admin.from("videos").insert({
          id: videoId,
          user_id: userData.user.id,
          caption,
          storage_key: storageKey,
          storage_account_id: reservation.storage_account_id,
          storage_reservation_id: reservation.reservation_id,
          duration_seconds: duration,
          visibility,
          status: "processing",
          file_size_bytes: fileSize,
          mime_type: mime,
          upload_expires_at: expiresAt,
          sound_id: soundId,
          thumbnail_storage_key: coverStorageKey,
        });
        if (insertError) throw insertError;

        return json(200, {
          video_id: videoId,
          storage_key: storageKey,
          upload_url: uploadUrl,
          cover_upload_url: coverUploadUrl,
          required_headers: { "Content-Type": mime },
          expires_in: 600,
          upload_expires_at: expiresAt,
        });
      } catch (error) {
        if (reservation) {
          await releaseStorageReservation(admin, reservation.reservation_id).catch((releaseError) => {
            console.error("storage reservation release failed", releaseError);
          });
        }
        console.error("video upload reservation failed", error);
        const message = error instanceof Error ? error.message : "";
        if (message.includes("No healthy storage") ||
            message.includes("safe allocation limits") ||
            message.includes("capacity must be configured")) {
          return json(503, { error: "storage_capacity_unavailable", message });
        }
        return json(503, { error: "storage_unavailable" });
      }
    }

    if (action === "complete_upload") {
      const videoId = String(body.video_id ?? "");
      if (!isUuid(videoId)) return json(400, { error: "invalid_video_id" });

      const { data: video, error: selectError } = await supabase
        .from("videos")
        .select("id,user_id,storage_key,storage_account_id,storage_reservation_id,thumbnail_storage_key,file_size_bytes,mime_type,upload_expires_at,upload_completed_at,status")
        .eq("id", videoId)
        .eq("user_id", userData.user.id)
        .maybeSingle();
      if (selectError || !video) return json(404, { error: "video_not_found" });
      if (video.upload_completed_at) {
        return json(200, { video_id: videoId, status: "processing", already_completed: true });
      }
      if (!video.upload_expires_at || new Date(video.upload_expires_at).getTime() < Date.now()) {
        return json(410, { error: "upload_url_expired" });
      }
      if (!video.storage_account_id || !video.storage_reservation_id) {
        return json(503, { error: "storage_location_missing" });
      }

      const storage = await getStorageConnection(admin, video.storage_account_id);
      let sourceObject: HeadObjectCommandOutput;
      try {
        sourceObject = await storage.client.send(
          new HeadObjectCommand({ Bucket: storage.bucket, Key: video.storage_key }),
        );
      } catch {
        return json(400, { error: "uploaded_file_missing" });
      }

      const sourceSize = Number(sourceObject.ContentLength);
      const sourceMime = (sourceObject.ContentType ?? "").toLowerCase();
      if (!Number.isSafeInteger(sourceSize) || sourceSize < 1 ||
          sourceSize !== Number(video.file_size_bytes) ||
          sourceMime !== String(video.mime_type).toLowerCase()) {
        const cleanupKeys = [
          video.storage_key,
          ...(video.thumbnail_storage_key ? [video.thumbnail_storage_key] : []),
        ];
        let cleanupComplete = true;
        await markStorageObjectsPendingDelete(admin, video.storage_account_id, cleanupKeys);
        for (const key of cleanupKeys) {
          try {
            await deleteAllStorageObjectVersions(storage, key);
          } catch (cleanupError) {
            cleanupComplete = false;
            try {
              const orphan = await storage.client.send(
                new HeadObjectCommand({ Bucket: storage.bucket, Key: key }),
              );
              const orphanSize = Number(orphan.ContentLength);
              if (Number.isSafeInteger(orphanSize) && orphanSize > 0) {
                await recordStorageObject(admin, video.storage_account_id, {
                  object_key: key,
                  object_kind: key.endsWith("/custom-cover.jpg") ? "video_cover" : "video_source",
                  size_bytes: orphanSize,
                  content_type: orphan.ContentType ?? null,
                  video_id: videoId,
                });
                await admin.from("storage_objects")
                  .update({ status: "pending_delete" })
                  .eq("storage_account_id", video.storage_account_id)
                  .eq("object_key", key);
              }
            } catch (inventoryError) {
              console.error("orphan upload inventory failed", key, inventoryError);
            }
            console.error("invalid upload object cleanup failed", key, cleanupError);
          }
        }
        if (cleanupComplete) {
          await markStorageObjectsDeleted(admin, video.storage_account_id, cleanupKeys);
          await releaseStorageReservation(admin, video.storage_reservation_id);
        }
        await admin.from("videos")
          .update({
            status: cleanupComplete ? "failed" : "processing",
            processing_error: "Uploaded object did not match the declared size or MIME type.",
          })
          .eq("id", videoId);
        return json(400, { error: sourceSize !== Number(video.file_size_bytes) ? "file_size_mismatch" : "content_type_mismatch" });
      }

      let coverSize = 0;
      if (video.thumbnail_storage_key?.endsWith("/custom-cover.jpg")) {
        let cover: HeadObjectCommandOutput;
        try {
          cover = await storage.client.send(
            new HeadObjectCommand({ Bucket: storage.bucket, Key: video.thumbnail_storage_key }),
          );
        } catch {
          return json(400, {
            error: "custom_cover_missing",
            message: "The custom cover image was not uploaded. Please retry the upload.",
          });
        }
        coverSize = Number(cover.ContentLength);
        if (!Number.isSafeInteger(coverSize) || coverSize < 1 ||
            coverSize > 5 * 1024 * 1024 ||
            (cover.ContentType ?? "").toLowerCase() !== "image/jpeg") {
          try {
            await markStorageObjectsPendingDelete(admin, video.storage_account_id, [video.thumbnail_storage_key]);
            await deleteAllStorageObjectVersions(storage, video.thumbnail_storage_key);
            await markStorageObjectsDeleted(admin, video.storage_account_id, [video.thumbnail_storage_key]);
          } catch (cleanupError) {
            console.error("invalid cover cleanup failed", cleanupError);
          }
          return json(400, { error: "invalid_custom_cover" });
        }
      }

      // B2 keeps object versions by default. Retain only the verified current
      // upload version so a retried cover PUT cannot leave hidden billable copies.
      const oldSourceVersionBytes = await deleteSupersededStorageObjectVersions(
        storage,
        video.storage_key,
        sourceObject.VersionId,
      );
      if (oldSourceVersionBytes > 0) {
        await markStorageObjectsDeleted(
          admin,
          video.storage_account_id,
          [video.storage_key],
          oldSourceVersionBytes,
        );
      }
      if (coverSize > 0 && video.thumbnail_storage_key) {
        const cover = await storage.client.send(
          new HeadObjectCommand({ Bucket: storage.bucket, Key: video.thumbnail_storage_key }),
        );
        const oldCoverVersionBytes = await deleteSupersededStorageObjectVersions(
          storage,
          video.thumbnail_storage_key,
          cover.VersionId,
        );
        if (oldCoverVersionBytes > 0) {
          await markStorageObjectsDeleted(
            admin,
            video.storage_account_id,
            [video.thumbnail_storage_key],
            oldCoverVersionBytes,
          );
        }
      }

      await finalizeStorageReservation(
        admin,
        video.storage_reservation_id,
        sourceSize + coverSize,
        [
          {
            object_key: video.storage_key,
            object_kind: "video_source",
            size_bytes: sourceSize,
            content_type: sourceMime,
          },
          ...(coverSize > 0 && video.thumbnail_storage_key
            ? [{
                object_key: video.thumbnail_storage_key,
                object_kind: "video_cover",
                size_bytes: coverSize,
                content_type: "image/jpeg",
              }]
            : []),
        ],
      );

      const completedAt = new Date().toISOString();
      const { error: updateError } = await admin
        .from("videos")
        .update({ upload_completed_at: completedAt, status: "processing" })
        .eq("id", videoId)
        .eq("user_id", userData.user.id);
      if (updateError) {
        console.error("video completion update failed", updateError);
        return json(500, { error: "upload_completion_failed" });
      }
      return json(200, { video_id: videoId, status: "processing" });
    }

    if (action === "delete_video") {
      const videoId = String(body.video_id ?? "");
      if (!isUuid(videoId)) return json(400, { error: "invalid_video_id" });
      const { data: video, error: selectError } = await supabase
        .from("videos")
        .select("id,user_id,storage_key,storage_account_id,storage_reservation_id,playback_storage_key,thumbnail_storage_key")
        .eq("id", videoId)
        .eq("user_id", userData.user.id)
        .maybeSingle();
      if (selectError || !video) return json(404, { error: "video_not_found" });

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
      for (const sound of sounds ?? []) addObject(sound.storage_account_id, sound.audio_storage_key);

      try {
        for (const [accountId, keys] of objectsByAccount) {
          const storage = await getStorageConnection(admin, accountId);
          if (storage.account.reconciliation_in_progress) {
            throw new Error("Storage is being reconciled; retry deletion shortly.");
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
        return json(503, { error: "storage_delete_pending", message: "The video is still recorded. Storage cleanup will need to be retried." });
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
      return json(200, { video_id: videoId, deleted: true });
    }

    if (action === "download_url") {
      const videoId = String(body.video_id ?? "");
      if (!isUuid(videoId)) return json(400, { error: "invalid_video_id" });
      const { data: video, error: selectError } = await supabase
        .from("videos")
        .select("id,user_id,visibility,status,storage_account_id")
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
      if (video.status !== "published") return json(409, { error: "video_not_ready" });
      if (!video.storage_account_id) return json(503, { error: "storage_location_missing" });

      const { data: asset, error: assetError } = await admin
        .from("video_download_assets")
        .select("storage_account_id,object_key,status,size_bytes,creator_username,content_type")
        .eq("video_id", videoId)
        .maybeSingle();
      if (assetError) throw assetError;
      if (!asset || asset.status !== "ready") {
        return json(200, {
          video_id: videoId,
          ready: false,
          status: asset?.status ?? "pending",
          message: "Your watermarked video is being prepared.",
          retry_after_seconds: 3,
        });
      }

      const expectedKey = `videos/${video.user_id}/${video.id}/download-watermarked.mp4`;
      const username = String(asset.creator_username ?? "").replace(/^@/, "");
      if (asset.storage_account_id !== video.storage_account_id ||
          asset.object_key !== expectedKey ||
          asset.content_type !== "video/mp4" ||
          !Number.isSafeInteger(Number(asset.size_bytes)) ||
          Number(asset.size_bytes) <= 0 ||
          !/^[A-Za-z0-9._-]{1,30}$/.test(username)) {
        return json(503, { error: "download_asset_invalid" });
      }

      const storage = await getStorageConnection(admin, video.storage_account_id);
      let objectInfo: HeadObjectCommandOutput;
      try {
        objectInfo = await storage.client.send(
          new HeadObjectCommand({ Bucket: storage.bucket, Key: asset.object_key }),
        );
      } catch {
        return json(409, { error: "download_asset_missing" });
      }
      if (Number(objectInfo.ContentLength) !== Number(asset.size_bytes) ||
          (objectInfo.ContentType ?? "").toLowerCase() !== "video/mp4") {
        return json(409, { error: "download_asset_unverified" });
      }

      const downloadUrl = await getSignedUrl(
        storage.client,
        new GetObjectCommand({
          Bucket: storage.bucket,
          Key: asset.object_key,
          ResponseContentType: "video/mp4",
          ResponseContentDisposition: `attachment; filename="SephLoop-${username}.mp4"`,
        }),
        { expiresIn: 300 },
      );
      return json(200, {
        video_id: videoId,
        ready: true,
        status: "ready",
        download_url: downloadUrl,
        file_name: `SephLoop-${username}.mp4`,
        expires_in: 300,
      });
    }

    if (action === "playback_url") {
      const videoId = String(body.video_id ?? "");
      if (!isUuid(videoId)) return json(400, { error: "invalid_video_id" });
      const { data: video, error: selectError } = await supabase
        .from("videos")
        .select("id,user_id,visibility,status,storage_account_id,playback_storage_key,thumbnail_storage_key")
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
      if (video.status !== "published" || !video.playback_storage_key) {
        return json(409, { error: "video_not_ready" });
      }
      if (!video.storage_account_id) return json(503, { error: "storage_location_missing" });

      const storage = await getStorageConnection(admin, video.storage_account_id);
      const playbackUrl = await getSignedUrl(
        storage.client,
        new GetObjectCommand({ Bucket: storage.bucket, Key: video.playback_storage_key }),
        { expiresIn: 900 },
      );
      const thumbnailUrl = video.thumbnail_storage_key
        ? await getSignedUrl(
            storage.client,
            new GetObjectCommand({ Bucket: storage.bucket, Key: video.thumbnail_storage_key }),
            { expiresIn: 900 },
          )
        : null;
      return json(200, {
        video_id: videoId,
        playback_url: playbackUrl,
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
