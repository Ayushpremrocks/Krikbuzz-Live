#!/usr/bin/env bash
# Rolling deploy on the server.
#
#   1. Publish the web build: copy it out of WEB_IMAGE into www/releases/<tag> and swap
#      the www/current symlink atomically. Caddy serves it on the next request.
#   2. Replace app1, wait until healthy, then app2. One instance is always serving, and
#      Caddy's health checks plus lb_try_duration move traffic to the healthy one.
#      WebSocket clients on the instance being replaced get close code 1012 and reconnect
#      with `since`, so they miss nothing.
#   Caddy's config is reloaded gracefully before the apps roll. Caddy itself is never
#   restarted, so sockets on the healthy instance stay connected throughout.
#
# Usage, in the deploy directory (docker-compose.yml, docker-compose.prod.yml, .env):
#   API_IMAGE=ghcr.io/<owner>/krikbuzz-api:<sha> WEB_IMAGE=ghcr.io/<owner>/krikbuzz-web:<sha> ./rolling_deploy.sh
# SKIP_PULL=1 uses images already present locally (for testing this script).
set -euo pipefail

cd "$(dirname "$0")"
: "${API_IMAGE:?API_IMAGE is required}"
: "${WEB_IMAGE:?WEB_IMAGE is required}"
export API_IMAGE WEB_IMAGE

compose=(docker compose -f docker-compose.yml -f docker-compose.prod.yml)
HEALTH_TIMEOUT_S="${HEALTH_TIMEOUT_S:-180}"
KEEP_RELEASES="${KEEP_RELEASES:-3}"

wait_healthy() {
  local service="$1" waited=0 status
  while true; do
    status="$("${compose[@]}" ps --format '{{.Health}}' "$service" 2>/dev/null || true)"
    if [[ "$status" == "healthy" ]]; then
      echo "  $service is healthy after ${waited}s"
      return 0
    fi
    if (( waited >= HEALTH_TIMEOUT_S )); then
      echo "  $service did not become healthy within ${HEALTH_TIMEOUT_S}s (status: ${status:-none})" >&2
      "${compose[@]}" logs --tail 80 "$service" >&2 || true
      return 1
    fi
    sleep 2
    waited=$(( waited + 2 ))
  done
}

publish_web() {
  local tag release cid
  tag="$(printf '%s' "${WEB_IMAGE##*:}" | tr -c 'A-Za-z0-9._-' '_')"
  release="releases/$tag"
  mkdir -p www/releases
  if [[ ! -d "www/$release" ]]; then
    cid="$(docker create "$WEB_IMAGE")"
    docker cp "$cid:/srv/current" "www/$release.tmp"
    docker rm "$cid" >/dev/null
    mv "www/$release.tmp" "www/$release"
  fi
  # Atomic swap: build the new link beside the old one, then rename over it.
  ln -sfn "$release" www/current.tmp
  mv -Tf www/current.tmp www/current
  echo "  www/current -> $release"
  # Keep the newest few releases for instant rollback.
  ls -1dt www/releases/*/ | tail -n +"$(( KEEP_RELEASES + 1 ))" | xargs -r rm -rf
}

echo "==> Deploying API_IMAGE=$API_IMAGE WEB_IMAGE=$WEB_IMAGE"

if [[ "${SKIP_PULL:-0}" != "1" ]]; then
  echo "==> Pulling images"
  docker pull -q "$WEB_IMAGE" >/dev/null
  "${compose[@]}" pull -q app1 app2 caddy redis
fi

echo "==> Publishing web build"
publish_web

echo "==> Ensuring Redis is up"
"${compose[@]}" up -d --no-deps redis
wait_healthy redis

# Reload Caddy first so updated proxy and health-check settings protect this rollout.
# A reload is graceful: Caddy is never restarted, so open WebSockets stay connected.
echo "==> Caddy: start if missing, then reload config gracefully"
"${compose[@]}" up -d --no-deps caddy
"${compose[@]}" exec -T caddy caddy reload --config /etc/caddy/Caddyfile --adapter caddyfile

for service in app1 app2; do
  echo "==> Replacing $service"
  "${compose[@]}" up -d --no-deps "$service"
  wait_healthy "$service"
done

echo "==> Removing unused images"
docker image prune -f >/dev/null

echo "==> Done"
"${compose[@]}" ps --format 'table {{.Service}}\t{{.Image}}\t{{.Status}}'
