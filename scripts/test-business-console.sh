#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
jar=$(ls lakehouse-rest-spring-parent/lakehouse-rest-server/target/lakehouse-rest-server-*.jar | head -1)
work=$(mktemp -d)
PORT=$(python3 -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1",0)); print(s.getsockname()[1])')
ADMIN_TOKEN=$(openssl rand -hex 16)
REVIEW_TOKEN=$(openssl rand -hex 16)
export PORT ADMIN_TOKEN REVIEW_TOKEN
client=scripts/test-business-console.cjs
if [[ "${1:-}" == mcp ]]; then
  ONTOLOGY_MCP_SECRET=$(openssl rand -hex 32)
  export ONTOLOGY_MCP_SECRET ONTOLOGY_MCP_APPLICATION=agent
  client=scripts/test-ontology-mcp.cjs
fi
export LAKEHOUSE_REST_DEFAULT_WAREHOUSE="$work/warehouse"
java -jar "$jar" --spring.profiles.active=h2 --server.address=127.0.0.1 --server.port="$PORT" \
  --lakehouse.rest.auth.enabled=true "--lakehouse.rest.auth.tokens[0]=$ADMIN_TOKEN" \
  "--lakehouse.rest.auth.tokens[1]=$REVIEW_TOKEN" "--lakehouse.rest.auth.token-principals.$ADMIN_TOKEN=alice" \
  "--lakehouse.rest.auth.token-principals.$REVIEW_TOKEN=bob" --lakehouse.rest.authorization.enabled=true \
  '--lakehouse.rest.authorization.service-admins[0]=alice' --lakehouse.rest.authorization.bootstrap-principal=alice \
  >"$work/server.log" 2>&1 &
pid=$!
trap 'kill "$pid" 2>/dev/null || true; wait "$pid" || true' EXIT
echo "Server log $work/server.log"
for attempt in {1..100}; do
  kill -0 "$pid"
  if curl -fsS "http://127.0.0.1:$PORT/console/index.html" >/dev/null 2>&1; then
    node "$client"
    exit
  fi
  sleep 1
done
exit 1
