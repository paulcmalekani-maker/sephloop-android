import { spawn } from "node:child_process";
import { createWriteStream, createReadStream, existsSync } from "node:fs";
import { mkdtemp, rm, stat } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { pipeline } from "node:stream/promises";
import {
  DeleteObjectCommand,
  GetObjectCommand,
  HeadObjectCommand,
  ListObjectVersionsCommand,
  PutObjectCommand,
  S3Client,
} from "@aws-sdk/client-s3";

type Job = {
  video_id: string;
  attempts: number;
  status: string;
};

type Video = {
  id: string;
  user_id: string;
  storage_key: string;
  mime_type: string;
  file_size_bytes: number;
  duration_seconds: number;
  sound_id: string | null;
  thumbnail_storage_key: string | null;
  storage_account_id: string;
  storage_reservation_id: string | null;
  playback_storage_key?: string | null;
};

type StorageAccount = {
  id: string;
  account_code: string;
  endpoint: string | null;
  region: string | null;
  bucket: string | null;
  credential_prefix: string;
  enabled: boolean;
  usage_reconciled_at?: string | null;
  reconciliation_in_progress?: boolean;
};

type StorageConnection = { client: S3Client; bucket: string; reconciliationInProgress: boolean };

const required = (name: string): string => {
  const value = process.env[name];
  if (!value) throw new Error(`Missing required environment variable: ${name}`);
  return value;
};

const supabaseUrl = required("SUPABASE_URL").replace(/\/$/, "");
const serviceKey = required("SUPABASE_SERVICE_ROLE_KEY");
const configuredPollMs = Number(process.env.POLL_INTERVAL_MS ?? 5000);
const pollMs = Number.isFinite(configuredPollMs)
  ? Math.max(1000, Math.min(60000, configuredPollMs))
  : 5000;
const maxInputBytes = 500 * 1024 * 1024;
const maxProcessedVideoBytes = 750 * 1024 * 1024;
const maxWatermarkedDownloadBytes = 750 * 1024 * 1024;
const watermarkAssetPath = join(process.cwd(), "assets", "sephloop-mark.png");
const watermarkFontCandidates = [
  process.env.WATERMARK_FONT_PATH,
  process.platform === "win32"
    ? join(process.env.WINDIR ?? "C:\\Windows", "Fonts", "arialbd.ttf")
    : undefined,
  "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
];
const watermarkFontPath = watermarkFontCandidates.find(
  (candidate): candidate is string => candidate !== undefined && existsSync(candidate),
);
if (!watermarkFontPath) {
  throw new Error(
    "Watermark font not found. Install DejaVu Sans Bold or set WATERMARK_FONT_PATH.",
  );
}

const storageClients = new Map<string, StorageConnection>();
const primaryStorageAccountId = "00000000-0000-0000-0000-000000000001";

async function supabase<T>(path: string, init: RequestInit = {}): Promise<T> {
  const response = await fetch(`${supabaseUrl}/rest/v1/${path}`, {
    ...init,
    headers: {
      apikey: serviceKey,
      Authorization: `Bearer ${serviceKey}`,
      "Content-Type": "application/json",
      ...init.headers,
    },
  });
  const body = await response.text();
  if (!response.ok) throw new Error(`Supabase ${response.status}: ${body}`);
  return (body ? JSON.parse(body) : undefined) as T;
}
async function getStorageConnection(storageAccountId: string): Promise<StorageConnection> {
  const cached = storageClients.get(storageAccountId);
  const rows = await supabase<StorageAccount[]>(
    `storage_accounts?id=eq.${encodeURIComponent(storageAccountId)}&select=id,account_code,endpoint,region,bucket,credential_prefix,enabled,reconciliation_in_progress`,
  );
  const account = rows[0];
  if (!account || !account.enabled) {
    throw new Error("The video's storage account is missing or disabled.");
  }

  const prefix = account.credential_prefix;
  if (!/^[A-Z][A-Z0-9_]{1,50}$/.test(prefix)) {
    throw new Error("The storage account credential reference is invalid.");
  }
  const primary = account.id === primaryStorageAccountId || account.account_code === "b2_primary";
  const endpoint = account.endpoint ?? process.env[primary ? "B2_ENDPOINT" : `${prefix}_ENDPOINT`];
  const region = account.region ?? process.env[primary ? "B2_REGION" : `${prefix}_REGION`];
  const bucket = account.bucket ?? process.env[primary ? "B2_BUCKET" : `${prefix}_BUCKET`];
  const accessKeyId = process.env[primary ? "B2_KEY_ID" : `${prefix}_KEY_ID`];
  const secretAccessKey = process.env[primary ? "B2_APPLICATION_KEY" : `${prefix}_APPLICATION_KEY`];

  if (!endpoint?.startsWith("https://") || !region || !bucket || !accessKeyId || !secretAccessKey) {
    throw new Error("Storage credentials or endpoint configuration are missing for " + account.account_code + ".");
  }

  const connection = {
    bucket,
    reconciliationInProgress: account.reconciliation_in_progress === true,
    client: cached?.client ?? new S3Client({
      region,
      endpoint,
      forcePathStyle: true,
      credentials: { accessKeyId, secretAccessKey },
    }),
  };
  storageClients.set(storageAccountId, connection);
  return connection;
}

