#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# 使用本地一次性证书和容器内回环上游校验真实 Nginx TLS 转发。禁止加载生产配置。
set -euo pipefail
cd "$(dirname "$0")/.."
dir=$(mktemp -d)
id=
cleanup() {
  if [[ -n "$id" ]]; then docker rm -fv "$id" >/dev/null; fi
  rm -rf -- "$dir"
}
trap cleanup EXIT
openssl req -x509 -newkey rsa:2048 -nodes -days 1 -subj /CN=a.catalog.test \
  -addext 'subjectAltName=DNS:a.catalog.test,DNS:member.test' \
  -keyout "$dir/tls.key" -out "$dir/tls.crt" 2>/dev/null
cp "$dir/tls.crt" "$dir/member-ca.crt"
echo 'proxy_set_header X-Realm-Gateway "local-test-only";' > "$dir/TEAM_A.secret.conf"
sed -e 's/${REALM_HOST}/a.catalog.test/g' -e 's/${REALM_KEY}/TEAM_A/g' -e 's/${MEMBER_HOST}/member.test/g' \
  deploy/nginx/realm-gateway.conf.template > "$dir/default.conf"
cat >> "$dir/default.conf" <<'CONF'
server {
    listen 127.0.0.1:8443 ssl;
    server_name member.test;
    ssl_certificate /run/realm/tls.crt;
    ssl_certificate_key /run/realm/tls.key;
    if ($http_x_realm_gateway != "local-test-only") { return 403; }
    if ($http_polaris_realm != "TEAM_A") { return 403; }
    if ($http_x_forwarded_host != "a.catalog.test") { return 403; }
    if ($http_x_forwarded_proto != "https") { return 403; }
    return 204;
}
CONF
id=$(docker run -d --add-host member.test:127.0.0.1 -p 127.0.0.1::443 -v "$dir:/run/realm:ro" \
  -v "$dir/default.conf:/etc/nginx/conf.d/default.conf:ro" nginx:1.28-alpine)
port=$(docker port "$id" 443/tcp | cut -d: -f2)
probe() {
  curl --noproxy '*' -s --max-time 4 --cacert "$dir/tls.crt" --resolve "a.catalog.test:$port:127.0.0.1" \
    -o /dev/null -w '%{http_code}' "$@" "https://a.catalog.test:$port/v1/config"
}
for attempt in {1..15}; do
  if [[ $(probe) == 204 ]]; then break; fi
  sleep 1
done
[[ $(probe) == 204 ]] || { docker logs "$id" >&2; exit 1; }
for header in 'Polaris-Realm: TEAM_B' 'X-Realm-Gateway: invalid' 'X-Forwarded-Host: other.test' \
  'X-Forwarded-Proto: http' 'Forwarded: host=other.test'; do
  [[ $(probe -H "$header") == 403 ]]
done
[[ $(probe -H 'Host: other.test') != 204 ]]
echo '网关 TLS 上游校验、域头注入和冲突拒绝通过'
