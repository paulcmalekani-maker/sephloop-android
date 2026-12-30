# SephLoop Live — engineering plan

SephLoop Live uses the **self-hosted LiveKit Community Edition** as its real-time WebRTC SFU. We are not integrating LiveKit Cloud, Agora, ZEGOCLOUD, or another paid managed media provider.

## Architecture boundaries

- **Android app:** LiveKit Android SDK for camera, microphone, publishing, subscribing, and rendering.
- **Supabase Auth:** identifies the signed-in creator/viewer.
- **Supabase Edge Functions:** authorize room access and mint short-lived LiveKit participant JWTs. The LiveKit API secret must never be shipped in the APK or exposed to clients.
- **Supabase PostgreSQL:** durable live-session metadata, audience visibility, creator ownership, moderation roles, guest requests, and lifecycle state.
- **LiveKit server:** transports real-time audio/video/data. Do not send media through Supabase Realtime or Edge Functions.
- **Backblaze B2:** later destination for explicitly enabled recordings/replays; not the real-time media transport.
- **SRS:** optional later distribution layer if large one-to-many audiences justify a separate broadcast pipeline. It is not part of the first deployment.

## Current implementation milestone

- [x] Add the official LiveKit Android SDK dependency.
- [x] Add the repository required by the Android SDK.
- [x] Keep existing CAMERA and RECORD_AUDIO manifest permissions.
- [x] Add authenticated server-side participant-token endpoint (10-minute tokens; host publish/viewer subscribe-only grants).
- [x] Add live-session database migration and RLS.
- [x] Add Android Live repository and LiveKit room connection lifecycle manager.
- [ ] Add creator broadcast UI and viewer UI.
- [ ] Add multi-guest stage, moderation, comments, reactions, and notifications.
- [ ] Add optional recording/egress and B2 replay publishing.
- [ ] Load-test and tune self-hosted distribution.

## Self-hosted deployment prerequisites

A production LiveKit server needs infrastructure we control:

1. A public Linux VM or dedicated host with a public IP.
2. A DNS name for the WebSocket/API endpoint (for example, `live.example.com`).
3. A trusted TLS certificate; clients must connect over `wss://`.
4. UDP media ports open on the host/firewall. The default LiveKit range is UDP 50000–60000; TCP 7881 is available as a connectivity fallback.
5. TURN configured for restrictive networks. LiveKit includes an embedded TURN server; TURN/TLS requires its own DNS name and trusted certificate.
6. Production API key/secret stored only on the server and in the Supabase Edge Function secret store.

The official VM deployment generator can produce a Docker Compose/Caddy deployment. It expects a domain and DNS control. See the [LiveKit self-hosting deployment guide](https://docs.livekit.io/transport/self-hosting/vm/) and [ports/firewall reference](https://docs.livekit.io/transport/self-hosting/ports-firewall/).

## Security rules

- Never commit LiveKit API secrets, service-role keys, B2 credentials, or real participant tokens.
- Never generate participant tokens in Android.
- The token endpoint must validate the caller's Supabase JWT, verify that the live session exists and is joinable, and derive the participant identity and permissions server-side.
- Creators may publish; ordinary viewers initially receive subscribe-only grants. Guest publishing requires explicit host approval.
- Use short-lived participant tokens and enforce room/session status on the backend.
- Do not use LiveKit's development token server for production.

## Cost and scaling

The server software is open source; compute, public bandwidth, domain registration, TLS operations, and recording storage are not necessarily free. Start with a modest single-node deployment and controlled room capacity. Measure concurrent publishers, viewers, outbound bandwidth, packet loss, CPU, and memory before increasing limits. Add Redis/multi-node deployment and/or SRS distribution only when measured demand requires it.

## Account requirement

No LiveKit Cloud account is required for this self-hosted architecture. LiveKit Cloud sign-in is not part of the application flow. Server credentials will be generated and configured when we provision our own host.