async function reconcileStorageAccountUsage(account: StorageAccount): Promise<void> {
  const storage = await getStorageConnection(account.id);
  let began = false;

  try {
    await supabase<void>("rpc/begin_b2_storage_reconciliation", {
      method: "POST",
      body: JSON.stringify({ p_storage_account_id: account.id }),
    });
    began = true;

    const sizesByKey = new Map<string, number>();
    let keyMarker: string | undefined;
    let versionIdMarker: string | undefined;
    let totalBytes = 0;

    do {
      const page = await storage.client.send(new ListObjectVersionsCommand({
        Bucket: storage.bucket,
        KeyMarker: keyMarker,
        VersionIdMarker: versionIdMarker,
        MaxKeys: 1000,
      }));

      for (const version of page.Versions ?? []) {
        if (!version.Key) continue;
        const size = Number(version.Size ?? 0);
        if (!Number.isSafeInteger(size) || size < 0) {
          throw new Error("B2 returned an invalid object version size.");
        }
        sizesByKey.set(version.Key, (sizesByKey.get(version.Key) ?? 0) + size);
        totalBytes += size;
        if (!Number.isSafeInteger(totalBytes)) {
          throw new Error("The B2 account usage exceeds the safe accounting range.");
        }
      }

      // Keep the reconciliation lease alive while a large bucket is paginated.
      await supabase<void>(
        `storage_accounts?id=eq.${encodeURIComponent(account.id)}&reconciliation_in_progress=eq.true`,
        {
          method: "PATCH",
          headers: { Prefer: "return=minimal" },
          body: JSON.stringify({ reconciliation_started_at: new Date().toISOString() }),
        },
      );

      if (!page.IsTruncated) break;
      keyMarker = page.NextKeyMarker ?? undefined;
      versionIdMarker = page.NextVersionIdMarker ?? undefined;
      if (!keyMarker && !versionIdMarker) {
        throw new Error("B2 returned an incomplete inventory pagination cursor.");
      }
    } while (true);

    const objects = [...sizesByKey.entries()].map(([object_key, size_bytes]) => ({
      object_key,
      size_bytes,
    }));
    const batchSize = 250;
    for (let offset = 0; offset < objects.length; offset += batchSize) {
      await supabase<void>("rpc/record_b2_storage_objects_batch", {
        method: "POST",
        body: JSON.stringify({
          p_storage_account_id: account.id,
          p_objects: objects.slice(offset, offset + batchSize),
        }),
      });
    }

    await supabase<void>("rpc/finish_b2_storage_reconciliation", {
      method: "POST",
      body: JSON.stringify({
        p_storage_account_id: account.id,
        p_actual_bytes: totalBytes,
      }),
    });
    process.stdout.write(
      `Reconciled B2 account ${account.account_code}: ${objects.length} keys, ${totalBytes} bytes.\n`,
    );
  } catch (error) {
    if (began) {
      await supabase<void>("rpc/abort_b2_storage_reconciliation", {
        method: "POST",
        body: JSON.stringify({ p_storage_account_id: account.id }),
      }).catch(abortError => {
        process.stderr.write(`Unable to abort storage reconciliation: ${String(abortError)}\n`);
      });
    }
    throw error;
  }
}

async function refreshStorageAccountHealth(): Promise<void> {
  await supabase<void>("rpc/abort_stale_b2_storage_reconciliations", {
    method: "POST",
    body: "{}",
  });

  const accounts = await supabase<StorageAccount[]>(
    "storage_accounts?enabled=eq.true&provider_authorized=eq.true&select=id,account_code,endpoint,region,bucket,credential_prefix,enabled,usage_reconciled_at,reconciliation_in_progress",
  );

  for (const account of accounts) {
    const checkedAt = new Date().toISOString();
    try {
      const storage = await getStorageConnection(account.id);
      await storage.client.send(new ListObjectVersionsCommand({
        Bucket: storage.bucket,
        MaxKeys: 1,
      }));
      await supabase<void>(
        `storage_accounts?id=eq.${encodeURIComponent(account.id)}`,
        {
          method: "PATCH",
          headers: { Prefer: "return=minimal" },
          body: JSON.stringify({
            health_status: "healthy",
            last_health_check_at: checkedAt,
            last_health_error: null,
          }),
        },
      );

      if (process.env.STORAGE_RECONCILE_ON_START === "true" &&
          !account.usage_reconciled_at &&
          !account.reconciliation_in_progress) {
        try {
          await reconcileStorageAccountUsage(account);
        } catch (reconcileError) {
          process.stderr.write(
            `B2 usage reconciliation for ${account.account_code} is pending: ${String(reconcileError)}\n`,
          );
        }
      }
    } catch (error) {
      const detail = (error instanceof Error ? error.message : String(error)).slice(0, 1000);
      await supabase<void>(
        `storage_accounts?id=eq.${encodeURIComponent(account.id)}`,
        {
          method: "PATCH",
          headers: { Prefer: "return=minimal" },
          body: JSON.stringify({
            health_status: "unavailable",
            last_health_check_at: checkedAt,
            last_health_error: detail,
          }),
        },
      );
      process.stderr.write(`B2 account ${account.account_code} is unavailable: ${detail}\n`);
    }
  }
}

