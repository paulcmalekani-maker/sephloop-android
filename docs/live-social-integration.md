# Live social integration

The integration branch extends the canonical `live_streams` and `live_stream_participants` model. It does not introduce the older branch's separate `live_sessions` model.

## Included in this integration

- Public, followers-only and private stream visibility, with discovery filtering and server-side join authorization. A shared private-stream link lets a non-member request access without viewing the room; the host must approve before the viewer can join.
- Guest-seat requests, host approval/decline/removal and a concurrency-safe guest capacity check. Shared private invite links let non-members request access without viewing the room. Approvals are rejected once a stream has ended, and a guest leaving releases their approved seat.
- Approved guests receive LiveKit publishing tokens; viewers remain receive-only. Hosts and moderators can mute approved guests.
- Authenticated live comments with configurable slow mode, delivered through private Supabase Realtime Broadcast channels with per-stream authorization. New comments, reactions and symbolic gifts are broadcast to active viewers in real time.
- Emoji reactions and symbolic gift events. Gifts are non-monetary and do not represent cash, redeemable value or a creator balance.
- Host/moderator support for guest request review, comment hiding, ban/unban, moderator roster management and moderator removal.
- Live reports and durable notification event records for followed creators, guest requests, guest approvals and moderator additions.
- Firebase Cloud Messaging delivery for creator-live, guest-request, guest-approved/rejected/removed and moderator-added events, reusing the existing `FCM_SERVICE_ACCOUNT_JSON` and `device_push_tokens` setup. Invalid/unregistered device tokens are cleaned up. Push delivery is best-effort; the database notification event remains the durable record.
- Live activity notifications in the existing Inbox → Activity screen, with LIVE filtering and read/mark-all-read controls.
- Per-user LIVE push preferences for creator-live, guest requests/approvals, moderator appointments, replay-ready, reminders, mentions and scheduled-stream categories. Push delivery respects the user's global and per-category switches. Reminder, mention and scheduled-stream preferences are prepared, but those event producers are not all implemented.
- Host-opt-in LiveKit Egress replay recording routed through the existing B2 capacity allocator, with storage inventory finalization and short-lived signed playback URLs.
- In-room replay controls, a creator replay library, replay-ready notifications and ended-stream replay deep links.
- Replay-library recovery controls for recordings still processing or whose Egress job remains active. The library can stop an active recording and retry replay synchronization.
- Stale-stream cleanup marks abandoned participants as left and attempts to stop associated replay Egress jobs when a LIVE discovery request detects an expired heartbeat.
- Android live chat, reaction controls, guest-seat request and host approval controls, host comment hiding and bans, moderator assignment, slow-mode settings, symbolic gifts and live reporting.
- `sephloop://live/{stream-id}` deep links that open the requested stream after the signed-in session is ready.

## Explicitly out of scope for the current release

SephLoop will not process real-money transactions in this release. The following are intentionally excluded:

- Paid coin purchases or top-ups.
- Real-money wallets, stored monetary balances or cash-equivalent coin balances.
- Cash-valued gifts, creator earnings, revenue shares or creator withdrawals.
- MTN Mobile Money, Airtel Money, card, bank or other payment-provider integrations.
- Payment webhooks, settlement, refunds, chargebacks or payout processing.

Symbolic gifts and engagement events may remain, but they must not imply that users have paid, earned, own, or can redeem money. No payment provider, payment credentials or payout rails are required for this release. Monetisation can be reconsidered as a separate, explicitly approved future project.

## Security model

- Android calls authenticated Supabase Edge Functions.
- `live-social`, `live-streams` and `live-replays` verify the caller with `auth.getUser()` before using the service-role client.
- Social tables have RLS enabled and no direct `anon` or `authenticated` table privileges. Reads and writes go through authenticated Edge Functions.
- The guest-seat approval RPC is executable only by `service_role`; it serializes approvals with a transaction advisory lock, enforces the configured seat limit and verifies that the stream is still live.
- LiveKit tokens are issued only by `live-streams`. Viewer tokens cannot publish. Approved, unmuted guest tokens can publish. Muting, removing or banning a guest first revokes their active participant publishing permission and disconnects them; join-token TTL is 10 minutes. LiveKit Cloud revokes the old token when participant permissions change; on self-hosted LiveKit, an already-issued token can remain usable until its short TTL expires, while the application refuses to mint a new token for a banned or removed guest.
- Replay Egress API calls use a server-side token with the `roomRecord` grant. B2 credentials remain server-side. Replay capacity reservations last six hours; LiveKit Cloud file Egress has a three-hour limit, and `EGRESS_LIMIT_REACHED` is treated as a completed recording whose B2 object must still be verified. Signed playback URLs last six hours so long replays can play without expiring mid-session.
- The Realtime migration authorizes private LIVE Broadcast subscriptions through `realtime.messages` RLS. Before enabling this feature, disable **Allow public access** in the Supabase Dashboard under Realtime settings; private-channel authorization is not enforced while public access is allowed.

## Migration and deployment order

The replay migration depends on the multi-account B2 storage foundation migration already present on `main`:

1. `20261231090000_multi_account_b2_storage_foundation.sql`
2. `20261231130000_live_social_foundation.sql`
3. `20261231140000_live_replays.sql`
4. `20261231150000_live_notification_preferences.sql`
5. `20261231160000_live_chat_realtime_broadcast.sql`

Apply the migrations in timestamp order before deploying the updated Edge Functions. The B2 foundation and all four LIVE migrations are currently absent from the production project's migration history; they have not been applied. Do not deploy the replay function before the B2 tables and allocator RPCs exist.

Required existing secrets/configuration include the LiveKit URL, API key and API secret; the existing B2 primary account credentials and bucket configuration; and `FCM_SERVICE_ACCOUNT_JSON` for push delivery. Secondary B2 accounts are not required for this release.

## Validation status

Static review has identified and corrected replay synchronization control flow, replay recovery and upload grace handling, stale-stream Egress cleanup, guest seat release, moderation permission revocation, per-actor notification deduplication, latest-comment pagination, real-time reaction/gift delivery, Realtime collector startup ordering, and notification preference map typing.

The integration has **not yet passed automated validation**. Basic delimiter/structure checks passed for the modified Kotlin, TypeScript and SQL files; these are not compiler, type-checker or database-execution tests.

- Deno type checks: not run.
- Android Gradle debug build: not run.
- Worker TypeScript build/container build: not run.
- SQL migration dry-run on an isolated database: not run.
- LiveKit Egress to B2 recording/playback test: not run.
- Production migrations and Edge Function deployments: not applied/deployed.

The repository contains manual validation workflows for the Android build, worker build and Edge Function type checks. They have not produced a successful run for this branch. The SQL and LiveKit/B2 runtime checks still require an isolated Supabase test database and configured LiveKit/B2 credentials.

Do not treat this branch as merge-ready until automated checks pass and the migration sequence has been validated. Do not deploy to production as part of branch validation.
