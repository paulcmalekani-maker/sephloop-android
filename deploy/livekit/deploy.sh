#!/usr/bin/env sh
set -eu
cd "$(dirname "$0")"
if [ ! -f .env ]; then
  echo "Missing .env. Copy .env.example and configure the host values first." >&2
  exit 1
fi
set -a
. ./.env
set +a
: " ${LIVEKIT_API_KEY:?LIVEKIT_API_KEY is required}"
: " ${LIVEKIT_API_SECRET:?LIVEKIT_API_SECRET is required}"
: " ${TURN_DOMAIN:?TURN_DOMAIN is required}"
command -v envsubst >/dev/null 2>&1 || {
  echo "Install envsubst (Ubuntu/Debian: sudo apt install gettext-base)." >&2
  exit 1
}
mkdir -p certs
if [ ! -s certs/fullchain.pem ] || [ ! -s certs/privkey.pem ]; then
  echo "Provide a trusted TLS certificate for ${TURN_DOMAIN} in certs/fullchain.pem and certs/privkey.pem." >&2
  exit 1
fi
envsubst < livekit.yaml.template > livekit.yaml
docker compose pull
docker compose up -d
docker compose ps
