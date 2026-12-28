#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# 只对新建的本地 H2 目录和临时仓库执行删除测试。
set -euo pipefail
cd "$(dirname "$0")/.."
export SPARK_LOCAL_IP=127.0.0.1
tmp=$(mktemp -d)
tmp=$(cd "$tmp" && pwd -P)
args="$tmp/args"
port=$(python3 -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1",0)); print(s.getsockname()[1])')
jar=$(find "$PWD/lakehouse-rest-spring-parent/lakehouse-rest-server/target" -maxdepth 1 -name 'lakehouse-rest-server-*.jar' | head -1)
(cd "$tmp" && exec "$JAVA_HOME/bin/java" -jar "$jar" --spring.profiles.active=h2 \
  --server.address=127.0.0.1 --server.port="$port" --lakehouse.rest.auth.enabled=true \
  '--lakehouse.rest.auth.tokens[0]=root' --lakehouse.rest.optimization.scheduler-enabled=false) >"$tmp/server.log" 2>&1 &
pid=$!
trap 'kill "$pid" 2>/dev/null || true; wait "$pid" || true' EXIT
echo "Local maintenance directory $tmp"
for i in {1..120}; do
  kill -0 "$pid"
  if curl -fs --noproxy '*' -H 'Authorization: Bearer root' "http://127.0.0.1:$port/api/management/v1/catalogs" >/dev/null; then break; fi
  sleep 1
done
kill -0 "$pid"
curl -fsS --noproxy '*' -H 'Authorization: Bearer root' "http://127.0.0.1:$port/api/management/v1/catalogs" >/dev/null
failed=0
for v in ${SPARK_VERSIONS:-3.5 4.1}; do
  case "$v" in 3.5|4.1) ;; *) exit 2 ;; esac
  echo "Spark $v"
  mvn -o -B -ntp -pl ":lakehouse-rest-spark-$v",:lakehouse-rest-optimizer -am test \
    -Dsurefire.failIfNoSpecifiedTests=false -Dtest=TokenSourceTests,PaimonProceduresTests
  python3 - "$v" >"$args" <<'PYTHON'
from pathlib import Path
import os, re, sys, xml.etree.ElementTree as ET
spark = Path("lakehouse-rest-spark")
reports = spark / ("lakehouse-rest-spark-" + sys.argv[1]) / "target/surefire-reports"
report, = reports.glob("TEST-*.TokenSourceTests.xml")
cp = ET.parse(report).find(".//property[@name='java.class.path']").get("value")
for flag in re.findall(r"--add-opens=[^\s<]+", (spark/"pom.xml").read_text()):
    print(flag)
print("-Dspark.master=local[2] -Dspark.ui.enabled=false -Dspark.sql.shuffle.partitions=2")
paths = ["lakehouse-rest-optimizer/target/" + name for name in ("test-classes", "classes")]
paths.append("lakehouse-rest-spring-parent/lakehouse-rest-scan-kernel/target/classes")
print('-cp "' + os.pathsep.join([str(Path(p).resolve()) for p in paths] + [cp]) + '"')
print("io.github.melin.lakehouse.rest.optimizer.MaintenanceLiveTests")
PYTHON
  for format in ${FORMATS:-PAIMON ICEBERG LANCE}; do
    case "$format" in PAIMON|ICEBERG|LANCE) ;; *) exit 2 ;; esac
    kill -0 "$pid"
    echo "Testing $v $format"
    run_dir=$(mktemp -d "$tmp/run.XXXXXX")
    code=0
    (cd "$run_dir" && "$JAVA_HOME/bin/java" -Dmaintenance.port="$port" -Dmaintenance.crash=true @"$args" "$format") || code=$?
    if [[ "$code" != 73 || ! -s "$run_dir/checkpoint.json" ]]; then
      echo "Missing post-cleanup crash checkpoint for $v $format (exit $code)" >&2
      failed=1
      continue
    fi
    (cd "$run_dir" && "$JAVA_HOME/bin/java" -Dmaintenance.port="$port" @"$args" "$format" recover) || failed=1
  done
done
exit "$failed"
