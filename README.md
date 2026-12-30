# SephLoop Android

Standalone short-video social app built with Kotlin and Jetpack Compose.

## Architecture
- Android client: Kotlin + Jetpack Compose.
- Backend: Supabase Auth, PostgreSQL and Edge Functions.
- Private object storage: Backblaze B2.
- Video processing: separate FFmpeg worker. Do not transcode in the Android app or Supabase Edge Functions.

## Local configuration
Create an untracked `local.properties` file:
```properties
SUPABASE_URL=https://YOUR_PROJECT_ID.supabase.co
SUPABASE_ANON_KEY=YOUR_SUPABASE_ANON_KEY
```
Only the public anon/publishable key belongs in the APK. Never add the service-role key, B2 application key, or video processor secret to Android.

## Upload lifecycle
1. Authenticate with Supabase Auth.
2. Request `create_upload` from the authenticated `video-upload` Edge Function.
3. PUT the source file to the returned short-lived B2 presigned URL with the returned Content-Type.
4. Call `complete_upload`; the backend verifies the object and queues processing.
5. A separate FFmpeg worker creates an H.264/AAC MP4 and JPEG thumbnail, uploads both with server-generated URLs, and reports completion.
6. Read published videos through `video-feed`.

The app must never call the private `video-processing` worker endpoint or contain its shared secret.

## Status
The repository was empty when connected. This initial commit establishes the Android scaffold. Authentication, feed playback, upload UI, and worker deployment remain to be implemented and tested against the live Supabase project.
