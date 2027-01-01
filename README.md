# SephLoop Android

A standalone short-video social platform built with Kotlin and Jetpack Compose, backed by Supabase and private Backblaze B2 object storage. **Backblaze B2 is the selected and implemented video-storage provider; Cloudflare R2 is not used by SephLoop.**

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
- Core tables: profiles, videos, follows, follow_requests, video_likes, comments, video_views, bookmarks, hashtags, video_hashtags and notifications.
- Public tables have row-level security enabled.
- New Auth users receive a profile row through the auth bootstrap trigger.

The original hosted baseline and subsequent incremental migrations are now tracked in `supabase/migrations/` and aligned with the hosted migration history.

## Android configuration

Create an untracked `local.properties` file in the repository root:

```properties
SUPABASE_URL=https://YOUR_PROJECT_ID.supabase.co
SUPABASE_ANON_KEY=YOUR_SUPABASE_PUBLISHABLE_OR_ANON_KEY
GIPHY_API_KEY=YOUR_GIPHY_BETA_API_KEY
```

Only the public publishable/anon key belongs in the APK. Never put the Supabase service-role key, B2 application key, B2 secret or worker secret in Android code or Git.

## Authentication redirect

The Android client uses Supabase PKCE authentication and the callback `sephloop://auth`.

Add `sephloop://auth` to Supabase Dashboard → Authentication → URL Configuration → Additional Redirect URLs. The password-reset request uses `sephloop://auth?type=recovery`; allow that callback as well if your redirect allowlist requires an exact URL match. The Android manifest and Supabase Auth client are configured for these callbacks. Email confirmation and password recovery links are handled by the app.

## Video upload and processing

The intended upload lifecycle is:

1. Authenticate with Supabase Auth.
2. Request a short-lived upload URL from the authenticated `video-upload-v2` Edge Function.
3. Upload the selected source video directly to private Backblaze B2 using the signed URL and required Content-Type.
4. Call the completion action; the backend verifies the object and queues processing.
5. The separate FFmpeg worker downloads the source, transcodes H.264/AAC MP4, creates a JPEG thumbnail, and writes the processed objects to B2.
6. Published videos are returned through the authenticated video-feed service with short-lived playback and thumbnail URLs.

The current Android app uses the deployed `video-upload-v2` and `video-feed` Edge Functions. The older `video-upload` function remains deployed for older app versions until they are no longer in use. Both use server-side B2 credentials to sign upload, playback and thumbnail URLs. The project owner has added the five B2 secrets to Supabase Edge Function Secrets; secret values are intentionally not readable through this repository. Real B2 signing and object operations still require an authenticated runtime smoke test. The Android app never receives B2 application credentials or the Supabase service-role key.

The Android video picker validates MP4, MOV and WebM files, a maximum source size of 500 MB and a maximum duration of 10 minutes. Upload signing, direct B2 transfer and completion are connected to the deployed function contract. Social interaction code is present but still needs live testing with authenticated accounts.

## FFmpeg worker

The worker lives in `worker/`. It claims queue jobs through the restricted `claim_video_processing_job()` RPC, reads the source from B2, transcodes it, writes processed MP4/JPEG objects and updates the video/job records.

See [worker/README.md](worker/README.md) for worker details and [docs/b2-worker-deployment.md](docs/b2-worker-deployment.md) for Render setup and checks. Worker secrets must be stored only in a trusted host's secret manager or a private local environment file. The processing queue and atomic claim/complete/fail RPCs are present in the hosted project. The FFmpeg worker must be Live on Render so it can process queued videos. Only one production worker is used. Cloudflare Workers is not the FFmpeg host.

## Current implementation status

### Implemented in source

