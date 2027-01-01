# Backblaze B2 and video pipeline setup

## Private B2 bucket

1. Create a private Backblaze B2 bucket for SephLoop.
2. Create an application key restricted to that bucket.
3. Give the key the read, write, list and delete access needed for upload,
   processing, playback and cleanup.
4. Keep all B2 keys out of Android code, BuildConfig and GitHub.

## Supabase secrets

The Supabase Edge Functions use these server-side values:

- B2_ENDPOINT
- B2_REGION
- B2_BUCKET
- B2_KEY_ID
- B2_APPLICATION_KEY

Keep them in Supabase's secret settings. The Android app must never receive
these keys.

## One Render video worker

SephLoop uses one production worker: sephloop-video-worker on Render.

The service is described in render.yaml and builds from worker/Dockerfile.
The repository config sets auto-deploy from main; confirm Render has synced it.
The service must stay online so it can process videos after the app uploads them.

Set these values in the Render service's environment settings:

- SUPABASE_URL
- SUPABASE_SERVICE_ROLE_KEY
- B2_ENDPOINT
- B2_REGION
- B2_BUCKET
- B2_KEY_ID
- B2_APPLICATION_KEY

Optional: POLL_INTERVAL_MS (default 5000).

The service is set to deploy from main. Do not run another copy with Docker
Compose or from a personal computer while the Render worker is running.

## Check an upload

After uploading a test video:

1. Check that the Render service is Live.
2. Check its logs for the video worker start message.
3. Check that the matching database job moves from pending to processing.
4. Check that the video becomes published.
5. Check that playback and the watermarked download both work.

If the job stays pending, check the Render worker before uploading another test
video.

## Cloudflare

The separate sephloop-api Cloudflare Worker is not part of this system. It
does not upload, process, store or download videos. Do not put Supabase or B2
secrets there.
