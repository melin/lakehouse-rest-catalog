#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# 在本机临时数据库中验证升级、双 JVM 调度和故障恢复。只清理由本次创建的容器。
set -euo pipefail
cd "$(dirname "$0")/.."
MYSQL_ROOT_PASSWORD=$(openssl rand -hex 24)
POSTGRES_PASSWORD=$(openssl rand -hex 24)
export MYSQL_ROOT_PASSWORD POSTGRES_PASSWORD
mysql_id=
pg_id=
cleanup() {
  if [[ -n "$mysql_id" ]]; then docker rm -fv "$mysql_id" >/dev/null; fi
  if [[ -n "$pg_id" ]]; then docker rm -fv "$pg_id" >/dev/null; fi
}
trap cleanup EXIT
mysql_opts=()
pg_opts=()
databases=(frs_fresh frs_upgrade frs_lock)
if [[ "${1:-}" == realm ]]; then
  mysql_opts=(--tmpfs /var/lib/mysql:rw,size=768m)
  pg_opts=(--tmpfs /var/lib/postgresql/data:rw,size=384m)
  databases=(realm_fresh realm_upgrade realm_retry frs_lock)
elif [[ "${1:-}" == directory ]]; then
  mysql_opts=(--tmpfs /var/lib/mysql:rw,size=1024m)
  pg_opts=(--tmpfs /var/lib/postgresql/data:rw,size=384m)
  databases=(realmops)
fi
mysql_id=$(docker run -d ${mysql_opts[@]+"${mysql_opts[@]}"} -e MYSQL_ROOT_PASSWORD -e MYSQL_ROOT_HOST=% -p 127.0.0.1::3306 mysql:8.0)
pg_id=$(docker run -d ${pg_opts[@]+"${pg_opts[@]}"} -e POSTGRES_PASSWORD -p 127.0.0.1::5432 postgres:16)
mysql_exec() {
  docker exec "$mysql_id" sh -c 'MYSQL_PWD=$MYSQL_ROOT_PASSWORD mysql -h127.0.0.1 -uroot -e "$1"' -- "$1"
}
pg_exec() {
  docker exec "$pg_id" psql -U postgres -v ON_ERROR_STOP=1 -c "$1"
}
for attempt in {1..90}; do
  if mysql_exec 'select 1' >/dev/null 2>&1 && pg_exec 'select 1' >/dev/null 2>&1; then break; fi
  sleep 1
done
for db in "${databases[@]}"; do
  mysql_exec "create database $db"
  pg_exec "create database $db"
done
FRS_MYSQL_PORT=$(docker port "$mysql_id" 3306/tcp | cut -d: -f2)
FRS_POSTGRES_PORT=$(docker port "$pg_id" 5432/tcp | cut -d: -f2)
export FRS_MYSQL_PORT FRS_POSTGRES_PORT
started=$(date +%s)
suite=CoordinationLiveTests
expected=3
if [[ "${1:-}" == governance ]]; then
  suite=GovernanceMigrationLiveTests
  expected=2
elif [[ "${1:-}" == realm ]]; then
  suite=RealmMigrationLiveTests
  expected=4
elif [[ "${1:-}" == directory ]]; then
  suite=RealmDirectoryLiveTests
  expected=2
fi
mvn -o -pl :lakehouse-rest-server -am test -Dfrontend.skip=true -Dsurefire.failIfNoSpecifiedTests=false \
  -Dfrs.directory=true -Dfrs.realm=true -Dfrs.coordination=true -Dfrs.governance=true -Dtest="$suite"

python3 - "$started" "$suite" "$expected" <<'CHECK'
from pathlib import Path
import sys
import xml.etree.ElementTree as ET

report = Path(f"lakehouse-rest-spring-parent/lakehouse-rest-server/target/surefire-reports/TEST-io.github.melin.lakehouse.rest.{sys.argv[2]}.xml")
suite = ET.parse(report).getroot()
if (report.stat().st_mtime < int(sys.argv[1]) or int(suite.get("tests")) != int(sys.argv[3])
        or any(int(suite.get(key)) for key in ("skipped", "failures", "errors"))):
    sys.exit("Expected all selected live tests to pass from this run")
CHECK
