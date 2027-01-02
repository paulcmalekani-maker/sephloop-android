# SephLoop Android

A short-video and photo social app built with Kotlin, Jetpack Compose, Supabase and private Backblaze B2 object storage. SephLoop is separate from SephChat.

## Architecture

- Android client: Kotlin, Jetpack Compose and AndroidX Media3.
- Authentication and data: Supabase Auth, PostgreSQL and row-level security.
- Backend: Supabase Edge Functions.
- Original media storage: private Backblaze B2 through its S3-compatible API.
- FFmpeg processing is handled by the separate `sephloop-ffmpeg-worker` repository. Supabase now has the processing queue, retry, completion and branded-download functions. The Railway worker is not yet connected, so live processing is not enabled yet.

## Publishing: original media posts

Each post contains exactly one original media file:

- One video: MP4, MOV or WebM; maximum 500 MB and 10 minutes.
- One photo: JPEG, PNG or WebP; maximum 50 MB.
- An optional caption and audience visibility (public, followers or private).
- The Android app uploads the original media unchanged. Server-side FFmpeg creates playback versions and a separate branded download; it does not alter the stored original.

The Android app uploads the selected file directly to private B2 using a short-lived signed URL. The original is never overwritten. Photos can publish after verification. Videos are intended to remain in processing until the server creates the playback renditions, thumbnail (when needed) and separate branded download. The updated upload coordinator is now deployed. New videos enter processing and wait for the Railway worker; because the worker is not connected yet, new video posts may remain in processing. Photo posts continue to publish normally.

Posts remain in the existing public.videos table so likes, comments, views, bookmarks, sharing, visibility policies and creator galleries continue to use the existing social model. The media_type column distinguishes video and image. Photos and videos appear in the main feed and the creator's Posts gallery.

The current main-branch source uses `video-upload-v2` to create a processing job after a video upload is verified. Supabase has the job queue, retry controls, storage reservation, output verification and atomic completion/failure functions. The separate `video-processing` Edge Function is deployed. The Railway worker still needs to be connected and given its environment variables. The updated `video-upload-v2` function and the `video-processing` coordinator are already deployed.

When enabled, the worker will create 360p/540p/720p playback renditions (without enlarging smaller sources), a thumbnail when no custom cover was supplied, and a separate original-resolution branded MP4. The branded copy has the small moving logo/name/creator watermark and a three-second black ending card. The original remains clean and unchanged. Existing published videos keep their current playback references.

## Supabase project

- Project: sephloop (kxodccihnrpokxncoifl)
- URL: https://kxodccihnrpokxncoifl.supabase.co
- Region: us-east-1
- Database: PostgreSQL 17.
- Core social tables include profiles, videos, follows, follow requests, likes, comments, views, bookmarks, hashtags and notifications.
- Public tables use row-level security.
- New Auth users receive a profile row through the Auth bootstrap trigger.

Database changes are tracked in supabase/migrations/ and applied to the hosted project.

## Android configuration

Create an untracked local.properties file in the repository root:

    SUPABASE_URL=https://YOUR_PROJECT_ID.supabase.co
    SUPABASE_ANON_KEY=YOUR_SUPABASE_PUBLISHABLE_OR_ANON_KEY
    GIPHY_API_KEY=YOUR_GIPHY_BETA_API_KEY

Only the public publishable/anon key belongs in the APK. Never put the Supabase service-role key or B2 credentials in Android code or Git.

## B2 server configuration

The Supabase Edge Functions use these server-side secrets:

- B2_ENDPOINT
- B2_REGION
- B2_BUCKET
- B2_KEY_ID
- B2_APPLICATION_KEY

Keep them in Supabase Edge Function Secrets. The Android app receives only short-lived signed upload, playback and download URLs. It never receives B2 application credentials or the Supabase service-role key.

See docs/storage-setup.md and docs/multi-account-b2-storage.md. Additional B2 accounts remain disabled until the provider arrangement and account reconciliation are confirmed.

## Authentication redirect

The Android client uses Supabase PKCE authentication and the callback sephloop://auth.

Add sephloop://auth to Supabase Dashboard → Authentication → URL Configuration → Additional Redirect URLs. The password-reset request uses sephloop://auth?type=recovery; allow that callback as well if your redirect allowlist requires an exact URL match.

## Feed and creator profiles

The video-feed Edge Function returns signed media URLs and creator metadata for For You, Following, Friends, Trending, Profile and Saved modes. Once the worker pipeline is enabled, new videos use the processed playback rendition; existing videos remain compatible with their current media references. New photo posts and video posts use the same social interactions and privacy checks.

Creator profile galleries show published posts. A post is visible only when its audience and creator privacy rules permit access.

## Build

The GitHub Actions workflow remains manual-only (workflow_dispatch). It builds the Android debug APK and type-checks the active Supabase Edge Functions. The separate worker repository runs its JavaScript syntax check during its Docker build.

For a local Android debug build, use JDK 17, Gradle 8.13 and Android SDK 36:

    gradle :app:assembleDebug

The Android build has not yet been run against the latest changes. Run the manual workflow or a local Gradle build before release.

## Deployment note

The FFmpeg worker source and Dockerfile live in the separate `sephloop-ffmpeg-worker` repository. The Supabase processing migrations and Edge Functions are installed. The worker has not yet been deployed or connected to Railway, and no live end-to-end processing test has been completed.

## Current implementation status