let lastStorageHealthCheckAt = 0;
async function refreshStorageHealthIfDue(): Promise<void> {
  if (Date.now() - lastStorageHealthCheckAt < 5 * 60 * 1000) return;
  lastStorageHealthCheckAt = Date.now();
  await refreshStorageAccountHealth();
}

async function recordStorageObject(
  storageAccountId: string,
  objectKey: string,
  objectKind: string,
  sizeBytes: number,
  contentType: string,
  videoId: string,
): Promise<void> {
  await supabase<void>("rpc/record_b2_storage_object", {
    method: "POST",
    body: JSON.stringify({
      p_storage_account_id: storageAccountId,
      p_object_key: objectKey,
      p_object_kind: objectKind,
      p_size_bytes: sizeBytes,
      p_content_type: contentType,
      p_video_id: videoId,
    }),
  });
}

async function markStorageObjectsPendingDelete(
  storageAccountId: string,
  objectKeys: string[],
): Promise<void> {
  if (!objectKeys.length) return;
  await supabase<void>("rpc/mark_b2_storage_objects_pending_delete", {
    method: "POST",
    body: JSON.stringify({
      p_storage_account_id: storageAccountId,
      p_object_keys: objectKeys,
    }),
  });
}

async function markStorageObjectsDeleted(
  storageAccountId: string,
  objectKeys: string[],
  removedBytes?: number,
): Promise<void> {
  if (!objectKeys.length) return;
  await supabase<void>("rpc/mark_b2_storage_objects_deleted", {
    method: "POST",
    body: JSON.stringify({
      p_storage_account_id: storageAccountId,
      p_object_keys: objectKeys,
      p_removed_bytes: removedBytes ?? null,
    }),
  });
}

async function releaseStorageReservation(reservationId: string | null): Promise<void> {
  if (!reservationId) return;
  await supabase<void>("rpc/release_b2_storage_reservation", {
    method: "POST",
    body: JSON.stringify({ p_reservation_id: reservationId, p_expired: true }),
  });
}


async function claimJob(): Promise<Job | null> {
  const rows = await supabase<Job[]>("rpc/claim_video_processing_job", {
    method: "POST",
    body: "{}",
  });
  return Array.isArray(rows) ? rows[0] ?? null : null;
}

async function getVideo(videoId: string): Promise<Video> {
  const rows = await supabase<Video[]>(
    `videos?id=eq.${encodeURIComponent(videoId)}&select=id,user_id,storage_key,mime_type,file_size_bytes,duration_seconds,sound_id,thumbnail_storage_key,storage_account_id,storage_reservation_id,playback_storage_key`,
  );
  if (!rows.length) throw new Error(`Video ${videoId} was not found.`);
  return rows[0];
}

async function downloadSource(storage: StorageConnection, key: string, path: string): Promise<void> {
  const object = await storage.client.send(new GetObjectCommand({ Bucket: storage.bucket, Key: key }));
  if (!object.Body) throw new Error("B2 returned an empty source object.");
  await pipeline(object.Body as NodeJS.ReadableStream, createWriteStream(path));
}

async function runFfmpeg(args: string[]): Promise<void> {
  await new Promise<void>((resolve, reject) => {
    const child = spawn("ffmpeg", args, { stdio: ["ignore", "ignore", "pipe"] });
    let stderr = "";
    child.stderr.on("data", chunk => {
      stderr = (stderr + chunk.toString()).slice(-12000);
    });
    child.on("error", reject);
    child.on("close", code => {
      if (code === 0) resolve();
      else reject(new Error(`FFmpeg exited with code ${code}: ${stderr}`));
    });
  });
}

