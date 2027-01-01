const required = (name: string): string => {
  const value = Deno.env.get(name);
  if (!value) throw new Error(`Missing environment variable: ${name}`);
  return value;
};

const baseUrl = required("SUPABASE_URL").replace(/\/$/, "");
const anonKey = required("SUPABASE_ANON_KEY");
const email = required("SUPABASE_TEST_EMAIL");
const password = required("SUPABASE_TEST_PASSWORD");
const filePath = required("VIDEO_FILE");
const durationSeconds = Number(required("VIDEO_DURATION_SECONDS"));
const mimeType = Deno.env.get("VIDEO_MIME_TYPE") ?? "video/mp4";

if (!Number.isFinite(durationSeconds) || durationSeconds <= 0 || durationSeconds > 600) {
  throw new Error("VIDEO_DURATION_SECONDS must be between 0 and 600.");
}
if (!["video/mp4", "video/quicktime", "video/webm"].includes(mimeType)) {
  throw new Error("Unsupported VIDEO_MIME_TYPE.");
}

const videoBytes = await Deno.readFile(filePath);
if (videoBytes.length < 1 || videoBytes.length > 500 * 1024 * 1024) {
  throw new Error("Test video must be between 1 byte and 500 MB.");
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

let videoId: string | null = null;
let cleanedUp = false;
let resultData: Record<string, unknown> | null = null;

try {
  const createResponse = await api("video-upload-v2", accessToken, {
    action: "create_upload",
    file_size_bytes: videoBytes.length,
    mime_type: mimeType,
    duration_seconds: durationSeconds,
    visibility: "public",
    caption: "SephLoop end-to-end storage smoke test #SephLoop",
  });
  if (!createResponse.ok) {
    throw new Error(`Upload signing failed (${createResponse.status}): ${await createResponse.text()}`);
  }
  const ticket = await createResponse.json();
  videoId = String(ticket.video_id ?? "");
  const uploadUrl = String(ticket.upload_url ?? "");
  if (!videoId || !uploadUrl.startsWith("https://")) {
    throw new Error("Upload signing response is incomplete or not secure.");
  }

  const putResponse = await fetch(uploadUrl, {
    method: "PUT",
    headers: { "Content-Type": mimeType },
    body: videoBytes,
  });
  if (!putResponse.ok) {
    throw new Error(`B2 direct upload failed (${putResponse.status}): ${await putResponse.text()}`);
  }

  const completeResponse = await api("video-upload-v2", accessToken, {
    action: "complete_upload",
    video_id: videoId,
  });
  if (!completeResponse.ok) {
    throw new Error(`Upload completion failed (${completeResponse.status}): ${await completeResponse.text()}`);
  }
  const completion = await completeResponse.json();
  if (completion.upload_complete !== true) {
    throw new Error("The server did not confirm that the source file was uploaded.");
  }

  let published = false;
  let lastStatus = "processing";
  for (let attempt = 0; attempt < 120; attempt++) {
    await new Promise(resolve => setTimeout(resolve, 3000));
    const feedResponse = await api("video-feed", accessToken, {
      mode: "profile",
      profile_id: session.user.id,
      limit: 20,
    });
    if (!feedResponse.ok) {
      throw new Error(`Feed polling failed (${feedResponse.status}): ${await feedResponse.text()}`);
    }
    const feed = await feedResponse.json();
    const video = (feed.videos ?? []).find((item: { id: string }) => item.id === videoId);
    lastStatus = String(video?.status ?? "not_visible");
    if (lastStatus === "published" && video?.playback_url) {
      published = true;
      break;
    }
    if (lastStatus === "failed") {
      throw new Error(`The worker failed to prepare the video: ${video?.processing_error ?? "No error was returned."}`);
    }
  }
  if (!published) {
    throw new Error(`The worker did not publish the video within six minutes (last status: ${lastStatus}).`);
  }

  const playbackResponse = await api("video-upload-v2", accessToken, {
    action: "playback_url",
    video_id: videoId,
  });
  if (!playbackResponse.ok) {
    throw new Error(`Playback URL signing failed (${playbackResponse.status}): ${await playbackResponse.text()}`);
  }
  const playback = await playbackResponse.json();
  if (!String(playback.playback_url ?? "").startsWith("https://") ||
      !String(playback.thumbnail_url ?? "").startsWith("https://")) {
    throw new Error("Published video is missing its secure playback or thumbnail URL.");
  }

  const mediaResponse = await fetch(playback.playback_url, { headers: { Range: "bytes=0-1023" } });
  if (!(mediaResponse.status === 206 || mediaResponse.status === 200)) {
    throw new Error(`B2 playback fetch failed (${mediaResponse.status}).`);
  }
  await mediaResponse.body?.cancel();

  const thumbnailResponse = await fetch(playback.thumbnail_url, { headers: { Range: "bytes=0-1023" } });
  if (!(thumbnailResponse.status === 206 || thumbnailResponse.status === 200)) {
    throw new Error(`B2 thumbnail fetch failed (${thumbnailResponse.status}).`);
  }
  await thumbnailResponse.body?.cancel();

  let download: Record<string, unknown> | null = null;
  let downloadResponseStatus = 0;
  let downloadReady = false;
  for (let attempt = 0; attempt < 120; attempt++) {
    const downloadResponse = await api("video-upload-v2", accessToken, {
      action: "download_url",
      video_id: videoId,
    });
    downloadResponseStatus = downloadResponse.status;
    if (!downloadResponse.ok) {
      throw new Error(`Watermarked download link failed (${downloadResponse.status}): ${await downloadResponse.text()}`);
    }
    download = await downloadResponse.json();
    if (download.ready === true && String(download.download_url ?? "").startsWith("https://")) {
      downloadReady = true;
      break;
    }
    if (download.status === "failed" && download.retryable === false) {
      throw new Error(String(download.message ?? "The watermarked download failed permanently."));
    }
    await new Promise(resolve => setTimeout(resolve, 3000));
  }
  if (!downloadReady || !download) {
    throw new Error("The watermarked download was not ready within six minutes.");
  }

  const downloadFileResponse = await fetch(String(download.download_url), {
    headers: { Range: "bytes=0-1023" },
  });
  if (!(downloadFileResponse.status === 206 || downloadFileResponse.status === 200)) {
    throw new Error(`B2 watermarked download failed (${downloadFileResponse.status}).`);
  }
  await downloadFileResponse.body?.cancel();

  resultData = {
    result: "PASS",
    video_id: videoId,
    source_bytes: videoBytes.length,
    playback_status: mediaResponse.status,
    thumbnail_status: thumbnailResponse.status,
    watermarked_download_status: downloadFileResponse.status,
  };
} finally {
  if (videoId) {
    try {
      const deleteResponse = await api("video-upload-v2", accessToken, {
        action: "delete_video",
        video_id: videoId,
      });
      cleanedUp = deleteResponse.ok;
      if (!cleanedUp) {
        console.error(`Test video cleanup failed (${deleteResponse.status}): ${await deleteResponse.text()}`);
      }
    } catch (error) {
      console.error("Test video cleanup failed:", error);
    }
  }
}

if (resultData) {
  console.log(JSON.stringify({ ...resultData, cleaned_up: cleanedUp }, null, 2));
}
