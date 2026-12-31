# Live social integration

The integration branch extends the existing `live_streams` and `live_stream_participants` model. It does not introduce the older branch's separate `live_sessions` model.

## Included in this integration

- Public, followers-only and private stream visibility, with discovery filtering and server-side join authorization.
- Guest-seat requests, host approval/decline and a concurrency-safe guest capacity check.
- Approved guests receive LiveKit publishing tokens; viewers remain receive-only. Hosts can mute guests.
- Authenticated live comments with configurable slow mode, delivered through private Supabase Realtime Broadcast channels with per-stream authorization.
- Emoji reactions and symbolic gift events. Gifts are non-monetary and do not represent cash, redeemable value or a creator balance.
- Host/moderator support for guest request review, comment hiding, ban/unban, moderator roster management and moderator removal.
- Live reports and durable notification event records for followed creators, guest requests, guest approvals and moderator additions.
- Firebase Cloud Messaging delivery for creator-live, guest-request, guest-approved and moderator-added events, reusing the existing `FCM_SERVICE_ACCOUNT_JSON` and `device_push_tokens` setup. Invalid/unregistered device tokens are cleaned up. Push delivery is best-effort; the database notification event remains the durable record.
- Live activity notifications in the existing Inbox → Activity screen, with LIVE filtering and read/mark-all-read controls.
- Per-user LIVE push preferences for creator-live, guest requests/approvals, moderator appointments, replay-ready, reminders, mentions and scheduled-stream categories. Push delivery respects the user's global and per-category switches. Some preference categories are prepared but do not yet have all event producers.
- Host-opt-in LiveKit Egress replay recording routed through the existing B2 capacity allocator, with storage inventory finalization and short-lived signed playback URLs.
- In-room replay controls, a creator replay library, replay-ready notifications and ended-stream replay deep links.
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
- `live-social` verifies the caller with `auth.getUser()` before using the service-role client.
- Social tables have RLS enabled and no direct `anon` or `authenticated` table privileges. Reads and writes go through the authenticated Edge Function.
- The guest-seat approval RPC is executable only by `service_role`; it serializes approvals with a transaction advisory lock and enforces the configured seat limit.
- LiveKit tokens are issued only by `live-streams`. Viewer tokens cannot publish. Approved, unmuted guest tokens can publish.

## Validation and deployment

The migrations and Edge Functions in this branch have not been applied to the production Supabase project or deployed. The branch has not yet passed Deno type checks, an Android Gradle build, or a real LiveKit Egress/B2 recording test. Run the manual validation workflow before merging or deployment. Do not deploy until the migrations, Deno checks and Android build have passed.