async function deleteAllObjectVersions(
  storage: StorageConnection,
  objectKey: string,
): Promise<number> {
  const versions: Array<{ versionId: string; sizeBytes: number }> = [];
  let keyMarker: string | undefined;
  let versionIdMarker: string | undefined;

  do {
    const page = await storage.client.send(new ListObjectVersionsCommand({
      Bucket: storage.bucket,
      Prefix: objectKey,
      KeyMarker: keyMarker,
      VersionIdMarker: versionIdMarker,
      MaxKeys: 1000,
    }));

    for (const version of page.Versions ?? []) {
      if (version.Key === objectKey && version.VersionId) {
        versions.push({
          versionId: version.VersionId,
          sizeBytes: Number(version.Size ?? 0),
        });
      }
    }
    for (const marker of page.DeleteMarkers ?? []) {
      if (marker.Key === objectKey && marker.VersionId) {
        versions.push({ versionId: marker.VersionId, sizeBytes: 0 });
      }
    }

    if (!page.IsTruncated) break;
    keyMarker = page.NextKeyMarker ?? undefined;
    versionIdMarker = page.NextVersionIdMarker ?? undefined;
    if (!keyMarker && !versionIdMarker) {
      throw new Error("B2 returned an incomplete object-version pagination cursor.");
    }
  } while (true);

  let removedBytes = 0;
  for (const version of versions) {
    await storage.client.send(new DeleteObjectCommand({
      Bucket: storage.bucket,
      Key: objectKey,
      VersionId: version.versionId,
    }));
    removedBytes += version.sizeBytes;
  }
  return removedBytes;
}

async function getCreatorUsername(userId: string): Promise<string> {
  const rows = await supabase<Array<{ username: string }>>(
    `profiles?id=eq.${encodeURIComponent(userId)}&select=username`,
  );
  const username = rows[0]?.username?.trim().replace(/^@/, "");
  if (!username || !/^[A-Za-z0-9._-]{1,30}$/.test(username)) {
    throw new Error("The creator profile does not contain a valid public username.");
  }
  return username;
}

async function createWatermarkedDownload(
  video: Video,
  storage: StorageConnection,
  cleanPlaybackPath: string,
  outputPath: string,
  objectKey: string,
): Promise<void> {
  const username = await getCreatorUsername(video.user_id);
  const now = new Date().toISOString();
  const assetRows = await supabase<Array<{ video_id: string; attempt_count?: number }>>("video_download_assets?on_conflict=video_id", {
    method: "POST",
    headers: { Prefer: "resolution=merge-duplicates,return=representation" },
    body: JSON.stringify({
      video_id: video.id,
      storage_account_id: video.storage_account_id,
      object_key: objectKey,
      status: "processing",
      size_bytes: null,
      content_type: "video/mp4",
      creator_username: username,
      watermark_version: "moving-v1",
      last_error: null,
      completed_at: null,
      updated_at: now,
    }),
  });
  if (!Array.isArray(assetRows) || assetRows.length !== 1) {
    throw new Error("Unable to initialise the watermarked download record.");
  }

  let uploadAttempted = false;
  try {
    const [assetInfo, fontInfo] = await Promise.all([
      stat(watermarkAssetPath),
      stat(watermarkFontPath),
    ]);
    if (assetInfo.size <= 0 || fontInfo.size <= 0) {
      throw new Error("The SephLoop watermark artwork or font is unavailable.");
    }

    const filter = String.raw`[0:v]setsar=1[base];
[1:v]scale=44:-1,format=rgba[mark];
[base][mark]overlay=x='if(lt(mod(t\,12)\,3)\,24\,if(lt(mod(t\,12)\,6)\,W-w-24\,if(lt(mod(t\,12)\,9)\,24\,W-w-24)))':y='if(lt(mod(t\,12)\,6)\,24\,H-h-24)':eval=frame[branded];
[branded]drawtext=fontfile=${watermarkFontPath}:text='@${username}':fontcolor=white:fontsize='if(gte(w\,720)\,26\,if(gte(w\,480)\,18\,6))':box=1:boxcolor=black@0.42:boxborderw=8:x='if(lt(mod(t\,12)\,3)\,78\,if(lt(mod(t\,12)\,6)\,w-text_w-78\,if(lt(mod(t\,12)\,9)\,78\,w-text_w-78)))':y='if(lt(mod(t\,12)\,6)\,24+(44-text_h)/2\,h-24-text_h-(44-text_h)/2)'[outv]`;

    await runFfmpeg([
      "-y",
      "-i", cleanPlaybackPath,
      "-loop", "1", "-framerate", "30", "-i", watermarkAssetPath,
      "-filter_complex", filter,
      "-map", "[outv]",
      "-map", "0:a?",
      "-c:v", "libx264",
      "-preset", "veryfast",
      "-crf", "23",
      "-pix_fmt", "yuv420p",
      "-c:a", "copy",
      "-movflags", "+faststart",
      "-t", "600",
      "-shortest",
      outputPath,
    ]);

    uploadAttempted = true;
    const downloadBytes = await uploadFile(
      storage,
      video.storage_account_id,
      outputPath,
      objectKey,
      "video/mp4",
      maxWatermarkedDownloadBytes,
    );
    await recordStorageObject(
      video.storage_account_id,
      objectKey,
      "video_download_watermarked",
      downloadBytes,
      "video/mp4",
      video.id,
    );
    const completedAt = new Date().toISOString();
    await supabase<void>(
      `video_download_assets?video_id=eq.${encodeURIComponent(video.id)}`,
      {
        method: "PATCH",
        headers: { Prefer: "return=minimal" },
        body: JSON.stringify({
          status: "ready",
          attempt_count: 0,
          next_retry_at: null,
          size_bytes: downloadBytes,
          last_error: null,
          completed_at: completedAt,
          updated_at: completedAt,
        }),
      },
    );
    process.stdout.write("Created watermarked download for video " + video.id + " as @" + username + "\n");
  } catch (error) {
    const detail = (error instanceof Error ? error.message : String(error)).slice(0, 2000);
    if (uploadAttempted) {
      try {
        await markStorageObjectsPendingDelete(video.storage_account_id, [objectKey]);
        const removedBytes = await deleteAllObjectVersions(storage, objectKey);
        await markStorageObjectsDeleted(video.storage_account_id, [objectKey], removedBytes);
      } catch (cleanupError) {
        process.stderr.write(
          "Unable to clean up failed watermarked download " + objectKey + ": " + String(cleanupError) + "\\n",
        );
      }
    }
    await supabase<void>(
      `video_download_assets?video_id=eq.${encodeURIComponent(video.id)}`,
      {
        method: "PATCH",
        headers: { Prefer: "return=minimal" },
        body: JSON.stringify({
          status: "failed",
          attempt_count: Number(assetRows[0]?.attempt_count ?? 0) + 1,
          next_retry_at: new Date(Date.now() + Math.min(6 * 60 * 60 * 1000, 30_000 * 2 ** Math.min(Number(assetRows[0]?.attempt_count ?? 0), 8))).toISOString(),
          last_error: detail,
          updated_at: new Date().toISOString(),
        }),
      },
    ).catch(updateError => {
      process.stderr.write("Unable to mark watermarked download as failed: " + String(updateError) + "\n");
    });
    throw error;
  }
}

