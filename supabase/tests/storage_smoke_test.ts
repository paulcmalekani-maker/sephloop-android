const required = (name: string): string => {
  const value = Deno.env.get(name);
  if (!value) throw new Error(`Missing environment variable: ${name}`);
  return value;
};

const baseUrl = required("SUPABASE_URL").replace(/\/$/, "");
const anonKey = required("SUPABASE_ANON_KEY");
const email = required("SUPABASE_TEST_EMAIL");
const password = required("SUPABASE_TEST_PASSWORD");
const filePath = Deno.env.get("MEDIA_FILE") ?? Deno.env.get("VIDEO_FILE");
if (!filePath) throw new Error("Set MEDIA_FILE (or VIDEO_FILE for a video test).");

const mediaType = Deno.env.get("MEDIA_TYPE") ?? "video";
const mimeType = Deno.env.get("MEDIA_MIME_TYPE") ?? Deno.env.get("VIDEO_MIME_TYPE") ?? "video/mp4";
const durationSeconds = mediaType === "video"
  ? Number(Deno.env.get("MEDIA_DURATION_SECONDS") ?? Deno.env.get("VIDEO_DURATION_SECONDS") ?? "0")
  : 0;

const allowedMimes = mediaType === "image"
  ? ["image/jpeg", "image/png", "image/webp"]
  : ["video/mp4", "video/quicktime", "video/webm"];
if (!["video", "image"].includes(mediaType) || !allowedMimes.includes(mimeType)) {
  throw new Error("Set MEDIA_TYPE and MEDIA_MIME_TYPE to a supported original media type.");
}
if (mediaType === "video" && (!Number.isFinite(durationSeconds) || durationSeconds <= 0 || durationSeconds > 600)) {
  throw new Error("Video duration must be between 1 and 600 seconds.");
}

const mediaBytes = await Deno.readFile(filePath);
const maxBytes = mediaType === "image" ? 50 * 1024 * 1024 : 500 * 1024 * 1024;
if (mediaBytes.length < 1 || mediaBytes.length > maxBytes) {
  throw new Error(`Test ${mediaType} is outside its permitted size limit.`);
}

async function api(path: string, token: string, body: unknown): Promise<Response> {
  return await fetch(`${baseUrl}/functions/v1/${path}`, {
    method: "POST",
    headers: {
      apikey: anonKey,
      Authorization: `Bearer ${token}`,
      "Content-Type": "application/json",
    },
    body: JSON.stringify(body),
  });
}

const authResponse = await fetch(`${baseUrl}/auth/v1/token?grant_type=password`, {
  method: "POST",
  headers: { apikey: anonKey, "Content-Type": "application/json" },
  body: JSON.stringify({ email, password }),
});
if (!authResponse.ok) {
  throw new Error(`Test account sign-in failed (${authResponse.status}): ${await authResponse.text()}`);
}
const session = await authResponse.json();
const accessToken = String(session.access_token ?? "");
if (!accessToken) throw new Error("Authentication did not return an access token.");

let postId: string | null = null;
let cleanedUp = false;
let resultData: Record<string, unknown> | null = null;

try {
  const createResponse = await api("video-upload-v2", accessToken, {
    action: "create_upload",
    media_type: mediaType,
    file_size_bytes: mediaBytes.length,
    mime_type: mimeType,
    duration_seconds: durationSeconds,
    visibility: "public",
    caption: `SephLoop original ${mediaType} storage smoke test #SephLoop`,
  });
  if (!createResponse.ok) {
    throw new Error(`Upload signing failed (${createResponse.status}): ${await createResponse.text()}`);
  }
  const ticket = await createResponse.json();
  postId = String(ticket.video_id ?? "");
  const uploadUrl = String(ticket.upload_url ?? "");
  if (!postId || !uploadUrl.startsWith("https://")) {
    throw new Error("Upload signing response is incomplete or not secure.");
  }

  const putResponse = await fetch(uploadUrl, {
    method: "PUT",
    headers: { "Content-Type": mimeType },
    body: mediaBytes,
  });
  if (!putResponse.ok) {
    throw new Error(`B2 direct upload failed (${putResponse.status}): ${await putResponse.text()}`);
  }

  const completeResponse = await api("video-upload-v2", accessToken, {
    action: "complete_upload",
    video_id: postId,
  });
  if (!completeResponse.ok) {
    throw new Error(`Upload completion failed (${completeResponse.status}): ${await completeResponse.text()}`);
  }
  const completion = await completeResponse.json();
  if (completion.status !== "published" || completion.upload_complete !== true) {
    throw new Error("The original media was uploaded but the post was not immediately published.");
  }

  const feedResponse = await api("video-feed", accessToken, {
    mode: "profile",
    profile_id: session.user.id,
    limit: 20,
  });
  if (!feedResponse.ok) {
    throw new Error(`Feed request failed (${feedResponse.status}): ${await feedResponse.text()}`);
  }
  const feed = await feedResponse.json();
  const post = (feed.videos ?? []).find((item: { id: string }) => item.id === postId);
  if (!post || post.status !== "published" || post.media_type !== mediaType) {
    throw new Error("The published post did not appear in the creator profile feed.");
  }

  const playbackResponse = await api("video-upload-v2", accessToken, {
    action: "playback_url",
    video_id: postId,
  });
  if (!playbackResponse.ok) {
    throw new Error(`Original media URL signing failed (${playbackResponse.status}): ${await playbackResponse.text()}`);
  }
  const playback = await playbackResponse.json();
  const mediaUrl = mediaType === "image" ? playback.thumbnail_url : playback.playback_url;
  if (!String(mediaUrl ?? "").startsWith("https://")) {
    throw new Error("The post is missing its secure original-media URL.");
  }

  const mediaResponse = await fetch(String(mediaUrl), { headers: { Range: "bytes=0-1023" } });
  if (!(mediaResponse.status === 206 || mediaResponse.status === 200)) {
    throw new Error(`B2 original-media fetch failed (${mediaResponse.status}).`);
  }
  await mediaResponse.body?.cancel();

  const downloadResponse = await api("video-upload-v2", accessToken, {
    action: "download_url",
    video_id: postId,
  });
  if (!downloadResponse.ok) {
    throw new Error(`Original download URL failed (${downloadResponse.status}): ${await downloadResponse.text()}`);
  }
  const download = await downloadResponse.json();
  if (download.ready !== true || !String(download.download_url ?? "").startsWith("https://")) {
    throw new Error("The original download URL was not immediately available.");
  }

  const downloaded = await fetch(String(download.download_url), { headers: { Range: "bytes=0-1023" } });
  if (!(downloaded.status === 206 || downloaded.status === 200)) {
    throw new Error(`B2 original download failed (${downloaded.status}).`);
  }
  await downloaded.body?.cancel();

  resultData = {
    result: "PASS",
    post_id: postId,
    media_type: mediaType,
    source_bytes: mediaBytes.length,
    publication_status: completion.status,
    feed_status: post.status,
    original_media_status: mediaResponse.status,
    original_download_status: downloaded.status,
  };
} finally {
  if (postId) {
    try {
      const deleteResponse = await api("video-upload-v2", accessToken, {
        action: "delete_video",
        video_id: postId,
      });
      cleanedUp = deleteResponse.ok;
      if (!cleanedUp) {
        console.error(`Test post cleanup failed (${deleteResponse.status}): ${await deleteResponse.text()}`);
      }
    } catch (error) {
      console.error("Test post cleanup failed:", error);
    }
  }
}

if (resultData) {
  console.log(JSON.stringify({ ...resultData, cleaned_up: cleanedUp }, null, 2));
}
