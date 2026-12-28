#!/bin/bash
# SPDX-License-Identifier: Apache-2.0
# 生成 MySQL 建表语句并安装到 sql/schema-mysql.sql。
#
# 为什么要有这个脚本：DDL 必须与实体一致，手工维护 29 张表迟早会漂移。
# 建表语句由 Hibernate 依据实体元数据生成（见 MysqlDdlGeneratorTests），
# 本脚本只负责补文件头、落到交付路径，并把「是否发生变化」告诉调用者。
#
# 本文件是「给人执行的全量快照」，**不是**应用启动时用的那一份：
# 启动迁移走 jar 里 classpath 上的 db/migration/mysql/V1__baseline.sql，
# 它由 scripts/gen-flyway-baseline.py 从本文件**纯派生**出来。
# 因此改了实体要**依次**跑两个脚本：
#   ./scripts/gen-mysql-ddl.sh && python3.11 scripts/gen-flyway-baseline.py
# 只跑第一个，启动时 Flyway 建的还是旧结构（第二份脚本的 --check 能发现漂移）。
#
# 用法：
#   ./scripts/gen-mysql-ddl.sh              # 生成并覆盖 sql/schema-mysql.sql
#   OUT=/tmp/x.sql ./scripts/gen-mysql-ddl.sh
#
# 前置：JDK 17（与其它构建脚本一致）；系统 mvn（3.9+）。
#   本仓库**没有** Maven Wrapper（见 AGENTS.md），因此这里用 mvn。
#   需要附加 Maven 参数（例如离线环境里覆盖 paimon.version）时用 MVN_ARGS：
#     MVN_ARGS=-Dpaimon.version=2.0.0 ./scripts/gen-mysql-ddl.sh
set -eu

ROOT=$(cd "$(dirname "$0")/.." && pwd)
OUT=${OUT:-$ROOT/sql/schema-mysql.sql}
# 建库语句里的库名，需要与 spring.datasource.url 中的库名一致
DB_NAME=${DB_NAME:-lakehouse_catalog}
export JAVA_HOME=${JAVA_HOME:-/Library/Java/JavaVirtualMachines/jdk-17.jdk/Contents/Home}
MVN=${MVN:-mvn}
MVN_ARGS=${MVN_ARGS:-}

GENERATED=$(mktemp -t paimon-mysql-schema.XXXXXX.sql)
TARGET=$(mktemp -t paimon-mysql-schema-final.XXXXXX.sql)
trap 'rm -f "$GENERATED" "$TARGET"' EXIT

echo "== 由实体元数据生成 MySQL DDL =="
cd "$ROOT" || exit 1
# -Dfrontend.skip=true：只为了跑一个测试类，没必要连前端一起构建；
#   受限沙箱里 npm ci 还会因为「一次删 >100 个文件」被拒而直接失败（AGENTS.md 第 8 节陷阱 8）。
# -am：实体分散在 core 与 server 两个模块。不带它，server 用的是本地仓库里上次 install
#   的那份 core，改了 core 实体却忘了 install → 生成的 DDL 悄悄少列/少表。
"$MVN" -o -pl :lakehouse-rest-server -am test \
  -Dfrontend.skip=true \
  -Dtest=MysqlDdlGeneratorTests \
  -Dsurefire.failIfNoSpecifiedTests=false \
  "-Dmysql.ddl.output=$GENERATED" \
  $MVN_ARGS \
  -q

if [ ! -s "$GENERATED" ]; then
  echo "未生成 DDL：$GENERATED"
  exit 1
fi

# 文件头固定，便于读者知道这是生成物以及如何重新生成
cat >"$TARGET" <<'HEADER'
-- LakeHouse Catalog Server 元数据表结构（MySQL 8.0）
--
-- 本文件由 scripts/gen-mysql-ddl.sh 从 JPA 实体元数据生成，请勿手工修改：
-- 手工改动会在下次生成时丢失，需要改结构请改实体后重新生成。
--
-- 应用方式（库不存在时会一并创建，库名可用 DB_NAME=... 重新生成来改）：
--   mysql -h 127.0.0.1 -u root -p < sql/schema-mysql.sql
--
-- 这份文件是「给人手工重建空库」用的快照。应用**正常启动不需要执行它**：
-- 库结构由 Flyway 在启动时应用 jar 里的 db/migration/mysql/V1__baseline.sql，
-- 那是从本文件纯派生出来的同一份结构（scripts/gen-flyway-baseline.py）。
--
-- 几点说明：
--   - 库、表都必须使用 utf8mb4，否则中文标识符与 JSON 文本会乱码；
--   - 本文件用于初始化空库，重复执行会因表已存在而失败；要重建请先 drop database；
--   - 应用启动时的 ddl-auto 是 validate：迁移后的库与实体不一致时会直接启动失败，
--     而不是悄悄改表。升级代码时**不要改本文件对应的 V1**（checksum 会变，
--     已应用过 V1 的库将拒绝启动），要新增 V2__xxx.sql 增量；
--   - 唯一约束里的 locator_hash / spec_hash 是定长 SHA-256 摘要：
--     MySQL 的索引键上限是 3072 字节（utf8mb4 下 768 字符），
--     而命名空间路径与分区 spec 的长度没有上界，直接用原文建唯一索引会被
--     ERROR 1071 拒绝。原文字段仍然保留，供等值查询使用；
--   - 表与列的注释来自实体的 @Table(comment = ...) / @Column(comment = ...)，
--     要改注释请改实体：改这个文件会在下次生成时丢失。
--
HEADER

cat >>"$TARGET" <<SQL
CREATE DATABASE IF NOT EXISTS \`${DB_NAME}\`
  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;

USE \`${DB_NAME}\`;

SQL

# Hibernate 的脚本输出以空行开头，去掉它，让文件头与首个建表语句之间不留空档
sed '/./,$!d' "$GENERATED" >>"$TARGET"

# 追加无法从实体列推断的级联约束和初始化记录。
cat "$ROOT/scripts/schema-supplement.sql" >>"$TARGET"

# V22 的单域列由数据库维护。物理表名来自当前 Hibernate 快照。
awk 'tolower($1) == "create" && tolower($2) == "table" && $3 != "lakehouse_realm" {
    print "alter table " $3 " add column realm_id bigint default 1 not null check (realm_id = 1);"
}' "$GENERATED" >>"$TARGET"
echo "insert into lakehouse_realm (realm_id, instance_id, realm_key, realm_revision, state_value) values (1, uuid(), 'DEFAULT', 1, 'ACTIVE');" >>"$TARGET"

mkdir -p "$(dirname "$OUT")"
if [ -f "$OUT" ] && cmp -s "$OUT" "$TARGET"; then
  echo "无变化：$OUT"
else
  cp "$TARGET" "$OUT"
  # mktemp 建的是 0600，首次落盘（$OUT 不存在时）会把这份权限带过去，
  # 结果是交付文件在仓库里不可读。显式改回常规权限。
  chmod 644 "$OUT"
  echo "已写入：$OUT"
fi
# Hibernate 格式化后的语句带缩进，因此匹配前导空白
echo "建表语句 $(grep -cE '^[[:space:]]*create table' "$OUT") 条，唯一约束 $(grep -cE 'add constraint' "$OUT") 条，索引 $(grep -cE '^[[:space:]]*create index' "$OUT") 条"