let lastWatermarkRetryScanAt = 0;
async function retryFailedWatermarkedDownloads(): Promise<void> {
  if (Date.now() - lastWatermarkRetryScanAt < 30_000) return;
  lastWatermarkRetryScanAt = Date.now();
  const due = await supabase<Array<{ video_id: string }>>(
    "video_download_assets?status=eq.failed&attempt_count=lt.8&next_retry_at=lte." +
      encodeURIComponent(new Date().toISOString()) +
      "&select=video_id&order=next_retry_at.asc&limit=3",
  );
  for (const item of due) {
    try {
      const video = await getVideo(item.video_id);
      if (!video.playback_storage_key) throw new Error("The clean playback file is not available for watermark retry.");
      const storage = await getStorageConnection(video.storage_account_id);
      const work = await mkdtemp(join(tmpdir(), "sephloop-watermark-retry-"));
      try {
        const cleanPlayback = join(work, "playback.mp4");
        const watermarked = join(work, "download-watermarked.mp4");
        await downloadSource(storage, video.playback_storage_key, cleanPlayback);
        await createWatermarkedDownload(
          video,
          storage,
          cleanPlayback,
          watermarked,
          `videos/${video.user_id}/${video.id}/download-watermarked.mp4`,
        );
        process.stdout.write("Recovered watermarked download for video " + video.id + "\\n");
      } finally {
        await rm(work, { recursive: true, force: true });
      }
    } catch (error) {
      process.stderr.write(
        "Watermarked download retry failed for " + item.video_id + ": " +
          (error instanceof Error ? error.message : String(error)) + "\\n",
      );
    }
  }
}

async function uploadFile(
  storage: StorageConnection,
  storageAccountId: string,
  path: string,
  key: string,
  contentType: string,
  maximumBytes: number,
): Promise<number> {
  const info = await stat(path);
  if (info.size <= 0) throw new Error(`FFmpeg created an empty file: ${key}`);
  if (info.size > maximumBytes) throw new Error(`Processed object exceeds the size limit: ${key}`);
  // A retry reuses deterministic keys. Remove old B2 versions before writing
  // a replacement so hidden versions do not accumulate indefinitely.
  await markStorageObjectsPendingDelete(storageAccountId, [key]);
  const removedBytes = await deleteAllObjectVersions(storage, key);
  await markStorageObjectsDeleted(storageAccountId, [key], removedBytes);
  await storage.client.send(new PutObjectCommand({
    Bucket: storage.bucket,
    Key: key,
    Body: createReadStream(path),
    ContentLength: info.size,
    ContentType: contentType,
  }));
  const stored = await storage.client.send(new HeadObjectCommand({ Bucket: storage.bucket, Key: key }));
  if (stored.ContentLength !== info.size || stored.ContentType !== contentType) {
    throw new Error(`B2 verification failed for processed object: ${key}`);
  }
  return info.size;
}

async function complete(videoId: string, playbackKey: string, thumbnailKey: string): Promise<void> {
  await supabase<void>("rpc/complete_video_processing_job", {
    method: "POST",
    body: JSON.stringify({
      p_video_id: videoId,
      p_playback_storage_key: playbackKey,
      p_thumbnail_storage_key: thumbnailKey,
    }),
  });
}

