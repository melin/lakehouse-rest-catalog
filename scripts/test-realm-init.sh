#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# 仅创建回环端口和临时数据库，不读取已有集群配置。
set -euo pipefail
cd "$(dirname "$0")/.."
jar=${1:?pass server JAR}
dbid=
trap 'if [[ -n "$dbid" ]]; then docker rm -fv "$dbid" >/dev/null; fi' EXIT
export REALM_DBA_PASSWORD=$(openssl rand -hex 24)
export LAKEHOUSE_DB_PASSWORD=$(openssl rand -hex 24)
export LAKEHOUSE_DB_USERNAME=realmapp
export POSTGRES_PASSWORD=$REALM_DBA_PASSWORD MYSQL_ROOT_PASSWORD=$REALM_DBA_PASSWORD
run() { python3 scripts/realm.py init --jar "$jar" --database "$1" --mode "$2" --legacy legacy; }
for engine in mysql postgresql; do
    if [[ $engine = mysql ]]; then
        export REALM_DBA_USER=root
        port=3306
        dbid=$(docker run -d --tmpfs /var/lib/mysql:rw,size=768m -e MYSQL_ROOT_PASSWORD -e MYSQL_ROOT_HOST=% -p 127.0.0.1::3306 mysql:8.0)
        sql() { docker exec -i "$dbid" sh -c 'MYSQL_PWD=$MYSQL_ROOT_PASSWORD mysql -h127.0.0.1 -uroot -N -B'; }
        ddl="create user 'realmapp'@'%' identified by '$LAKEHOUSE_DB_PASSWORD';
create user 'legacy'@'%' account lock;
create database controlqa; create database memberqa;
grant all on controlqa.* to 'realmapp'@'%'; grant all on memberqa.* to 'realmapp'@'%';"
        opts='?allowPublicKeyRetrieval=true&sslMode=DISABLED'
    else
        export REALM_DBA_USER=postgres
        port=5432
        dbid=$(docker run -d --tmpfs /var/lib/postgresql/data:rw,size=384m -e POSTGRES_PASSWORD -p 127.0.0.1::5432 postgres:16)
        sql() { docker exec -i "$dbid" psql -U postgres -XqAt -v ON_ERROR_STOP=1; }
        ddl="create role realmapp login password '$LAKEHOUSE_DB_PASSWORD';
create role legacy nologin;
create database controlqa owner realmapp; create database memberqa owner realmapp;"
        opts=''
    fi
    for _ in {1..90};do if echo 'select 1;'|sql >/dev/null 2>&1;then break;fi;sleep 1;done
    echo "$ddl"|sql
    external=$(docker port "$dbid" "$port/tcp"|cut -d: -f2)
    for mode in CONTROL MEMBER; do
        name=$(echo "$mode" | tr '[:upper:]' '[:lower:]')qa
        export LAKEHOUSE_DB_URL="jdbc:$engine://127.0.0.1:$external/$name$opts"
        id=$(run "$name" "$mode")
        [[ "$id" = "$(run "$name" "$mode")" ]]
        echo "$engine $mode init and replay OK"
    done
    if run memberqa CONTROL > /dev/null 2>&1; then exit 1; fi
    echo "$engine incompatible mode rejected"
    docker rm -fv "$dbid" >/dev/null
    dbid=
done
