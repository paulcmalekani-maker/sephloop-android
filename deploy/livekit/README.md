# SephLoop self-hosted LiveKit Community Edition

SephLoop uses the **self-hosted, open-source LiveKit Server Community Edition**. Do not create a LiveKit Cloud project for this deployment.

## Required infrastructure

- A Linux VPS with a public IPv4 address and Docker support.
- A domain you control, with DNS records for the LiveKit endpoint and TURN endpoint.
- A trusted TLS certificate. The official deployment generator configures Caddy and obtains certificates automatically.
- Firewall access for the media ports listed below.

A single LiveKit server node can run without Redis. Add Redis only when moving to a distributed/multi-node deployment.

## Generate the official production deployment

Follow LiveKit's official VM deployment guide:
https://docs.livekit.io/transport/self-hosting/vm/

On a trusted development machine with Docker installed, run the official generator in an empty deployment folder:

```bash
docker pull livekit/generate
docker run --rm -it -v "$PWD":/output livekit/generate
```

Enter the public server domain and TURN domain when prompted. The generator produces the LiveKit, Caddy, and deployment configuration files. Review the generated files, then deploy them to the VPS using the official guide's startup script or cloud-init method.

Do not commit generated production configuration, private keys, certificates, or secrets to this repository.

## Firewall

Allow the following inbound ports on the VPS and provider firewall:

| Port | Protocol | Purpose |
|---|---|---|
| 80 | TCP | TLS certificate issuance / HTTP redirect |
| 443 | TCP | HTTPS/WSS signalling and TURN/TLS |
| 7881 | TCP | WebRTC fallback |
| 3478 | UDP | TURN/UDP |
| 50000-60000 | UDP | WebRTC media |

The generated deployment may configure TURN/TLS on 443. If changing ports, update both the LiveKit config and firewall.

## Connect the app backend

Create a LiveKit API key and secret in the self-hosted server configuration. Store the matching values only in Supabase Edge Function Secrets:

- `LIVEKIT_URL`: `wss://livekit.your-domain.example`
- `LIVEKIT_API_KEY`: the configured API key
- `LIVEKIT_API_SECRET`: the matching API secret

Replace the example hostname with the actual WSS endpoint. Never put the API secret in Android `BuildConfig`, `local.properties`, source control, or the APK.

The `live-streams` Supabase Edge Function mints short-lived, role-scoped participant tokens. Hosts can publish audio/video; viewers cannot publish tracks.

## Current app implementation boundary

The repository includes the Android LiveKit SDK integration, host/viewer entry flow, authenticated token endpoint, and private database tables. The VPS deployment, DNS/TLS, firewall, and Supabase LiveKit secrets still require operator setup. Chat overlay, guest co-hosting, recording/egress, stream moderation, and a foreground host service are later implementation phases.

## Official references

- Self-hosting overview: https://docs.livekit.io/transport/self-hosting/
- VM deployment: https://docs.livekit.io/transport/self-hosting/vm/
- Deployment and TURN: https://docs.livekit.io/transport/self-hosting/deployment/
- Firewall ports: https://docs.livekit.io/transport/self-hosting/ports-firewall/
