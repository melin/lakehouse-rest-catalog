#!/bin/sh
# SPDX-License-Identifier: Apache-2.0
set -eu

BASE_DIR=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
cd "$BASE_DIR"

if [ -f conf/env.sh ]; then
    . ./conf/env.sh
fi

if [ -n "${JAVA_HOME:-}" ]; then
    JAVA="$JAVA_HOME/bin/java"
else
    JAVA=java
fi

settings=$("$JAVA" -XshowSettings:properties -version 2>&1) || {
    printf '%s\n' "$settings" >&2
    exit 1
}
java_version=$(printf '%s\n' "$settings" | awk '$1 == "java.specification.version" && $2 == "=" { print $3; exit }')
if [ "$java_version" != 17 ]; then
    printf '需要 JDK 17，当前 Java 版本为 %s。请设置 JAVA_HOME。\n' "${java_version:-未知}" >&2
    exit 1
fi

exec "$JAVA" -jar lib/lakehouse-rest-server.jar \
    --spring.config.additional-location=optional:file:./conf/ "$@"
