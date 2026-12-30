# Backblaze B2 and video pipeline setup

## Configure the private B2 bucket

1. Create a dedicated **private** bucket in Backblaze B2.
2. Create an application key restricted to that bucket. Give it the read, write and delete capabilities required for upload, processing, verification and cleanup; do not use a master key.
3. Record the bucket's S3 endpoint and region exactly as shown in the B2 bucket details.
4. Never place B2 keys in Android `local.properties`, BuildConfig, the APK, or public GitHub files.

## Supabase Edge Function secrets

In the Supabase dashboard, open **Project Settings → Edge Functions → Secrets** (or Functions → Secrets) and add:

- `B2_ENDPOINT` — for example `https://s3.<region>.backblazeb2.com`
- `B2_REGION` — the bucket's exact B2 region
- `B2_BUCKET` — the private bucket name
- `B2_KEY_ID` — restricted B2 application key ID
- `B2_APPLICATION_KEY` — restricted B2 application key

The video-upload and video-feed functions read these secrets at runtime. Supabase's built-in `SUPABASE_URL`, `SUPABASE_ANON_KEY` and `SUPABASE_SERVICE_ROLE_KEY` values are provided by the platform. Do not replace them with Android-side credentials.

## Run the FFmpeg worker without a paid hosting subscription

The FFmpeg worker is a persistent Docker process. Cloudflare Workers Free is not a substitute: it has a 10 ms CPU limit per request and is designed for lightweight request handling, not FFmpeg transcoding.

For development and testing, run the worker on a computer you control that has Docker installed. The computer must remain online while processing jobs.

1. Copy `worker/.env.example` to `worker/.env`.
2. Fill in the Supabase project URL, the server-only Supabase service-role key, and the five B2 settings.
3. Keep `worker/.env` private; it is ignored by Git.
4. From the repository root, run `docker compose up -d --build`.
5. Inspect logs with `docker compose logs -f sephloop-video-worker`.
6. Stop it with `docker compose down` when finished.

Do not paste the service-role key or B2 application key into chat, Android code, GitHub, or the Cloudflare Worker. A local computer is suitable for development and controlled testing, but is not an always-on production service if it is switched off or loses connectivity.

The Cloudflare Worker created in the dashboard currently serves its default Hello World response. It is not connected to the Android app, B2, or the FFmpeg queue. Keep it optional; it does not need secrets or KV for the current architecture.

## End-to-end storage smoke test

Use a dedicated test account and a small MP4 clip (preferably 5–15 seconds). From a trusted local machine with Deno installed, set these environment variables without committing them:

- `SUPABASE_URL`
- `SUPABASE_ANON_KEY`
- `SUPABASE_TEST_EMAIL`
- `SUPABASE_TEST_PASSWORD`
- `VIDEO_FILE`
- `VIDEO_DURATION_SECONDS`
- Optional `VIDEO_MIME_TYPE` (defaults to `video/mp4`)

Run:

```sh
deno run --allow-env --allow-read --allow-net supabase/tests/storage_smoke_test.ts
```

The script signs in as the test account, requests a short-lived upload URL, uploads directly to B2, completes the upload, waits for the FFmpeg worker, checks the published feed record, requests signed playback and thumbnail URLs, and fetches a small byte range from each object.

A successful run prints `"result": "PASS"`. If it fails:
- `storage_not_configured`: check Supabase Edge Function secrets.
- upload signing / B2 PUT failure: check the B2 endpoint, region, bucket, key capabilities and Content-Type.
- processing timeout or failed status: check the Docker worker logs and the Supabase processing queue.
- playback denied: verify the test video is public and published.

The smoke test deletes its test video and all three B2 objects after verifying upload, processing, playback and thumbnail delivery.
