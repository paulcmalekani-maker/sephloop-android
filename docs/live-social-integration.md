# Live social integration

The integration branch extends the existing `live_streams` and `live_stream_participants` model. It does not introduce the older branch's separate `live_sessions` model.

## Included in this integration

- Public, followers-only and private stream visibility.
- Visibility filtering in live discovery and server-side authorization when joining.
- Guest-seat requests, host approval/decline and a concurrency-safe guest capacity check.
- Approved guests receive a LiveKit publishing token; viewers remain receive-only.
- Live comments with configurable slow mode.
- Emoji reactions and symbolic gift events.
- Host/moderator support in the backend for guest request review, comment hiding and user bans.
- Live reports and durable notification event records for followed creators, guest requests, guest approvals and moderator additions.
- Firebase Cloud Messaging delivery for creator-live, guest-request, guest-approved and moderator-added events, reusing the existing `FCM_SERVICE_ACCOUNT_JSON` and `device_push_tokens` setup. Invalid/unregistered device tokens are cleaned up. Push delivery is best-effort; the database notification event remains the durable record.
- Live activity notifications appear in the existing Inbox → Activity screen, with LIVE filtering and read/mark-all-read controls.
- Tapping a LIVE push notification or its inbox activity entry opens the corresponding stream.
- Android live chat, reaction controls, guest-seat request and host approval controls, host comment hiding and bans, moderator assignment, slow-mode settings, symbolic gifts and live reporting.
- `sephloop://live/{stream-id}` deep links that open the requested stream after the signed-in session is ready.

## Security model

- Android calls authenticated Supabase Edge Functions.
- `live-social` verifies the caller with `auth.getUser()` before using the service-role client.
- Social tables have RLS enabled and no direct `anon` or `authenticated` table privileges. Reads and writes go through the authenticated Edge Function.
- The guest-seat approval RPC is executable only by `service_role`; it serializes approvals with a transaction advisory lock and enforces the configured seat limit.
- LiveKit tokens are issued only by `live-streams`. Viewer tokens cannot publish. Approved, unmuted guest tokens can publish.

## Deliberately not included yet

- Host-opt-in LiveKit Egress recording to the account selected by the existing B2 capacity allocator. Recordings are inventoried as `live_replay` objects, finalized against actual object size, and served through short-lived signed playback URLs. The host can start, stop and synchronize recording status; viewers can list and play ready replays when the stream visibility policy allows it.
- Replay reservations are intentionally conservative (3 GiB per recording) and must be finalized or released after Egress completion. The replay Edge Function is not deployed until the migration and type checks pass.
- Paid gifts, coins or creator payouts. Current gift rows are symbolic events only and do not charge users.
- A dedicated moderator-management screen and full ban/unban management screen. Host quick actions are available in the live chat; moderators can use the authenticated backend actions.
- Real-time Realtime subscriptions. The initial chat panel polls the authenticated Edge Function; this avoids granting direct client access to the protected social tables.

## Validation and deployment

The migration and Edge Functions in this branch have not been applied to the production Supabase project or deployed. The replay implementation is code-only until its migration, Deno checks, Android integration and a real Egress/B2 test have passed. The manual validation workflow now checks the two Live Edge Functions as well as the existing storage functions. Do not deploy until the migration, Deno checks and Android build have passed.
