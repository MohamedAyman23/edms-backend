#!/bin/sh
# Usage: tools/run.sh <label> <personas.env> [newman options, e.g. --folder "06 special flows"]
# Regenerates the collection from the inventory, then runs newman against {{baseUrl}} (default http://127.0.0.1:18080).
# <personas.env> holds pw_admin, pw_none, pw_read, pw_user (KEY=value lines); it must never be committed. The values are
# passed on the newman command line (visible to other local processes): use throwaway passwords on a disposable stack only.
# Needs: python 3, newman 6.2.1 on PATH (or NEWMAN=/path/to/newman). Run against a disposable stack only.
set -e
D=$(cd "$(dirname "$0")/.." && pwd); cd "$D"; L=$1; P=$2; shift 2
NEWMAN=${NEWMAN:-newman}
SEED="$D/../operator-seed-permissions.txt"
python -I -B tools/gen.py endpoint-inventory.json "$SEED" . >/dev/null
ARGS=""; while IFS='=' read -r k v; do [ -n "$k" ] && ARGS="$ARGS --env-var $k=$v"; done < "$P"
mkdir -p runs
$NEWMAN run edms-e2e.postman_collection.json -e edms-e2e.postman_environment.template.json --working-dir . $ARGS "$@" \
  -r json,junit --reporter-json-export "runs/$L.json" --reporter-junit-export "runs/$L.xml" >/dev/null 2>&1 && rc=0 || rc=$?
echo "newman exit code: $rc (non-zero whenever an assertion fails; the known findings make it non-zero today)"
python -I -B tools/summ.py "runs/$L.json" 60
