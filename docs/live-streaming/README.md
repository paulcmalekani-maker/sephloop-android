# SephLoop Live — implementation and deployment

SephLoop Live uses the self-hosted LiveKit Community Edition as its real-time WebRTC SFU. The Android app uses the official LiveKit Android SDK. Supabase owns identity, room metadata, visibility, guest approvals, comments, moderation, notifications and replay metadata. LiveKit carries real-time audio/video. Recordings are sent by LiveKit Egress to the private Backblaze B2 bucket.

No LiveKit Cloud account, Agora, ZEGOCLOUD or paid managed streaming SDK is required.

## Seven implementation stages

1. Live discovery and entry: Discover has a LIVE entry; the Live hub lists public and followed-creator broadcasts, in-app Live activity and creator replays.
2. Creator broadcast: title, category, public/followers/private audience, viewer cap, guest seats, runtime camera/microphone permissions, camera switching, mute, camera on/off, start and end.
3. Viewer: authenticated join, subscribe-only LiveKit token, multi-track video stage, audience count, comments, hearts, report and leave.
4. Multi-guest: viewers request a stage seat; host/moderator approves or declines; approved viewers obtain publisher tokens; multiple published video tracks render; host can remove guests.
5. Social and moderation: slow-mode comments, hearts, free virtual gifts (no coins or payment), comment hiding, moderator assignment, guest mute/removal, Live reports, shareable deep links and in-app follower notifications.
6. Recording and replays: optional LiveKit Egress room recording to private B2 storage; the app shows replay status and short-lived signed playback URLs. Replays are currently available in the Live hub; automatic profile-video publishing is a separate follow-up.
7. Scaling/deployment: self-hosted Docker Compose starter, Redis for Egress/distributed services, TLS reverse proxy, embedded UDP TURN and a documented path to multi-node/SRS distribution.

## Important boundaries

- Repository code is not deployed infrastructure. Real broadcasts between devices will not work until a public LiveKit host, DNS, TLS, firewall and Supabase Edge Function secrets are configured.
- Live activity notifications are currently in-app Supabase notifications. Push notifications require a push delivery service and app credentials; none are silently assumed or embedded.
- Replay recording requires LiveKit Egress to be running and B2 S3-compatible credentials to be configured. The Edge Function never exposes B2 credentials to Android.
- Multi-guest publishing is limited by the session's configured guest seats (1–4). Viewer capacity is capped in the LiveKit room.
- Live comments and guest-request changes use authenticated Supabase Realtime subscriptions. Viewer/reaction counts refresh on a low-frequency fallback interval.
- The first deployment is a single host. Do not advertise high concurrent-viewer capacity until measured with realistic load tests.
- LiveKit's server software is open source, but compute, public bandwidth, domains, TLS and recording storage are real operating costs.

## Android configuration

- LiveKit Android SDK 2.32.0 is pinned in Gradle. Participant JWTs have a 10-minute lifetime; LiveKit refreshes connected participants, while the backend refuses to issue new credentials to banned users.
- Existing project dependencies and versions are preserved.
- CAMERA and RECORD_AUDIO permissions are requested at runtime before broadcasting or requesting a guest seat.
- Participant JWTs are requested from authenticated Supabase Edge Functions. The LiveKit API secret is never included in the APK.
- The existing five-tab navigation is preserved. Discover opens the full-screen Live experience.

## Supabase migration and Edge Functions

Apply repository migrations in timestamp order, including:
- 20261230223000_create_live_sessions.sql
- 20261230230000_live_social_guest_chat_replay.sql

Deploy these authenticated functions:
- live-token
- live-social

After the migration files are reviewed and the Supabase project is linked, apply them with the Supabase CLI (supabase db push), then deploy both functions (supabase functions deploy live-token and supabase functions deploy live-social). Set the listed secrets with supabase secrets set. Do not set placeholder LiveKit credentials; wait until the self-hosted server has been provisioned.

