# SephLoop Android

A standalone short-video social platform built with Kotlin and Jetpack Compose, backed by Supabase and private Backblaze B2 object storage.

## Architecture

- Android client: Kotlin, Jetpack Compose and AndroidX Media3.
- Authentication and data: Supabase Auth, PostgreSQL and row-level security.
- Public backend endpoints: Supabase Edge Functions.
- Video storage: private Backblaze B2 using its S3-compatible API.
- Video processing: a separate containerized FFmpeg worker.

SephLoop is a separate product and repository from SephChat.

## Supabase project

- Project: `sephloop` (`kxodccihnrpokxncoifl`)
- URL: `https://kxodccihnrpokxncoifl.supabase.co`
- Region: `us-east-1`
- Database: PostgreSQL 17.
- Core tables: profiles, videos, follows, video_likes, comments, video_views, video_bookmarks, hashtags and video_hashtags.
- Public tables have row-level security enabled.
- New Auth users receive a profile row through the auth bootstrap trigger.

The hosted Supabase project remains the backend source of truth until a complete baseline migration can be exported and reconciled with the incremental migration history.

## Android configuration

Create an untracked `local.properties` file in the repository root:

```properties
SUPABASE_URL=https://YOUR_PROJECT_ID.supabase.co
SUPABASE_ANON_KEY=YOUR_SUPABASE_PUBLISHABLE_OR_ANON_KEY
```

Only the public publishable/anon key belongs in the APK. Never put the Supabase service-role key, B2 application key, B2 secret or worker secret in Android code or Git.

## Authentication redirect

The Android client uses Supabase PKCE authentication and the callback `sephloop://auth`.

Add `sephloop://auth` to Supabase Dashboard → Authentication → URL Configuration → Additional Redirect URLs. The password-reset request uses `sephloop://auth?type=recovery`; allow that callback as well if your redirect allowlist requires an exact URL match. The Android manifest and Supabase Auth client are configured for these callbacks. Email confirmation and password recovery links are handled by the app.

## Video upload and processing

The intended upload lifecycle is:

1. Authenticate with Supabase Auth.
2. Request a short-lived upload URL from the authenticated `video-upload` Edge Function.
3. Upload the selected source video directly to private Backblaze B2 using the signed URL and required Content-Type.
4. Call the completion action; the backend verifies the object and queues processing.
5. The separate FFmpeg worker downloads the source, transcodes H.264/AAC MP4, creates a JPEG thumbnail, and writes the processed objects to B2.
6. Published videos are returned through the authenticated video-feed service with short-lived playback and thumbnail URLs.

The authenticated `video-upload` and `video-feed` Edge Functions are deployed. They use the server-side B2 credentials to sign upload, playback and thumbnail URLs. The Android app never receives B2 application credentials or the Supabase service-role key.

The Android video picker validates MP4, MOV and WebM files, a maximum source size of 500 MB and a maximum duration of 10 minutes. Upload signing, direct B2 transfer and completion are connected to the deployed function contract. Social interaction code is present but still needs live testing with authenticated accounts.

## FFmpeg worker

The worker lives in `worker/`. It claims queue jobs through the restricted `claim_video_processing_job()` RPC, reads the source from B2, transcodes it, writes processed MP4/JPEG objects and updates the video/job records.

See [worker/README.md](worker/README.md) for environment variables, local execution and Docker deployment. Worker secrets must be stored only in the worker host's secret manager. Apply the tracked atomic processing migration before deploying the worker; it is committed in this repository but has not been applied to the hosted project from this session.

## Current implementation status

### Implemented in source

- [x] Android Compose project and Supabase client.
- [x] Email/password account creation and sign-in UI.
- [x] Session restoration and sign-out.
- [x] PKCE deep-link handling for email confirmation and password recovery.
- [x] Password reset email request and new-password screen.
- [x] Authenticated profile retrieval.
- [x] Profile display-name and bio editing.
- [x] Creator username search and public creator profile preview.
- [x] Follow/unfollow actions on creator profiles.
- [x] Public published-video metadata query with loading, empty, error, retry and offset pagination.
- [x] Vertical swipe feed layout and Media3 player integration when a secure playback URL is available.
- [x] Like/unlike, comment posting/listing, bookmark toggles and view-event client operations.
- [x] Bottom navigation shell for Home, Discover, Create, Inbox and Profile.
- [x] Device video picker and source MIME/size/duration validation.
- [x] Upload review, local preview, caption editing and audience visibility selection.
- [x] Streaming direct-to-B2 presigned PUT client with byte progress and strict Content-Type.
- [x] Containerized FFmpeg worker source, Dockerfile, output verification and claim heartbeats.
- [x] Manual-only GitHub Actions workflow for Android and worker compilation.

### Still requiring backend integration or deployment

- [x] Personalized For You, Following, Friends and Trending feed requests, cursor pagination and signed playback URL retrieval.
- [x] Android upload signing, direct B2 transfer progress and upload completion.
- [ ] Configure B2 secrets and deploy the FFmpeg worker to a persistent worker host.
- [ ] Live verification of social interaction RLS policies and server-side count aggregation.
- [ ] Creator profile pagination, avatar upload and richer creator analytics.
- [ ] Inbox, notifications, moderation, reporting and safety controls.
- [ ] Full integration testing, release signing and production hardening.

## Build

The GitHub Actions workflow is intentionally manual-only. Run **Android and worker build** from the repository's Actions tab to compile both components.

For a local Android debug build, use Android Studio or Gradle 8.13 with JDK 17 and Android SDK 36:

```bash
gradle :app:assembleDebug
```

For the worker:

```bash
cd worker
npm install
npm run build
```


### B2 and worker deployment

- [x] Private B2 storage architecture and server-side signed URL flow.
- [x] Worker Docker image and restartable Docker Compose service definition.
- [x] Safe worker environment template and deployment instructions.
- [ ] Add real B2 bucket credentials to Supabase Edge Function secrets and the worker host.
- [ ] Deploy the worker container to a persistent host and verify a real upload-to-playback cycle.

See [B2 and worker deployment](docs/b2-worker-deployment.md). Production
credentials are intentionally not stored in this repository.


### Playback and engagement reliability

- [x] Refresh expired/failed 15-minute B2 playback URLs through the authenticated upload Edge Function.
- [x] Count at most one authenticated view per video per UTC day through a server-side RPC.
- [x] Keep comment counters accurate when comments are soft-deleted or restored.


- [x] Refresh signed B2 playback URLs when a feed URL expires or playback fails.
- [x] Reject and delete B2 uploads whose actual size or MIME type fails server verification.
- [x] Retry cleanup of abandoned expired source uploads from the worker.
