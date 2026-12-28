#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# 真实连接器与执行器共用各版本的 Spark 测试类路径，不混用两个 Scala 二进制版本。
set -euo pipefail
cd "$(dirname "$0")/.."
export SPARK_LOCAL_IP=127.0.0.1
args=$(mktemp)
trap 'rm -f "$args"' EXIT
for v in ${SPARK_VERSIONS:-3.5 4.1}; do
  case "$v" in 3.5|4.1) ;; *) exit 2 ;; esac
  echo "Spark $v"
  mvn -o -B -ntp -pl ":lakehouse-rest-spark-$v",:lakehouse-rest-optimizer -am test \
    -Dsurefire.failIfNoSpecifiedTests=false -Dtest=TokenSourceTests,SensitivityScannerJobTests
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
print("io.github.melin.lakehouse.rest.optimizer.RemoteScanDriver")
PYTHON
  mvn -o -B -ntp -pl :lakehouse-rest-server -am test -Dfrontend.skip=true \
    -Dsurefire.failIfNoSpecifiedTests=false -Dtest=RemoteSensitivityLiveTests -Dscan.driver="$args"
  python3 - <<'PYTHON'
from pathlib import Path
import xml.etree.ElementTree as ET
reports = Path("lakehouse-rest-spring-parent/lakehouse-rest-server/target/surefire-reports")
report, = reports.glob("TEST-*.RemoteSensitivityLiveTests.xml")
suite = ET.parse(report).getroot()
assert suite.get("tests") == "3" and suite.get("skipped") == "0"
PYTHON
done
