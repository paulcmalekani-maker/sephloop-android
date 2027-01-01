# Backblaze B2 and worker deployment

SephLoop stores source uploads and processed media in a **private** Backblaze B2
bucket. The Android application never receives B2 credentials.

## B2 bucket and application key

1. Create a dedicated private bucket for SephLoop media.
2. Create an S3-compatible application key restricted to that bucket.
3. Give the key only the read/write capabilities needed for object upload,
   download, and verification. Do not use the account master key.
4. Copy the bucket's S3 endpoint region and application-key values into a
   trusted secret manager. The endpoint format is
   `https://s3.<region>.backblazeb2.com`.
5. Keep the bucket private. Access is granted through short-lived signed URLs.

## Supabase Edge Function secrets

Set these production secrets in Supabase Dashboard → Edge Functions → Secrets:

- `B2_ENDPOINT`
- `B2_REGION`
- `B2_BUCKET`
- `B2_KEY_ID`
- `B2_APPLICATION_KEY`

The deployed `video-upload` and `video-feed` functions read these values
server-side. Do not add them to `local.properties`, Android BuildConfig, or Git.

## Persistent worker host

The worker is a continuously running process, not a request/response web
service. Deploy the repository's `worker/Dockerfile` as a persistent Docker
worker on a host that supports long-running containers and restart-on-failure.

Required worker environment values:

- `SUPABASE_URL`
- `SUPABASE_SERVICE_ROLE_KEY`
- `B2_ENDPOINT`
- `B2_REGION`
- `B2_BUCKET`
- `B2_KEY_ID`
- `B2_APPLICATION_KEY`

Optional: `POLL_INTERVAL_MS` (defaults to 5000).

The worker resolves the watermark font automatically: DejaVu Sans Bold in the
Linux container, or Arial Bold on a direct Windows host. Set the optional
`WATERMARK_FONT_PATH` only if the font is installed at a different location.

The root `docker-compose.yml` defines a restartable worker service. To run it
on a Docker host:

1. Copy `worker/.env.example` to `worker/.env`.
2. Replace every placeholder with real values.
3. Keep `worker/.env` private; it is ignored by Git.
4. Run `docker compose up -d --build`.
5. Inspect logs with `docker compose logs -f sephloop-video-worker`.

Never commit the populated `.env` file or paste private keys into source code.
The GitHub Actions build compiles the Android app and worker but does not deploy
a persistent worker or inject production secrets.

## Current deployment boundary

The Supabase processing schema and authenticated signing functions are already
deployed. The worker container definition is committed. The production B2
bucket credentials and worker-host account must be supplied/configured by the
project owner before real media can be uploaded, transcoded, and played end to
end. No credentials are stored in this repository.
