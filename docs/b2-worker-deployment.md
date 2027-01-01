# Backblaze B2 and video worker

SephLoop stores private video files in Backblaze B2. The Android app never
receives B2 keys. It receives short-lived upload and download links from
Supabase.

## Backblaze setup

1. Use a private bucket for SephLoop videos.
2. Create an application key limited to that bucket.
3. Give it the read, write, list and delete access needed by the worker.
4. Keep the bucket private.
5. Never put B2 keys in Android code or GitHub.

## One production worker

SephLoop uses one production video worker: sephloop-video-worker on Render.

The worker is built from worker/Dockerfile. The Render setup is in render.yaml.
The repository config now sets auto-deploy from main. Confirm that the Render service has synced this setting in its dashboard.

Do not start a second worker with Docker Compose or on a personal computer while
the Render worker is running. The old root docker-compose.yml route has been
removed.

## Render secrets

Open the sephloop-video-worker service in Render and set these values in its
environment settings:

- SUPABASE_URL
- SUPABASE_SERVICE_ROLE_KEY
- B2_ENDPOINT
- B2_REGION
- B2_BUCKET
- B2_KEY_ID
- B2_APPLICATION_KEY

Optional:

- POLL_INTERVAL_MS (default: 5000)
- WATERMARK_FONT_PATH (only needed if the normal font location is different)

Never commit these values or send them in chat.

## Check that it is working

1. In Render, check that sephloop-video-worker is Live.
2. Open its logs. It should say that the SephLoop video worker has started.
3. Upload a test video from the app.
4. In Supabase, check that its processing job moves from pending to
   processing, then completed.
5. Check that the video becomes published and has a ready download asset.

If a job stays pending, the worker is not claiming jobs. Check the Render
service state, its secrets and its logs before testing another upload.

## Security

The Supabase service-role key and B2 application key belong only in Render's
secret settings. They must never be placed in the Android app, public Edge
Functions, GitHub source or the Cloudflare Worker.

Cloudflare's separate sephloop-api Worker is not part of video upload,
storage, processing or download.
