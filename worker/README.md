# SephLoop video processing worker

This service claims jobs from `video_processing_jobs`, downloads the original video from private Backblaze B2 storage, transcodes it with FFmpeg to H.264/AAC MP4, creates a JPEG thumbnail, uploads both objects to B2, and marks the video as published.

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

The B2 application key should be restricted to the dedicated private bucket and have only the read/write capabilities needed by the worker.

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

Deploy one or more replicas on a persistent worker service. The database claim function uses row locking so multiple replicas can safely claim different jobs.

## Operational notes

- The worker never exposes B2 credentials to the Android client.
- The source object's size is checked against the declared upload size; FFprobe independently validates actual duration and caps source resolution at 4K before transcoding.
- FFmpeg output is normalized to MP4/H.264/AAC with fast-start metadata.
- Failed jobs are returned to pending until the queue's three-attempt limit is reached.
- Monitor container logs and Supabase Edge/Postgres logs. Configure restart-on-failure at the hosting provider.
- This worker expects `claim_video_processing_job()`, `complete_video_processing_job()` and `fail_video_processing_job()` RPCs, plus the `video_processing_jobs` / `videos` columns documented in the repository's backend migrations. The required queue schema and atomic claim/complete/fail RPC migrations are applied to the hosted Supabase project and tracked in `supabase/migrations/`. The completion and failure RPCs update the video and queue state atomically.


- Expired uploads are cleaned up from B2 before their database rows are marked failed. If B2 is temporarily unavailable, the worker leaves the row eligible for another cleanup attempt.


## Render deployment

The repository root contains `render.yaml`, a persistent background-worker blueprint in the Frankfurt region. Connect this repository to Render, create a Blueprint, and provide the secret environment variables when prompted. Keep `autoDeploy` disabled until you are ready to deploy a new worker version. The configured Standard worker is a paid resource; check Render's current price and approve the recurring cost before creating it.

The worker does not expose an HTTP port. It polls the Supabase queue, so deploy it as a Background Worker, not a web service.