- [x] Original single-video post uploads.
- [x] Original single-photo post uploads.
- [x] Direct B2 transfer with signed URLs and object verification.
- [x] Photo publication after upload verification.
- [x] Enable delayed video publication after FFmpeg outputs are verified.
- [ ] Use processed playback renditions and branded downloads for new videos.
- [x] Original-photo display and downloads.
- [x] Feed and creator-gallery support for both media types.
- [x] Existing likes, comments, views, bookmarks, sharing and audience visibility.
- [x] FFmpeg processing queue, storage reservation and branded-download asset tracking installed in Supabase.
- [x] Authenticated processing coordinator Edge Function deployed.
- [x] Separate FFmpeg worker repository created with Docker deployment and build-time syntax checks.
- [ ] Connect the Railway worker and configure its shared secret and public URL.
- [x] Manual-only GitHub Actions workflow retained.
- [ ] Build and test the Android app on a real device.
- [ ] Run end-to-end photo and video upload, feed, profile, interaction and download tests with authenticated accounts.
- [ ] Connect the FFmpeg worker repository to Railway and configure the matching worker secrets.
- [ ] Complete release signing, moderation and production hardening.

## Inbox and direct messages

The Inbox combines the social activity feed, creator story strip, private direct conversations and group messaging.

- Messages: search existing conversations, start a conversation by searching creator usernames, see latest messages and unread counts, and pin, mute, hide/delete conversations.
- Message requests: a non-mutual contact starts a request with one introductory text message; the recipient can accept, delete, or report it. Mutual follows start an accepted conversation.
- Chat: send text messages, mark incoming messages read, and long-press your own sent message to delete it.
- Stories: shows active stories from the signed-in user's account and followed creators, with image and video playback.
- Activity: filters existing follow, like, comment, and reply notifications and supports marking items read.

The earlier text-only scope note above is superseded by the expanded Inbox implementation below.

## Inbox: messaging and moderation

The Inbox includes one-to-one conversations, private group chats (up to 50 members), message requests, activity filters, stories, pinned/muted/hidden conversation settings and a moderator-only direct-message report queue.

- Text messages update conversation previews and unread state.
- Group creation uses explicit group membership and RLS; removed members lose access to group messages and private attachments.
- Private message media uses a non-public `dm-media` Storage bucket. Images, animated GIF files, videos and audio files are limited to 50 MB and signed read URLs expire after one hour.
- Voice notes are recorded on-device as AAC/M4A and uploaded as private audio attachments.
- A curated in-chat sticker tray sends a fixed set of emoji stickers.
- Supabase Realtime listens for new message rows while a conversation is open. The Inbox also has a manual refresh control.
- Reports are reviewed in the Moderation tab only for users whose trusted Supabase Auth `app_metadata.role` is `moderator` or `admin`. Never grant this role through user-editable metadata.

### Inbox deployment requirements and remaining limits

- Direct-message Edge Function `direct-messages` is deployed with JWT verification enabled.
- The additive Inbox schema is tracked in `supabase/migrations/20261230220000_direct_messages_and_inbox.sql`.
- FCM is integrated as the push provider and is available at no cost on Firebase's Spark plan. The Android app conditionally applies the Google Services plugin when `app/google-services.json` exists, requests Android notification permission, registers device tokens against the authenticated Supabase user and handles incoming notifications. The `direct-messages` Edge Function sends FCM HTTP v1 pushes when `FCM_SERVICE_ACCOUNT_JSON` is configured in Supabase Edge Function Secrets. Register Android package `com.sephloop.app` in Firebase, download `google-services.json` into `app/` (it contains app/project identifiers, not your server credentials, and can be committed so GitHub builds also enable FCM), enable the Firebase Cloud Messaging API, and add a service-account JSON credential as the Supabase secret `FCM_SERVICE_ACCOUNT_JSON`. The service account needs permission to send FCM messages. Never put service-account credentials in the APK or Git. End-to-end delivery still requires the real Firebase project config and a device test.
- Group creation, group-name editing, member listing, adding/removing members, leaving groups and private group avatars are implemented.
- GIPHY search/trending and GIF sending are integrated. A valid GIPHY beta API key must be configured locally; API rate limits and GIPHY attribution rules apply.
- Video and audio attachments now use in-app Media3 playback controls; actual playback still depends on the signed media URL and device codecs.
- Realtime message updates are active while a conversation is open. Background FCM delivery is implemented in source but cannot be verified until the Firebase project config and Supabase FCM service-account secret are supplied.
- Moderator access must be assigned through trusted Auth app metadata in the Supabase Dashboard. The report queue currently covers direct-message reports only.


## LIVE streaming (LiveKit)

SephLoop uses the self-hosted, open-source LiveKit Server Community Edition (not LiveKit Cloud), the LiveKit Android SDK, and the authenticated Supabase `live-streams` Edge Function. See [`deploy/livekit/README.md`](deploy/livekit/README.md) for the VPS, DNS, TLS and firewall deployment steps.

### Supabase Edge Function secrets

Configure these secrets in the Supabase project before testing LIVE:

- `LIVEKIT_URL`: your LiveKit server WebSocket URL (must begin with `wss://`).
- `LIVEKIT_API_KEY`: the LiveKit project API key.
- `LIVEKIT_API_SECRET`: the matching LiveKit API secret.

Keep all three values in Supabase Edge Function Secrets. Never place the API secret in `local.properties`, Android BuildConfig, the APK, or GitHub source.

### Initial LIVE workflow

- Discover lists currently active streams.
- A signed-in creator can create a stream and receive a host token.
- Hosts can publish camera and microphone tracks.
- Viewers receive a token with publishing disabled and can subscribe to the host.
- Hosts can end their stream; viewers can leave.
- Access tokens are short-lived (10 minutes). The app requests a fresh token when joining a stream.

The LIVE foundation currently provides host video/audio and viewer playback. Chat, moderation tools, guest co-hosts, recording/egress, reconnect UX, push invitations and background host service remain follow-up work. Validate the SDK build and test with two real Android accounts before treating LIVE as production-ready.
