# SephLoop Android

A standalone short-video social platform built with Kotlin and Jetpack Compose, backed by Supabase and Backblaze B2.

## Architecture

- Android client: Kotlin + Jetpack Compose.
- Authentication and data: Supabase Auth + PostgreSQL with row-level security.
- Public backend endpoints: Supabase Edge Functions.
- Private video/object storage: Backblaze B2 (not Cloudflare R2).
- Video processing: a separate FFmpeg worker. Do not transcode in the Android app or Supabase Edge Functions.

## Supabase project

- Project: `sephloop`
- Region: `us-east-1`
- Database: PostgreSQL 17.
- Core schema: profiles, videos, follows, video_likes, comments, video_views, bookmarks, hashtags, video_hashtags.
- All public tables have row-level security enabled.
- New Auth users receive a private-profile row automatically through the auth bootstrap trigger.

Apply and track schema changes in `supabase/migrations/`. The hosted project is the current source of truth until local CLI workflows are established.

## Local configuration

Create an untracked `local.properties` file:

```properties
SUPABASE_URL=https://YOUR_PROJECT_ID.supabase.co
SUPABASE_ANON_KEY=YOUR_SUPABASE_PUBLISHABLE_OR_ANON_KEY
```

Only the public publishable/anon key belongs in the APK. Never add the Supabase service-role key, B2 application key, B2 secret, or video-processor secret to Android or Git.

## Upload lifecycle

1. Authenticate with Supabase Auth.
2. Request `create_upload` from the authenticated `video-upload` Edge Function.
3. PUT the source file to the returned short-lived Backblaze B2 presigned URL with the returned Content-Type.
4. Call `complete_upload`; the backend verifies the object and queues processing.
5. A separate FFmpeg worker creates an H.264/AAC MP4 and JPEG thumbnail, uploads both with server-generated URLs, and reports completion.
6. Read published videos through `video-feed`.

The app must never call the private `video-processing` worker endpoint or contain its shared secret. B2 credentials and signing operations stay server-side.

## Current implementation status

- [x] Supabase project connected and healthy.
- [x] Core social schema and row-level security policies created.
- [x] Auth-user profile bootstrap trigger and feed-oriented indexes added.
- [x] Android project scaffold and manual-only build workflow.
- [x] Android email/password sign-up, sign-in, session restoration and sign-out UI.
- [ ] Email-confirmation deep-link return flow and password reset.
- [ ] Profile editing and discovery.
- [x] Vertical swipe feed shell and Media3 playback component.
- [ ] Connect feed retrieval, cursor pagination and signed playback URLs to the deployed Edge Function contract.
- [ ] Likes, comments, follows, bookmarks and view tracking.
- [x] Device video picker, MIME/size/duration validation and upload review screen.
- [x] Containerized FFmpeg worker implementation for private B2 storage and Supabase processing queue.
- [ ] Connect the Android upload flow to the deployed signing/completion contract and deploy/configure the worker with production secrets.
- [ ] Moderation, reporting, notifications and release hardening.

GitHub Actions builds remain manual-only via `workflow_dispatch`; the workflow compiles both the Android app and the video worker.


## Android implementation progress

- [x] Supabase email/password sign-up and sign-in UI
- [x] Session restoration on app launch
- [x] Supabase PostgREST client installed
- [x] Authenticated profile retrieval
- [x] Public published-video feed query
- [x] Feed loading, empty, error, and retry states
- [x] Signed-in navigation opens the database-backed feed
- [ ] Video playback and signed media URL resolution
- [ ] Profile editing and creator pages
- [ ] Likes, comments, follows, and bookmarks
- [ ] Upload flow backed by the trusted Backblaze B2 upload service

The current feed displays video metadata only. Playback is not marked complete
until the Backblaze B2 delivery and media-player path is implemented.
