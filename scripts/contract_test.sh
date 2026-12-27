#!/usr/bin/env sh
# Contract test (PROBLEM.md "Required contract"). Read-only unless CONTRACT_WRITE=1.
#   BASE_URL=https://krikbuzz-live-bsbo.onrender.com scripts/contract_test.sh
set -eu
exec node "$(dirname "$0")/contract_test.mjs" "${BASE_URL:-http://localhost}"
