# SephLoop video processing worker

This service claims jobs from `video_processing_jobs`, downloads each original video from the Backblaze B2 account recorded on that video, extracts an MP3 for reusable original sound when no sound was selected, transcodes the video with FFmpeg to H.264/AAC MP4, and writes the processed video, thumbnail and extracted audio back to the same assigned account. Reused sounds are read from the account recorded on the sound itself.

## Required environment

Set these only in the worker host's secret manager:

- `SUPABASE_URL`
- `SUPABASE_SERVICE_ROLE_KEY` — server-side only; never add to Android or GitHub source.
- Account 1 legacy settings: `B2_ENDPOINT`, `B2_REGION`, `B2_BUCKET`, `B2_KEY_ID`, and `B2_APPLICATION_KEY`.
- Optional `POLL_INTERVAL_MS` (default 5000).

For any additional account that is explicitly authorized for this use, add its application-key credentials to the worker host's secret manager using the exact prefix recorded in `public.storage_accounts.credential_prefix`. For example, a prefix of `B2_ACCOUNT_2` requires:

- `B2_ACCOUNT_2_KEY_ID`
- `B2_ACCOUNT_2_APPLICATION_KEY`

The account's endpoint, region and bucket are read from `public.storage_accounts`. Do not put application keys in that table, in GitHub, or in the Android app. Use a bucket-restricted Backblaze application key, not the master key. For the current S3-compatible worker operations, the key must include `listFiles` (Backblaze maps this to S3 `List Object Versions`), `readFiles`, `writeFiles`, and `deleteFiles`. The latter three cover object metadata/download, uploads/deletion by name, and permanent deletion by version ID respectively. See [Backblaze's S3-compatible key capability mapping](https://www.backblaze.com/docs/cloud-storage-s3-compatible-app-keys). The separate `listAllBucketNames` capability is for S3 `List Buckets` and is not required by this worker.

**Additional accounts are not eligible for allocation by default.** The registry requires explicit provider authorization, a configured safe capacity limit and a completed usage reconciliation before more than one account can receive uploads. Confirm the arrangement is permitted by Backblaze before authorizing another account; the system must not be used to circumvent provider storage limits or pricing.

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

## Storage routing and accounting

- Every video stores its immutable `storage_account_id`; the worker reads that account's endpoint, region and bucket from Supabase.
- The source, processed video and generated thumbnail stay in the same assigned account.
- A reused sound is downloaded from the account stored on its `sounds` row.
- Every processed output and extracted sound is verified in B2 and recorded in `storage_objects`; repeated processing removes older versions before replacing deterministic keys.
- Backblaze B2 buckets retain object versions by default. A normal delete can create a hide marker while older data remains billable. SephLoop lists and permanently deletes all versions for media being removed, and prunes superseded upload versions.
- Expired uploads are deleted from their assigned account before the reservation is released and the video is marked failed.
- Existing files are never silently redirected to another account. A migration must copy and verify an object before changing its recorded location.
- Health state controls new allocation. A degraded account's existing objects remain addressable so playback, processing and deletion can still be retried.

## Processing behavior

- The source object's size is checked against the declared upload size; FFprobe independently validates actual duration and caps source resolution at 4K before transcoding.
- FFmpeg output is normalized to MP4/H.264/AAC with fast-start metadata.
- Failed jobs are returned to pending until the queue's three-attempt limit is reached.
- Monitor container logs and Supabase Edge/Postgres logs. Configure restart-on-failure at the hosting provider.
- This worker expects `claim_video_processing_job()`, `complete_video_processing_job()` and `fail_video_processing_job()` RPCs, plus the `video_processing_jobs` / `videos` columns documented in the repository's backend migrations. The completion and failure RPCs update the video and queue state atomically.

## Cloudflare Workers

Cloudflare Workers Free is not suitable for this FFmpeg process. The 10 ms CPU limit per request is intended for lightweight edge request handling, not sustained video transcoding. The dashboard-created `sephloop-api` Worker currently remains a standalone Hello World deployment and is not part of the upload, storage or processing path.

Do not put the Supabase service-role key or B2 application credentials in that public Worker. The Android app continues to call the authenticated Supabase Edge Functions directly.

## Watermarked download exports

- The worker keeps `processed.mp4` as the clean in-app playback file.
- It separately renders `download-watermarked.mp4` from that clean output, embedding the SephLoop gradient play mark and the creator's current public `@username`.
- The mark and username move through all four corners in a repeating 12-second cycle, changing corner every three seconds. The watermark is burned into the exported video frames, not added as a player overlay.
- The export preserves the processed audio stream, re-encodes the video to H.264, and is stored privately in the same B2 account as the source video.
- Each export is tracked in `public.video_download_assets` and `public.storage_objects` with object kind `video_download_watermarked`; its size is included in B2 usage accounting.
- The Docker image includes the transparent SephLoop mark asset and DejaVu Sans font required by FFmpeg. Do not remove `worker/assets/sephloop-mark.png` or the font package.
- If watermark generation fails, the clean playback publication still completes. The separate download record is marked failed and the failure is logged; no unwatermarked file is presented as a download.

## Reusable sounds

- Each new upload with an audio track gets an Original sound MP3 stored under `sounds/<creator>/<video>/original.mp3` and a row in `public.sounds`.
- A video created with a selected sound stores its `sound_id`; the worker applies that audio during processing while preserving quieter source audio when present.
- The sound row stores its own `storage_account_id`, and the database trigger increments `use_count` for each reuse.
- Sound audio is served to signed-in clients through the `sound-library` Edge Function using short-lived B2 signed URLs.
- Original sound rows are retry-safe: a worker retry reuses the existing row and does not mix the source video with its own extracted sound twice.
