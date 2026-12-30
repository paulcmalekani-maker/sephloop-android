import { spawn } from "node:child_process";
import { createWriteStream, createReadStream } from "node:fs";
import { mkdtemp, rm, stat } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { pipeline } from "node:stream/promises";
import {
  GetObjectCommand,
  HeadObjectCommand,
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
};

const required = (name: string): string => {
  const value = process.env[name];
  if (!value) throw new Error(`Missing required environment variable: ${name}`);
  return value;
};

const supabaseUrl = required("SUPABASE_URL").replace(/\/$/, "");
const serviceKey = required("SUPABASE_SERVICE_ROLE_KEY");
const bucket = required("B2_BUCKET");
const pollMs = Number(process.env.POLL_INTERVAL_MS ?? 5000);
const maxInputBytes = 500 * 1024 * 1024;

const s3 = new S3Client({
  region: required("B2_REGION"),
  endpoint: required("B2_ENDPOINT"),
  forcePathStyle: true,
  credentials: {
    accessKeyId: required("B2_KEY_ID"),
    secretAccessKey: required("B2_APPLICATION_KEY"),
  },
});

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

async function claimJob(): Promise<Job | null> {
  const rows = await supabase<Job[]>("rpc/claim_video_processing_job", {
    method: "POST",
    body: "{}",
  });
  return Array.isArray(rows) ? rows[0] ?? null : null;
}

async function getVideo(videoId: string): Promise<Video> {
  const rows = await supabase<Video[]>(
    `videos?id=eq.${encodeURIComponent(videoId)}&select=id,user_id,storage_key,mime_type,file_size_bytes,duration_seconds`,
  );
  if (!rows.length) throw new Error(`Video ${videoId} was not found.`);
  return rows[0];
}

async function downloadSource(key: string, path: string): Promise<void> {
  const object = await s3.send(new GetObjectCommand({ Bucket: bucket, Key: key }));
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

async function uploadFile(
  path: string,
  key: string,
  contentType: string,
  maximumBytes: number,
): Promise<void> {
  const info = await stat(path);
  if (info.size <= 0) throw new Error(`FFmpeg created an empty file: ${key}`);
  if (info.size > maximumBytes) throw new Error(`Processed object exceeds the size limit: ${key}`);
  await s3.send(new PutObjectCommand({
    Bucket: bucket,
    Key: key,
    Body: createReadStream(path),
    ContentLength: info.size,
    ContentType: contentType,
  }));
  const stored = await s3.send(new HeadObjectCommand({ Bucket: bucket, Key: key }));
  if (stored.ContentLength !== info.size || stored.ContentType !== contentType) {
    throw new Error(`B2 verification failed for processed object: ${key}`);
  }
}

async function complete(videoId: string, playbackKey: string, thumbnailKey: string): Promise<void> {
  const now = new Date().toISOString();
  await supabase(
    `videos?id=eq.${encodeURIComponent(videoId)}`,
    {
      method: "PATCH",
      headers: { Prefer: "return=minimal" },
      body: JSON.stringify({
        status: "published",
        playback_storage_key: playbackKey,
        thumbnail_storage_key: thumbnailKey,
        processing_error: null,
        processing_completed_at: now,
      }),
    },
  );
  await supabase(
    `video_processing_jobs?video_id=eq.${encodeURIComponent(videoId)}`,
    {
      method: "PATCH",
      headers: { Prefer: "return=minimal" },
      body: JSON.stringify({ status: "completed", last_error: null, claimed_at: null }),
    },
  );
}

async function fail(job: Job, error: unknown): Promise<void> {
  const message = (error instanceof Error ? error.message : String(error)).slice(0, 4000);
  const terminal = job.attempts >= 3;
  const now = new Date().toISOString();
  await supabase(
    `video_processing_jobs?video_id=eq.${encodeURIComponent(job.video_id)}`,
    {
      method: "PATCH",
      headers: { Prefer: "return=minimal" },
      body: JSON.stringify({
        status: terminal ? "failed" : "pending",
        last_error: message,
        claimed_at: null,
        updated_at: now,
      }),
    },
  );
  if (terminal) {
    await supabase(
      `videos?id=eq.${encodeURIComponent(job.video_id)}`,
      {
        method: "PATCH",
        headers: { Prefer: "return=minimal" },
        body: JSON.stringify({ status: "failed", processing_error: message }),
      },
    );
  }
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

async function processVideoJob(job: Job): Promise<void> {
  const video = await getVideo(job.video_id);
  if (!video.storage_key) throw new Error("Source storage key is missing.");
  if (video.file_size_bytes <= 0 || video.file_size_bytes > maxInputBytes) {
    throw new Error("Source file is outside the 1 byte–500 MB processing limit.");
  }
  if (video.duration_seconds <= 0 || video.duration_seconds > 600) {
    throw new Error("Video duration is outside the 10-minute processing limit.");
  }
  if (!["video/mp4", "video/quicktime", "video/webm"].includes(video.mime_type)) {
    throw new Error(`Unsupported source MIME type: ${video.mime_type}`);
  }

  const work = await mkdtemp(join(tmpdir(), "sephloop-"));
  const source = join(work, "source");
  const output = join(work, "processed.mp4");
  const thumbnail = join(work, "thumbnail.jpg");
  const prefix = `videos/${video.user_id}/${video.id}`;
  const playbackKey = `${prefix}/processed.mp4`;
  const thumbnailKey = `${prefix}/thumbnail.jpg`;

  try {
    await downloadSource(video.storage_key, source);
    const sourceInfo = await stat(source);
    if (sourceInfo.size !== video.file_size_bytes) {
      throw new Error("Downloaded source size does not match the declared upload size.");
    }

    await runFfmpeg([
      "-y", "-i", source,
      "-map", "0:v:0", "-map", "0:a?",
      "-vf", "scale='min(1080,iw)':-2",
      "-c:v", "libx264", "-preset", "veryfast", "-crf", "23",
      "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "128k",
      "-movflags", "+faststart", output,
    ]);
    await runFfmpeg([
      "-y", "-ss", "1", "-i", source,
      "-frames:v", "1", "-vf", "scale='min(720,iw)':-2",
      "-q:v", "3", thumbnail,
    ]);

    await uploadFile(output, playbackKey, "video/mp4", maxInputBytes);
    await uploadFile(thumbnail, thumbnailKey, "image/jpeg", 10 * 1024 * 1024);
    await complete(video.id, playbackKey, thumbnailKey);
    process.stdout.write(`Published video ${video.id}\n`);
  } finally {
    await rm(work, { recursive: true, force: true });
  }
}

async function main(): Promise<void> {
  process.stdout.write("SephLoop video worker started.\n");
  while (true) {
    try {
      const job = await claimJob();
      if (!job) {
        await new Promise(resolve => setTimeout(resolve, pollMs));
        continue;
      }
      try {
        await processVideoJob(job);
      } catch (error) {
        process.stderr.write(`Video ${job.video_id} failed: ${String(error)}\n`);
        await fail(job, error);
      }
    } catch (error) {
      process.stderr.write(`Worker loop error: ${String(error)}\n`);
      await new Promise(resolve => setTimeout(resolve, Math.max(pollMs, 10000)));
    }
  }
}

main().catch(error => {
  process.stderr.write(`Fatal worker error: ${String(error)}\n`);
  process.exitCode = 1;
});
