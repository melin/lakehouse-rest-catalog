#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# 每个版本由两个独立的 Spark JVM 写入和重开相同仓库，使用临时 H2 服务。
set -euo pipefail
cd "$(dirname "$0")/.."
port=${PORT:-35443}
base=http://127.0.0.1:$port
work=$(mktemp -d "${TMPDIR:-/tmp}/warehouse-live.XXXXXX")
echo "验收报告和服务端日志保存在 $work"
export SPARK_LOCAL_IP=127.0.0.1
"${JAVA_HOME}/bin/java" -jar lakehouse-rest-spring-parent/lakehouse-rest-server/target/lakehouse-rest-server-1.1.0-SNAPSHOT.jar \
  --spring.profiles.active=h2 --server.address=127.0.0.1 --server.port="$port" \
  --lakehouse.rest.default-warehouse="file://$work/data/" --lakehouse.rest.auto-create-catalog=true \
  --lakehouse.rest.auth.enabled=true '--lakehouse.rest.auth.tokens[0]=root' \
  --lakehouse.rest.authorization.enabled=true '--lakehouse.rest.authorization.service-admins[0]=root' \
  --lakehouse.rest.authorization.bootstrap-principal=root --lakehouse.rest.lineage.enabled=true \
  --lakehouse.rest.file-browser.enabled=true >"$work/server.log" 2>&1 &
pid=$!
trap 'kill "$pid" 2>/dev/null || true; wait "$pid" || true' EXIT
ready=false
for i in {1..120}; do
  kill -0 "$pid"
  if curl -fs --max-time 3 --noproxy '*' -H 'Authorization: Bearer root' "$base/api/management/v1/catalogs" >/dev/null; then ready=true; break; fi
  sleep 1
done
if [[ "$ready" != true ]]; then echo "服务端未就绪，请检查 $work/server.log"; exit 1; fi
kill -0 "$pid"
for version in ${SPARK_VERSIONS:-3.5 4.1}; do
  case "$version" in 3.5|4.1) ;; *) exit 2 ;; esac
  for phase in write read; do
    native=false
    if [[ "$phase" = read ]]; then native=true; fi
    echo "Spark $version $phase"
    module=lakehouse-rest-spark-$version
    report=lakehouse-rest-spark/$module/target/surefire-reports/io.github.melin.lakehouse.rest.spark.WarehouseLiveTests.txt
    touch "$work/marker"
    mvn -o -pl ":$module" -am test -Dsurefire.failIfNoSpecifiedTests=false -Dtest=WarehouseLiveTests \
      -De2e.management.url="$base/api/management/v1" -De2e.management.token=root -De2e.lineage.enabled=true \
      -De2e.warehouse.database="frs_${version/./_}" -De2e.warehouse.phase="$phase" -De2e.native.first="$native"
    [[ "$report" -nt "$work/marker" ]]
    grep -q 'Tests run: 1, Failures: 0, Errors: 0, Skipped: 0,' "$report"
    cp "$report" "$work/$version-$phase.txt"
  done
  node scripts/check-iceberg-snapshots.mjs "$port" "frs_${version/./_}"
done