- [x] Android Compose project and Supabase client.
- [x] Email/password account creation and sign-in UI.
- [x] Session restoration and sign-out.
- [x] PKCE deep-link handling for email confirmation and password recovery.
- [x] Password reset email request and new-password screen.
- [x] Authenticated profile retrieval.
- [x] Profile display-name, bio, HTTPS avatar URL and private-account settings.
- [x] Database-enforced creator privacy: public videos from private profiles are hidden from non-followers by video-table RLS.
- [x] Creator video library with owner-confirmed deletion and B2 source/processed-object cleanup.
- [x] Creator username search, trending-video discovery and public creator profile preview.
- [x] Trending discovery cards open an in-app secure-playback preview, with retry and direct creator-profile navigation.
- [x] Follow/unfollow actions on creator profiles, including private-account follow requests and owner approval/rejection.
- [x] Public published-video metadata query with loading, empty, error, retry and offset pagination.
- [x] Vertical swipe feed layout and Media3 player integration when a secure playback URL is available.
- [x] Like/unlike, threaded comment replies, bookmark toggles, notifications and idempotent view-event client operations.
- [x] Bottom navigation shell for Home, Discover, Create, Inbox and Profile.
- [x] Device video picker and source MIME/size/duration validation.
- [x] Upload review, local preview, caption editing, audience visibility selection, clip trimming and original-audio mute export.
- [x] Camera capture and gallery import route directly into the multi-clip timeline editor; timeline scrubbing now selects/seeks the corresponding clip and applies its preview speed.
- [x] Drawing strokes are committed when the user finishes a gesture, so they remain visible and are included in export.
- [x] Streaming direct-to-B2 presigned PUT client with byte progress and strict Content-Type.
- [x] Containerized FFmpeg worker, actual media probing, H.264/AAC conversion, JPEG thumbnails, output verification, claim heartbeats and expired-source cleanup.
- [x] Manual-only GitHub Actions workflow for Android compilation, worker TypeScript compilation, Docker image build and APK artifact upload.

### Still requiring backend integration or deployment

- [x] Personalized For You, Following, Friends and Trending feed requests, cursor pagination and signed playback URL retrieval.
- [x] Server-side For You ranking using viewer watch history, likes, comments, bookmarks, followed creators, language/country relevance, engagement, freshness, repeat-view penalty and creator diversity.
- [x] Android upload signing, direct B2 transfer progress and upload completion.
- [x] Owner-verified video deletion through the backend, including private B2 object cleanup.
- [x] Add the five B2 secrets to Supabase Edge Function Secrets (secret values remain private).
- [ ] Confirm the single Render worker is Live and complete an end-to-end upload-to-playback-and-download test.
- [x] Add social notification table, user-scoped RLS, and automatic follow/like/comment/reply event triggers.
- [x] Add SQL security regression assertions for public-table RLS, worker RPC privileges and notification boundaries.
- [ ] Run authenticated social integration tests with real test accounts.
- [x] Add creator avatar URL and private-account controls.
- [ ] Add avatar file upload, creator analytics and paginated creator video grids.
- [x] Add notification inbox with unread state and mark-read actions.
- [ ] Add moderation, reporting, block/mute and realtime notification delivery.
- [ ] Complete full-device interaction and media-export testing for Home, Discover, Create Studio, Timeline Editor, Creator Profile and Inbox; source presence alone is not release verification.
- [ ] Complete a successful Android build and worker image build.
- [ ] Configure B2/worker secrets and complete the end-to-end smoke test.
- [ ] Complete release signing, moderation and production hardening.

## Build

The GitHub Actions workflow is manual-only (`workflow_dispatch`). Start **Android and worker build** from the repository's Actions tab when you explicitly want to compile both components.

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
- [x] Containerized FFmpeg worker implementation and Render deployment setup.
- [x] Safe worker environment template and deployment instructions.
- [x] Add B2 bucket credentials to Supabase Edge Function Secrets.
- [ ] Confirm the FFmpeg worker's private environment is set in Render.
- [ ] Verify the Render worker processes a real upload through playback and watermarked download.

See [B2 and worker deployment](docs/b2-worker-deployment.md). Production credentials are intentionally not stored in this repository.


### Account privacy

The `is_private` profile setting is enforced by the `videos` table's row-level security policy. A private creator's videos are visible to that creator and existing followers, even if an individual video is marked public. Following a private account creates a pending request. The creator can accept or decline requests from their own Profile screen; acceptance creates the follow relationship in the database, while rejection leaves the requester unfollowed. Direct follow inserts are restricted to public accounts.

### Playback and engagement reliability

- [x] Refresh expired/failed 15-minute B2 playback URLs through the authenticated upload Edge Function.
- [x] Count at most one authenticated view per video per UTC day through a server-side RPC.
- [x] Keep comment counters accurate when comments are soft-deleted or restored.


- [x] Refresh signed B2 playback URLs when a feed URL expires or playback fails.
- [x] Reject and delete B2 uploads whose actual size or MIME type fails server verification.
- [x] Retry cleanup of abandoned expired source uploads from the worker.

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
