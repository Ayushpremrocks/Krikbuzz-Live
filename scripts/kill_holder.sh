#!/usr/bin/env bash
# Hard-kills whichever app container holds the simulator lease (no graceful shutdown, so the
# lease is left behind like a real crash), then restarts it so it rejoins as a standby.
#   scripts/kill_holder.sh            (local Compose stack)
set -euo pipefail
compose=(docker compose -f "$(dirname "$0")/../deploy/docker-compose.yml")
holder=$("${compose[@]}" exec -T redis redis-cli GET krikbuzz:sim:lease:demo | tr -d '\r')
[ -n "$holder" ] || { echo "no lease holder"; exit 1; }
echo "$(date +%T) killing lease holder $holder"
docker kill "krikbuzz-$holder-1" >/dev/null
sleep 1.5
echo "$(date +%T) lease now held by: $("${compose[@]}" exec -T redis redis-cli GET krikbuzz:sim:lease:demo | tr -d '\r')"
docker start "krikbuzz-$holder-1" >/dev/null
echo "$(date +%T) restarted $holder (rejoins as standby)"