async function fail(job: Job, error: unknown): Promise<void> {
  const message = (error instanceof Error ? error.message : String(error)).slice(0, 4000);
  await supabase<void>("rpc/fail_video_processing_job", {
    method: "POST",
    body: JSON.stringify({
      p_video_id: job.video_id,
      p_error: message,
      p_terminal: job.attempts >= 3,
    }),
  });
}

async function renewClaim(videoId: string): Promise<void> {
  const now = new Date().toISOString();
  await supabase(
    `video_processing_jobs?video_id=eq.${encodeURIComponent(videoId)}&status=eq.processing`,
    {
      method: "PATCH",
      headers: { Prefer: "return=minimal" },
      body: JSON.stringify({ claimed_at: now, updated_at: now }),
    },
  );
}

async function probeSource(path: string): Promise<{ duration: number; width: number; height: number; hasAudio: boolean }> {
  return await new Promise((resolve, reject) => {
    const child = spawn("ffprobe", [
      "-v", "error",
      "-show_entries", "format=duration:stream=codec_type,width,height",
      "-of", "json",
      path,
    ], { stdio: ["ignore", "pipe", "pipe"] });
    let stdout = "";
    let stderr = "";
    child.stdout.on("data", chunk => { stdout += chunk.toString(); });
    child.stderr.on("data", chunk => { stderr = (stderr + chunk.toString()).slice(-4000); });
    child.on("error", reject);
    child.on("close", code => {
      if (code !== 0) {
        reject(new Error("Unable to inspect uploaded video: " + stderr));
        return;
      }
      try {
        const parsed = JSON.parse(stdout) as {
          format?: { duration?: string };
          streams?: Array<{ codec_type?: string; width?: number; height?: number }>;
        };
        const video = parsed.streams?.find(stream => stream.codec_type === "video");
        const duration = Number(parsed.format?.duration);
        const width = Number(video?.width);
        const height = Number(video?.height);
        if (!Number.isFinite(duration) || !Number.isFinite(width) || !Number.isFinite(height)) {
          throw new Error("Uploaded file has incomplete video metadata.");
        }
        resolve({ duration, width, height, hasAudio: (parsed.streams ?? []).some(stream => stream.codec_type === "audio") });
      } catch (error) {
        reject(error);
      }
    });
  });
}

