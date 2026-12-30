# SephLoop video processing worker

This service claims jobs from `video_processing_jobs`, downloads the original video from private Backblaze B2 storage, extracts an MP3 for reusable original sound when no sound was selected, and transcodes the video with FFmpeg to H.264/AAC MP4. When a creator reuses another sound, the worker downloads that sound and mixes it with the source audio (source audio at 25%, selected sound at full level). It creates a JPEG thumbnail, uploads processed objects to B2, and marks the video as published.

## Required environment

Set these only in the worker host's secret manager:

- `SUPABASE_URL`
- `SUPABASE_SERVICE_ROLE_KEY` — server-side only; never add to Android or GitHub source.
- `B2_ENDPOINT` — S3-compatible endpoint for the bucket's actual region.
- `B2_REGION`
- `B2_BUCKET`
- `B2_KEY_ID`
- `B2_APPLICATION_KEY`
- Optional `POLL_INTERVAL_MS` (default 5000).

The B2 application key should be restricted to the dedicated private bucket and have the read, write and delete capabilities needed for upload, output verification and expired-source cleanup.

## Run locally

```bash
npm install
npm run build
npm start
```

FFmpeg must be installed and available as `ffmpeg` on PATH.

## Container

```bash
docker build -t sephloop-video-worker .
docker run --env-file .env sephloop-video-worker
```

Run this process on a computer you control for development and testing, or on a persistent Docker host for production. The computer/host must stay online while jobs are processed. The database claim function uses row locking so multiple replicas can safely claim different jobs.

## Operational notes

- The worker never exposes B2 credentials to the Android client.
- The source object's size is checked against the declared upload size; FFprobe independently validates actual duration and caps source resolution at 4K before transcoding.
- FFmpeg output is normalized to MP4/H.264/AAC with fast-start metadata.
- Failed jobs are returned to pending until the queue's three-attempt limit is reached.
- Monitor container logs and Supabase Edge/Postgres logs. Configure restart-on-failure at the hosting provider.
- This worker expects `claim_video_processing_job()`, `complete_video_processing_job()` and `fail_video_processing_job()` RPCs, plus the `video_processing_jobs` / `videos` columns documented in the repository's backend migrations. The required queue schema and atomic claim/complete/fail RPC migrations are applied to the hosted Supabase project and tracked in `supabase/migrations/`. The completion and failure RPCs update the video and queue state atomically.


- Expired uploads are cleaned up from B2 before their database rows are marked failed. If B2 is temporarily unavailable, the worker leaves the row eligible for another cleanup attempt.


## Cloudflare Workers

Cloudflare Workers Free is not suitable for this FFmpeg process. The 10 ms CPU limit per request is intended for lightweight edge request handling, not sustained video transcoding. The dashboard-created `sephloop-api` Worker currently remains a standalone Hello World deployment and is not part of the upload, storage or processing path.

Do not put the Supabase service-role key or B2 application credentials in that public Worker. The Android app continues to call the authenticated Supabase Edge Functions directly.

## Reusable sounds

- Each new upload with an audio track gets an Original sound MP3 stored under sounds/<creator>/<video>/original.mp3 and a row in public.sounds.
- A video created with a selected sound stores its sound_id; the worker applies that audio during processing while preserving quieter source audio when present.
- The sound row is linked to its source video, and the database trigger increments use_count for each reuse.
- Sound audio is served to signed-in clients through the sound-library Edge Function using short-lived B2 signed URLs.
- Original sound rows are retry-safe: a worker retry reuses the existing row and does not mix the source video with its own extracted sound twice.
