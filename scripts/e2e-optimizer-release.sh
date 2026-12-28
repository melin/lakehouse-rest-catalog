#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# 先用 JDK 17 执行 mvn -Prelease -pl :lakehouse-rest-server -am -DskipTests package
# 从分发包启动一次性服务。临时表会真正执行合并、过期和孤儿文件删除。
set -euo pipefail
cd "$(dirname "$0")/.."
archive=${1:-lakehouse-rest-spring-parent/lakehouse-rest-server/target/lakehouse-rest-catalog-1.1.0-SNAPSHOT.tar.gz}
test -s "$archive"
work=$(mktemp -d)
port=${PORT:-35963}
[[ $port =~ ^[0-9]{1,5}$ ]] && ((port > 0 && port < 65536)) || exit 2
base="http://127.0.0.1:$port"
export SPARK_LOCAL_IP=127.0.0.1
tar -xzf "$archive" -C "$work"
home="$work/$(basename "$archive" .tar.gz)"
test -x "$home/bin/server.sh"
test -r "$home/conf/env.sh"
test -s "$home/lib/lakehouse-rest-server.jar"
# 只连接本次启动的实例。若端口已被占用，必须在创建测试目录之前失败。
if curl --silent --max-time 2 "$base/" >/dev/null; then
    echo "端口 $port 已占用，请设置 PORT 后重试" >&2
    exit 1
fi
"$home/bin/server.sh" --spring.profiles.active=h2 --server.address=127.0.0.1 --server.port="$port" \
    --lakehouse.rest.default-warehouse="file://$work/warehouse" --lakehouse.rest.auth.enabled=true \
    '--lakehouse.rest.auth.tokens[0]=root' --lakehouse.rest.authorization.enabled=true \
    '--lakehouse.rest.authorization.service-admins[0]=root' --lakehouse.rest.authorization.bootstrap-principal=root \
    >"$work/server.log" 2>&1 &
pid=$!
cleanup() {
    kill "$pid" 2>/dev/null || true
    wait "$pid" || true
    echo "分发包和服务日志位于 $work"
}
trap cleanup EXIT
for ((i=0; i<120; i++)); do
    kill -0 "$pid"
    if curl -fs "$base/console/" >"$work/index.html"; then break; fi
    sleep 1
done
grep -q '/console/assets/' "$work/index.html"
asset=$(grep -oE 'src="/console/assets/[A-Za-z0-9_.-]+\.js"' "$work/index.html" | head -1 | cut -d'"' -f2)
test -n "$asset"
curl -fsS "$base$asset" >"$work/app.js"
test -s "$work/app.js"
curl -fsS "$base/console/events" | cmp - "$work/index.html"
curl -fsS -H 'Authorization: Bearer root' "$base/api/console/v1/meta" >/dev/null
kill -0 "$pid"
mvn -o -pl :lakehouse-rest-optimizer -am test -Dsurefire.failIfNoSpecifiedTests=false \
    -Dtest='MaintenanceLiveTests,*ProceduresTests,TableOptimizerJobTests,OptimizerOptionsTests' \
    -Dmaintenance.port="$port" '-Dspark.master=local[2]' -Dspark.ui.enabled=false \
    -Dspark.sql.shuffle.partitions=2 -Dspark.driver.host=127.0.0.1 -Dspark.sql.warehouse.dir="file://$work/spark"
