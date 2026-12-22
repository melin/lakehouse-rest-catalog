#!/usr/bin/env bash
# 本机临时数据库验收，凭据仅在本次运行生成，不连接外部库。
set -euo pipefail
cd "$(dirname "$0")/.."
id=
cleanup() {
  if [[ -n "$id" ]]; then docker rm -fv "$id" >/dev/null; id=; fi
}
trap cleanup EXIT
if [[ $# -eq 0 ]]; then set -- mysql postgresql; fi
# 允许在不同主机复验同一资源预算。默认沿用 Docker 的资源配置。
db_args=(-d)
if [[ -n "${SEARCH_DB_CPUS:-}" ]]; then db_args+=("--cpus=$SEARCH_DB_CPUS"); fi
if [[ -n "${SEARCH_DB_CPUSET:-}" ]]; then db_args+=("--cpuset-cpus=$SEARCH_DB_CPUSET"); fi
if [[ -n "${SEARCH_DB_MEMORY:-}" ]]; then db_args+=("--memory=$SEARCH_DB_MEMORY"); fi
cpu_stats() {
  docker exec "$id" sh -c 'for f in /sys/fs/cgroup/cpu.stat /sys/fs/cgroup/cpu/cpu.stat; do
    if [ -r "$f" ]; then grep -E "^(nr_periods|nr_throttled|throttled_time|throttled_usec) " "$f"; break; fi
  done' || echo "无法读取临时数据库 CPU 限流计数" >&2
}
for vendor in "$@"; do
  SEARCH_DB_PASS=$(openssl rand -hex 20)
  export SEARCH_VENDOR="$vendor" SEARCH_DB_PASS
  if [[ "$vendor" == mysql ]]; then
    export MYSQL_ROOT_PASSWORD="$SEARCH_DB_PASS"
    id=$(docker run "${db_args[@]}" -p 127.0.0.1::3306 -e MYSQL_ROOT_PASSWORD -e MYSQL_DATABASE=search_live mysql:8.0 --performance-schema=ON)
    ready() { docker exec "$id" sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -h127.0.0.1 -uroot -e "select 1" search_live'; }
    port=3306
  elif [[ "$vendor" == postgresql ]]; then
    export POSTGRES_PASSWORD="$SEARCH_DB_PASS"
    id=$(docker run "${db_args[@]}" -p 127.0.0.1::5432 -e POSTGRES_PASSWORD -e POSTGRES_DB=search_live postgres:16 -c shared_preload_libraries=pg_stat_statements)
    ready() { docker exec "$id" sh -c 'PGPASSWORD="$POSTGRES_PASSWORD" exec psql "$@"' sh -h 127.0.0.1 -U postgres -d search_live -v ON_ERROR_STOP=1 -c 'create extension if not exists pg_stat_statements'; }
    port=5432
  else
    echo "Expected mysql or postgresql" >&2
    exit 2
  fi
  for attempt in {1..90}; do
    if ready >/dev/null 2>&1; then break; fi
    sleep 1
  done
  ready >/dev/null
  SEARCH_PORT=$(docker port "$id" "$port/tcp" | cut -d: -f2)
  export SEARCH_PORT
  cpu_stats
  started=$(date +%s)
  mvn -o -B -ntp -pl :lakehouse-rest-server -am -Dfrontend.skip=true -Dsurefire.failIfNoSpecifiedTests=false \
    -Dtest=AssetSearchLoadTests -Dsearch.live=true test
  cpu_stats
  python3 - "$started" <<'PY'
import sys
from pathlib import Path
import xml.etree.ElementTree as ET
report = Path('lakehouse-rest-spring-parent/lakehouse-rest-server/target/surefire-reports/TEST-io.github.melin.lakehouse.rest.AssetSearchLoadTests.xml')
suite = ET.parse(report).getroot()
if report.stat().st_mtime < int(sys.argv[1]) or suite.get('tests') != '1' or any(int(suite.get(k)) for k in ('failures','errors','skipped')):
    sys.exit('Expected one fresh successful search load test')
PY
  cleanup
done