async function processVideoJob(job: Job): Promise<void> {
  const video = await getVideo(job.video_id);
  if (!video.storage_key) throw new Error("Source storage key is missing.");
  if (!video.storage_account_id) throw new Error("Video storage account is missing.");
  const storage = await getStorageConnection(video.storage_account_id);
  if (video.file_size_bytes <= 0 || video.file_size_bytes > maxInputBytes) throw new Error("Source file is outside the 1 byte–500 MB processing limit.");
  if (video.duration_seconds <= 0 || video.duration_seconds > 600) throw new Error("Video duration is outside the 10-minute processing limit.");
  if (!["video/mp4", "video/quicktime", "video/webm"].includes(video.mime_type)) throw new Error("Unsupported source MIME type: " + video.mime_type);

  const work = await mkdtemp(join(tmpdir(), "sephloop-"));
  const source = join(work, "source");
  const output = join(work, "processed.mp4");
  const watermarkedDownload = join(work, "download-watermarked.mp4");
  const thumbnail = join(work, "thumbnail.jpg");
  const selectedSound = join(work, "selected-sound.mp3");
  const extractedSound = join(work, "original-sound.mp3");
  const prefix = "videos/" + video.user_id + "/" + video.id;
  const playbackKey = prefix + "/processed.mp4";
  const watermarkedDownloadKey = prefix + "/download-watermarked.mp4";
  const thumbnailKey = prefix + "/thumbnail.jpg";

  try {
    await downloadSource(storage, video.storage_key, source);
    const sourceInfo = await stat(source);
    if (sourceInfo.size !== video.file_size_bytes) throw new Error("Downloaded source size does not match the declared upload size.");
    const metadata = await probeSource(source);
    if (metadata.duration <= 0 || metadata.duration > 600) throw new Error("The actual source duration is outside the 10-minute limit.");
    if (metadata.width <= 0 || metadata.height <= 0 || metadata.width > 3840 || metadata.height > 2160 || metadata.width * metadata.height > 3840 * 2160) {
      throw new Error("Source video resolution exceeds the supported 4K limit.");
    }
    // The phone's duration reading is only an estimate. Store FFprobe's measured duration.
    await supabase<void>(
      `videos?id=eq.${encodeURIComponent(video.id)}&status=eq.processing`,
      {
        method: "PATCH",
        headers: { Prefer: "return=minimal" },
        body: JSON.stringify({ duration_seconds: metadata.duration }),
      },
    );

    let outputAudioKey: string | null = null;
    let selectedSoundForMix = false;
    if (video.sound_id) {
      const sounds = await supabase<Array<{ id: string; source_video_id: string; audio_storage_key: string; storage_account_id: string }>>(
        "sounds?id=eq." + encodeURIComponent(video.sound_id) + "&select=id,source_video_id,audio_storage_key,storage_account_id",
      );
      const sound = sounds[0];
      if (!sound) throw new Error("Selected sound is unavailable.");
      outputAudioKey = sound.audio_storage_key;
      if (sound.source_video_id !== video.id) {
      const soundStorage = await getStorageConnection(sound.storage_account_id);
      const soundObject = await soundStorage.client.send(new GetObjectCommand({ Bucket: soundStorage.bucket, Key: sound.audio_storage_key }));
      if (!soundObject.Body) throw new Error("Selected sound audio is empty.");
      await pipeline(soundObject.Body as NodeJS.ReadableStream, createWriteStream(selectedSound));
      if ((await stat(selectedSound)).size <= 0) throw new Error("Selected sound audio is empty.");
      selectedSoundForMix = true;
      }
    } else if (metadata.hasAudio) {
      const existing = await supabase<Array<{ id: string; audio_storage_key: string }>>(
        "sounds?source_video_id=eq." + encodeURIComponent(video.id) + "&select=id,audio_storage_key",
      );
      let originalSoundId = existing[0]?.id;
      const originalSoundKey = existing[0]?.audio_storage_key || ("sounds/" + video.user_id + "/" + video.id + "/original.mp3");
      if (!existing.length) {
        await runFfmpeg(["-y", "-i", source, "-vn", "-ac", "2", "-ar", "44100", "-b:a", "192k", "-t", String(metadata.duration), extractedSound]);
        const extractedSoundBytes = await uploadFile(storage, video.storage_account_id, extractedSound, originalSoundKey, "audio/mpeg", 40 * 1024 * 1024);
        await recordStorageObject(video.storage_account_id, originalSoundKey, "sound_audio", extractedSoundBytes, "audio/mpeg", video.id);
        const created = await supabase<Array<{ id: string }>>("sounds", {
          method: "POST",
          headers: { Prefer: "return=representation" },
          body: JSON.stringify({
            source_video_id: video.id,
            creator_id: video.user_id,
            title: "Original sound",
            audio_storage_key: originalSoundKey,
            storage_account_id: video.storage_account_id,
            duration_seconds: Math.min(metadata.duration, 600),
          }),
        });
        originalSoundId = created[0]?.id;
      }
      if (originalSoundId) {
        await supabase("videos?id=eq." + encodeURIComponent(video.id), {
          method: "PATCH",
          headers: { Prefer: "return=minimal" },
          body: JSON.stringify({ sound_id: originalSoundId }),
        });
      }
      outputAudioKey = originalSoundKey;
    }

    const args = ["-y", "-i", source];
    if (selectedSoundForMix) args.push("-i", selectedSound);
    if (selectedSoundForMix) {
      if (metadata.hasAudio) {
        args.push("-filter_complex", "[0:a]volume=0.25[original];[1:a]volume=1.0[music];[original][music]amix=inputs=2:duration=longest:dropout_transition=2[aout]", "-map", "0:v:0", "-map", "[aout]");
      } else {
        args.push("-map", "0:v:0", "-map", "1:a:0");
      }
    } else {
      args.push("-map", "0:v:0", "-map", "0:a?");
    }
    args.push("-vf", "scale='min(1080,iw)':-2", "-c:v", "libx264", "-preset", "veryfast", "-crf", "23", "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "128k", "-movflags", "+faststart", "-t", String(metadata.duration), output);
    await runFfmpeg(args);
    await runFfmpeg(["-y", "-i", source, "-frames:v", "1", "-vf", "scale='min(720,iw)':-2", "-q:v", "3", thumbnail]);

    const playbackBytes = await uploadFile(storage, video.storage_account_id, output, playbackKey, "video/mp4", maxProcessedVideoBytes);
    await recordStorageObject(video.storage_account_id, playbackKey, "video_playback", playbackBytes, "video/mp4", video.id);

    // A creator-selected cover is uploaded before processing starts. Never replace it
    // with the automatically generated fallback thumbnail.
    let publishedThumbnailKey = thumbnailKey;
    if (video.thumbnail_storage_key?.endsWith("/custom-cover.jpg")) {
      const customCover = await storage.client.send(new HeadObjectCommand({
        Bucket: storage.bucket,
        Key: video.thumbnail_storage_key,
      }));
      if (!Number.isSafeInteger(Number(customCover.ContentLength)) ||
          Number(customCover.ContentLength) < 1 ||
          Number(customCover.ContentLength) > 5 * 1024 * 1024 ||
          (customCover.ContentType ?? "").toLowerCase() !== "image/jpeg") {
        throw new Error("The creator-selected cover is missing or invalid.");
      }
      publishedThumbnailKey = video.thumbnail_storage_key;
    } else {
      const thumbnailBytes = await uploadFile(storage, video.storage_account_id, thumbnail, thumbnailKey, "image/jpeg", 10 * 1024 * 1024);
      await recordStorageObject(video.storage_account_id, thumbnailKey, "video_thumbnail", thumbnailBytes, "image/jpeg", video.id);
    }
    // Export a separate branded copy; never alter the clean in-app playback file.
    // Retry transient FFmpeg, B2 and profile failures without blocking clean playback publication.
    let watermarkReady = false;
    let watermarkError: unknown = null;
    for (let attempt = 1; attempt <= 3; attempt++) {
      try {
        await createWatermarkedDownload(video, storage, output, watermarkedDownload, watermarkedDownloadKey);
        watermarkReady = true;
        break;
      } catch (error) {
        watermarkError = error;
        process.stderr.write(`Watermarked download attempt ${attempt}/3 failed for video ${video.id}: ${error instanceof Error ? error.message : String(error)}\n`);
        if (attempt < 3) await new Promise(resolve => setTimeout(resolve, attempt * 5000));
      }
    }
    if (!watermarkReady) {
      process.stderr.write(`Watermarked download for video ${video.id} remains failed after retries: ${watermarkError instanceof Error ? watermarkError.message : String(watermarkError)}\n`);
    }

    await complete(video.id, playbackKey, publishedThumbnailKey);
    process.stdout.write("Published video " + video.id + (outputAudioKey ? " with sound " + outputAudioKey : "") + "\n");
  } finally {
    await rm(work, { recursive: true, force: true });
  }
}
async function cleanupExpiredUploads(): Promise<void> {
  const expiredBefore = encodeURIComponent(new Date().toISOString());
  const expired = await supabase<Array<{
    id: string;
    storage_key: string;
    storage_account_id: string;
    storage_reservation_id: string | null;
    thumbnail_storage_key: string | null;
  }>>(
    `videos?status=eq.processing&upload_completed_at=is.null&upload_expires_at=lt.${expiredBefore}&select=id,storage_key,storage_account_id,storage_reservation_id,thumbnail_storage_key`,
  );

  for (const video of expired) {
    try {
      const storage = await getStorageConnection(video.storage_account_id);
      if (storage.reconciliationInProgress) continue;
      const keys = [...new Set([video.storage_key, video.thumbnail_storage_key].filter(
        (key): key is string => typeof key === "string" && key.length > 0,
      ))];
      await markStorageObjectsPendingDelete(video.storage_account_id, keys);
      for (const key of keys) {
        await deleteAllObjectVersions(storage, key);
      }
      // An incomplete upload is still covered by its reservation, not used_bytes.
      // Subtract only any previously inventoried versions, never the uncommitted PUT.
      await markStorageObjectsDeleted(video.storage_account_id, keys);
      await releaseStorageReservation(video.storage_reservation_id);
      await supabase<void>(
        `videos?id=eq.${encodeURIComponent(video.id)}&status=eq.processing&upload_completed_at=is.null`,
        {
          method: "PATCH",
          headers: { Prefer: "return=minimal" },
          body: JSON.stringify({
            status: "failed",
            processing_error: "Upload URL expired before upload completion.",
          }),
        },
      );
    } catch (error) {
      process.stderr.write(
        `Unable to clean up expired upload ${video.id}: ${error instanceof Error ? error.message : String(error)}
`,
      );
    }
  }

  // Also release expired reservations whose upload row was never created.
  // Reservations attached to a still-pending upload are left alone if its B2
  // objects could not be deleted; the SQL function protects those rows.
  await supabase<number>("rpc/expire_b2_storage_reservations", {
    method: "POST",
    body: "{}",
  });
}

async function main(): Promise<void> {
  process.stdout.write("SephLoop video worker started.\n");
  while (true) {
    try {
      await refreshStorageHealthIfDue();
      await cleanupExpiredUploads();
      await retryFailedWatermarkedDownloads();
      const job = await claimJob();
      if (!job) {
        await new Promise(resolve => setTimeout(resolve, pollMs));
        continue;
      }
      const heartbeat = setInterval(() => {
        void renewClaim(job.video_id).catch(error => {
          process.stderr.write(`Unable to renew claim for ${job.video_id}: ${String(error)}
`);
        });
      }, 5 * 60 * 1000);
      try {
        await processVideoJob(job);
      } catch (error) {
        process.stderr.write(`Video ${job.video_id} failed: ${String(error)}
`);
        await fail(job, error);
      } finally {
        clearInterval(heartbeat);
      }
    } catch (error) {
      process.stderr.write(`Worker loop error: ${String(error)}
`);
      await new Promise(resolve => setTimeout(resolve, Math.max(pollMs, 10000)));
    }
  }
}

main().catch(error => {
  process.stderr.write(`Fatal worker error: ${String(error)}
`);
  process.exitCode = 1;
});
