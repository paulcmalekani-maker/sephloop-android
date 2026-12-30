import { createClient } from "npm:@supabase/supabase-js@2.121.0";
import { S3Client, PutObjectCommand, HeadObjectCommand, GetObjectCommand, DeleteObjectCommand } from "npm:@aws-sdk/client-s3@3.850.0";
import { getSignedUrl } from "npm:@aws-sdk/s3-request-presigner@3.850.0";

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

function storageClient() {
  const endpoint = Deno.env.get("B2_ENDPOINT");
  const region = Deno.env.get("B2_REGION");
  const accessKeyId = Deno.env.get("B2_KEY_ID");
  const secretAccessKey = Deno.env.get("B2_APPLICATION_KEY");
  if (!endpoint || !region || !accessKeyId || !secretAccessKey || !Deno.env.get("B2_BUCKET")) {
    throw new Error("Video storage is not configured on the server.");
  }
  return new S3Client({
    region,
    endpoint,
    forcePathStyle: true,
    credentials: { accessKeyId, secretAccessKey },
  });
}

function extensionFor(mime: string) {
  return mime === "video/quicktime" ? "mov" : mime === "video/webm" ? "webm" : "mp4";
}

Deno.serve(async (request) => {
  if (request.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (request.method !== "POST") return json(405, { error: "method_not_allowed" });

  try {
    const url = Deno.env.get("SUPABASE_URL");
    const anonKey = Deno.env.get("SUPABASE_ANON_KEY");
    const authorization = request.headers.get("Authorization");
    if (!url || !anonKey || !authorization) return json(401, { error: "unauthorized" });

    const supabase = createClient(url, anonKey, {
      global: { headers: { Authorization: authorization } },
      auth: { persistSession: false, autoRefreshToken: false },
    });
    const { data: userData, error: userError } = await supabase.auth.getUser();
    if (userError || !userData.user) return json(401, { error: "unauthorized" });

    const serviceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
    if (!serviceRoleKey) return json(503, { error: "server_not_configured" });
    const admin = createClient(url, serviceRoleKey, {
      auth: { persistSession: false, autoRefreshToken: false },
    });

    const body = await request.json();
    const action = body?.action;
    const bucket = Deno.env.get("B2_BUCKET");
    if (!bucket) return json(503, { error: "storage_not_configured" });
    const s3 = storageClient();

    if (action === "create_upload") {
      const fileSize = Number(body.file_size_bytes);
      const duration = Number(body.duration_seconds);
      const mime = String(body.mime_type ?? "").toLowerCase();
      const visibility = String(body.visibility ?? "public");
      const caption = typeof body.caption === "string" ? body.caption.trim() : null;
      const soundId = body.sound_id == null || body.sound_id === "" ? null : String(body.sound_id);
      if (soundId && !/^[0-9a-f-]{36}$/i.test(soundId)) return json(400, { error: "invalid_sound_id" });
      if (soundId) {
        const { data: sound, error: soundError } = await admin.from("sounds").select("id,source_video_id,creator_id").eq("id", soundId).maybeSingle();
        if (soundError || !sound) return json(404, { error: "sound_not_found" });
        const { data: source, error: sourceError } = await admin.from("videos").select("id,status,visibility").eq("id", sound.source_video_id).maybeSingle();
        if (sourceError || !source || source.status !== "published" || (source.visibility !== "public" && sound.creator_id !== userData.user.id)) return json(403, { error: "sound_not_available" });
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
      const command = new PutObjectCommand({
        Bucket: bucket,
        Key: storageKey,
        ContentType: mime,
      });
      const uploadUrl = await getSignedUrl(s3, command, { expiresIn: 600 });
      let coverStorageKey: string | null = null;
      let coverUploadUrl: string | null = null;
      if (body.has_custom_cover === true) {
        coverStorageKey = `videos/${userData.user.id}/${videoId}/custom-cover.jpg`;
        coverUploadUrl = await getSignedUrl(
          s3,
          new PutObjectCommand({ Bucket: bucket, Key: coverStorageKey, ContentType: "image/jpeg" }),
          { expiresIn: 600 },
        );
      }

      const { error: insertError } = await admin.from("videos").insert({
        id: videoId,
        user_id: userData.user.id,
        caption,
        storage_key: storageKey,
        duration_seconds: duration,
        visibility,
        status: "processing",
        file_size_bytes: fileSize,
        mime_type: mime,
        upload_expires_at: expiresAt,
        sound_id: soundId,
        thumbnail_storage_key: coverStorageKey,
      });
      if (insertError) {
        console.error("video row insert failed", insertError);
        return json(500, { error: "video_create_failed" });
      }

      return json(200, {
        video_id: videoId,
        storage_key: storageKey,
        upload_url: uploadUrl,
        cover_upload_url: coverUploadUrl,
        required_headers: { "Content-Type": mime },
        expires_in: 600,
        upload_expires_at: expiresAt,
      });
    }

    if (action === "complete_upload") {
      const videoId = String(body.video_id ?? "");
      if (!/^[0-9a-f-]{36}$/i.test(videoId)) return json(400, { error: "invalid_video_id" });

      const { data: video, error: selectError } = await supabase
        .from("videos")
        .select("id,user_id,storage_key,thumbnail_storage_key,file_size_bytes,mime_type,upload_expires_at,upload_completed_at,status")
        .eq("id", videoId)
        .eq("user_id", userData.user.id)
        .maybeSingle();
      if (selectError || !video) return json(404, { error: "video_not_found" });
      if (video.upload_completed_at) return json(200, { video_id: videoId, status: "processing", already_completed: true });
      if (!video.upload_expires_at || new Date(video.upload_expires_at).getTime() < Date.now()) {
        return json(410, { error: "upload_url_expired" });
      }

      const object = await s3.send(new HeadObjectCommand({ Bucket: bucket, Key: video.storage_key }));
      if (Number(object.ContentLength) !== Number(video.file_size_bytes)) {
        const { error: rejectError } = await supabase.from("videos")
          .update({ status: "failed", processing_error: "Uploaded object size did not match the declared size." })
          .eq("id", videoId)
          .eq("user_id", userData.user.id);
        if (rejectError) throw rejectError;
        await s3.send(new DeleteObjectCommand({ Bucket: bucket, Key: video.storage_key }));
        return json(400, { error: "file_size_mismatch" });
      }
      if ((object.ContentType ?? "").toLowerCase() !== String(video.mime_type).toLowerCase()) {
        const { error: rejectError } = await supabase.from("videos")
          .update({ status: "failed", processing_error: "Uploaded object MIME type did not match the declared type." })
          .eq("id", videoId)
          .eq("user_id", userData.user.id);
        if (rejectError) throw rejectError;
        await s3.send(new DeleteObjectCommand({ Bucket: bucket, Key: video.storage_key }));
        return json(400, { error: "content_type_mismatch" });
      }

      if (video.thumbnail_storage_key?.endsWith("/custom-cover.jpg")) {
        let cover: Awaited<ReturnType<typeof s3.send>>;
        try {
          cover = await s3.send(new HeadObjectCommand({ Bucket: bucket, Key: video.thumbnail_storage_key }));
        } catch {
          return json(400, { error: "custom_cover_missing", message: "The custom cover image was not uploaded. Please retry the upload." });
        }
        if (!Number.isSafeInteger(Number(cover.ContentLength)) || Number(cover.ContentLength) < 1 ||
            Number(cover.ContentLength) > 5 * 1024 * 1024 ||
            (cover.ContentType ?? "").toLowerCase() !== "image/jpeg") {
          await s3.send(new DeleteObjectCommand({ Bucket: bucket, Key: video.thumbnail_storage_key }));
          return json(400, { error: "invalid_custom_cover" });
        }
      }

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
      if (!/^[0-9a-f-]{36}$/i.test(videoId)) return json(400, { error: "invalid_video_id" });
      const { data: video, error: selectError } = await supabase
        .from("videos")
        .select("id,user_id,storage_key,playback_storage_key,thumbnail_storage_key")
        .eq("id", videoId)
        .eq("user_id", userData.user.id)
        .maybeSingle();
      if (selectError || !video) return json(404, { error: "video_not_found" });

      const keys = [...new Set([
        video.storage_key,
        video.playback_storage_key,
        video.thumbnail_storage_key,
      ].filter((key): key is string => typeof key === "string" && key.length > 0))];
      await Promise.all(keys.map((key) =>
        s3.send(new DeleteObjectCommand({ Bucket: bucket, Key: key }))
      ));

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

    if (action === "playback_url") {
      const videoId = String(body.video_id ?? "");
      if (!/^[0-9a-f-]{36}$/i.test(videoId)) return json(400, { error: "invalid_video_id" });
      const { data: video, error: selectError } = await supabase
        .from("videos")
        .select("id,user_id,visibility,status,playback_storage_key,thumbnail_storage_key")
        .eq("id", videoId)
        .maybeSingle();
      if (selectError || !video) return json(404, { error: "video_not_found" });
      if (video.user_id !== userData.user.id && video.visibility !== "public") {
        if (video.visibility !== "followers") {
          return json(403, { error: "video_access_denied" });
        }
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

      const playbackUrl = await getSignedUrl(
        s3,
        new GetObjectCommand({ Bucket: bucket, Key: video.playback_storage_key }),
        { expiresIn: 900 },
      );
      const thumbnailUrl = video.thumbnail_storage_key
        ? await getSignedUrl(
            s3,
            new GetObjectCommand({ Bucket: bucket, Key: video.thumbnail_storage_key }),
            { expiresIn: 900 },
          )
        : null;
      return json(200, { video_id: videoId, playback_url: playbackUrl, thumbnail_url: thumbnailUrl, expires_in: 900 });
    }

    return json(400, { error: "unsupported_action" });
  } catch (error) {
    console.error("video-upload error", error);
    return json(500, { error: error instanceof Error && error.message.includes("not configured") ? "storage_not_configured" : "internal_error" });
  }
});