Set Edge Function secrets:
- LIVEKIT_URL=wss://live.example.com
- LIVEKIT_API_KEY
- LIVEKIT_API_SECRET
- B2_ENDPOINT
- B2_REGION
- B2_BUCKET
- B2_KEY_ID
- B2_APPLICATION_KEY

Use a dedicated least-privilege B2 application key scoped to the private replay bucket. Do not reuse a broad account master key.

## Self-hosted LiveKit host

The starter deployment is in deploy/livekit:
- docker-compose.yml
- livekit.yaml.template
- Caddyfile
- .env.example
- deploy.sh

Prerequisites:
1. A Linux VPS or dedicated host with a public IPv4 address and adequate CPU/network throughput.
2. DNS for live.example.com and turn.example.com pointing to the host.
3. Docker Engine and Docker Compose.
4. A firewall allowing TCP 80/443, TCP 7881, UDP 7882 and UDP 3478. TURN uses the turn.example.com DNS name over UDP in this starter. Keep Redis bound to localhost and do not expose port 6379 publicly.
5. Generate a random LiveKit API key and secret. Put the same pair in the host .env and the Supabase Edge Function secrets.

On Ubuntu/Debian, install gettext-base for envsubst, copy .env.example to .env, fill the API key/secret and B2 values, change the sample hostname in Caddyfile, then run ./deploy.sh.

Caddy automatically obtains the trusted TLS certificate for the WebSocket/API endpoint. The Caddy site name must match the DNS name in LIVEKIT_URL.

The starter uses host networking so LiveKit can advertise and receive the host's real UDP/TCP media ports. Redis remains localhost-only. Review all firewall settings before exposing the host.

The Egress image is left on latest in this starter because its release cadence is separate from the LiveKit server. Before production, pin and test a specific Egress release compatible with the selected server version. Room-composite recording is resource-intensive; LiveKit recommends at least 4 CPUs and 4 GB RAM for each Egress worker. Keep recording disabled on small hosts until resources are measured.

## Network and bandwidth

The LiveKit API/WebSocket endpoint is behind TLS at wss://live.example.com. Media uses UDP 7882 with TCP 7881 fallback. Embedded TURN uses turn.example.com over UDP 3478 in this first host template.

TURN/TLS is intentionally deferred: it needs TCP 443 and a dedicated Layer-4 load balancer or separate TURN endpoint; it cannot safely share the sample Caddy HTTPS listener without that routing. The default LiveKit port-range alternative is UDP 50000–60000; do not configure that range at the same time as the single UDP mux port.

For example, 100 viewers receiving an average 1 Mbps each consume roughly 100 Mbps egress and about 45 GB per hour, before protocol overhead. Start with conservative room limits and observe outbound bandwidth, CPU, packet loss, reconnects and Egress CPU before raising caps.

## Future scaling

- First: tune one host and test 10, 25, 50 and 100 concurrent viewers with realistic network conditions.
- Next: add a multi-node LiveKit deployment using Redis and a suitable load balancer.
- Later: evaluate SRS as a one-to-many distribution tier if large passive audiences make SFU egress too expensive.
- Add autoscaling only after measurements justify it. Open-source software does not remove server, bandwidth, domain, TLS or storage costs.

## Security checklist

- Keep .env, certificates, B2 keys and LiveKit API secrets out of Git.
- Keep the B2 replay bucket private; expose only short-lived signed URLs.
- Keep the LiveKit API secret and Supabase service-role key in Edge Function secrets only.
- Edge Functions validate Supabase users and enforce room ownership, visibility, guest approval, bans and moderator rights before issuing tokens or performing admin actions.
- Review Supabase RLS policies and run the Supabase security/performance advisors after applying migrations.
- Add LiveKit webhooks and periodic stale-session cleanup before production so app crashes cannot leave orphaned live rows indefinitely.
