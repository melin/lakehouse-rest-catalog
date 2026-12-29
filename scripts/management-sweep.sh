#!/bin/bash
# Polaris Management API 全量验收：覆盖规格中全部 33 个 operation。
#
# 用法：
#   BASE=http://127.0.0.1:8080 ./scripts/management-sweep.sh
#
# 说明：
#   - 路径与请求体形状取自 Paimon 官方 REST Management API（spec/rest-management-open-api.yaml）
#     与 legacy 扩展端点的既有实现；Polaris 那份规格已从仓库移除；
#   - 脚本会创建并清理 catalog mgmt 及其下的主体与角色，
#     因此要求目标实例上不存在名为 mgmt 的 catalog；
#   - 每行格式为 <标记>[实际状态码/期望状态码] 说明 响应片段。
set -u
B=${BASE:-http://127.0.0.1:8080}
M=$B/api/management/v1
V1=$B/v1/${PREFIX:-paimon}
J='Content-Type: application/json'
PY=/Users/melin/.workbuddy/binaries/python/versions/3.13.12/bin/python3

TMPD=$(mktemp -d)
trap 'rm -rf "$TMPD"' EXIT
BODY="$TMPD/body.txt"
pass=0
fail=0

hit() { # hit <期望状态码> <说明> <curl 参数...>
  local want="$1"; shift
  local label="$1"; shift
  local code
  code=$(curl -s --noproxy '*' -o "$BODY" -w '%{http_code}' "$@" 2>/dev/null)
  local mark="ok "
  if [ "$code" = "$want" ]; then pass=$((pass + 1)); else mark="!! "; fail=$((fail + 1)); fi
  printf '%s[%s/%s] %-62s %s\n' "$mark" "$code" "$want" "$label" "$(head -c 110 "$BODY")"
}
ok() { hit "$@"; }

# 从上一个响应体里取字段
field() { $PY -c "import json,sys;d=json.load(open(sys.argv[1]));print(d$1)" "$BODY" 2>/dev/null; }

# 从指定 URL 取字段，不受上一条响应影响
fetch() { curl -s --noproxy '*' "$1" | $PY -c "import json,sys;print(json.load(sys.stdin)$2)" 2>/dev/null; }

echo "========== 1. catalogs（6 个 operation，含凭据作废） =========="
ok 200 "GET    /catalogs" "$M/catalogs"
ok 201 "POST   /catalogs (mgmt)" -X POST -H "$J" -d '{
  "catalog":{"type":"INTERNAL","name":"mgmt","properties":{"owner":"qa"},
             "storageConfigInfo":{"storageType":"FILE","allowedLocations":["file:///tmp/mgmt-warehouse"]}}}' "$M/catalogs"
ok 409 "POST   /catalogs 重复 -> 409" -X POST -H "$J" -d '{
  "catalog":{"type":"INTERNAL","name":"mgmt","properties":{},
             "storageConfigInfo":{"storageType":"FILE","allowedLocations":["file:///tmp/mgmt-warehouse"]}}}' "$M/catalogs"
ok 400 "POST   /catalogs storageType 未知 -> 400" -X POST -H "$J" -d '{
  "catalog":{"type":"INTERNAL","name":"badtype","properties":{},
             "storageConfigInfo":{"storageType":"HDFS","allowedLocations":[]}}}' "$M/catalogs"
ok 200 "GET    /catalogs/mgmt" "$M/catalogs/mgmt"
ok 404 "GET    /catalogs/nope -> 404" "$M/catalogs/nope"
VER=$(fetch "$M/catalogs/mgmt" "['entityVersion']")
echo "     mgmt entityVersion = $VER"
ok 200 "PUT    /catalogs/mgmt (版本匹配)" -X PUT -H "$J" \
  -d "{\"currentEntityVersion\":$VER,\"properties\":{\"tier\":\"gold\"}}" "$M/catalogs/mgmt"
ok 409 "PUT    /catalogs/mgmt 版本不符 -> 409" -X PUT -H "$J" \
  -d '{"currentEntityVersion":9999,"properties":{"tier":"silver"}}' "$M/catalogs/mgmt"
ok 200 "PUT    /catalogs/mgmt storageConfigInfo 更新仓库" -X PUT -H "$J" \
  -d "{\"currentEntityVersion\":$(($VER+1)),\"storageConfigInfo\":{\"storageType\":\"FILE\",\"allowedLocations\":[\"file:///tmp/mgmt-warehouse2\"]}}" \
  "$M/catalogs/mgmt"
echo "     管理面改过的仓库应同步到 catalog 面："
ok 200 "GET    /v1/mgmt 侧的 catalog 发现" "$B/v1/config?warehouse=mgmt"

# 凭据作废：清的是缓存，不是资源，所以连调两次都该是 200（条目数会不同）。
# 回执必须带 alreadyIssuedStillWork=true —— 云侧没有按 token 吊销的 API，
# 这个值等于在接口层面承认「已经发出去的票还在外面」。
ok 200 "POST   /catalogs/mgmt/credentials/revoke" -X POST -H "$J" "$M/catalogs/mgmt/credentials/revoke"
ok 404 "POST   /catalogs/nope/credentials/revoke -> 404" -X POST -H "$J" "$M/catalogs/nope/credentials/revoke"
REVOKE_JSON=$(curl -s --noproxy '*' -X POST -H "$J" "$M/catalogs/mgmt/credentials/revoke")
case "$REVOKE_JSON" in
  *'"alreadyIssuedStillWork":true'*) pass=$((pass + 1)); printf 'ok  %s\n' "[--/--] 作废回执声明已发出的票仍然有效" ;;
  *) fail=$((fail + 1)); printf '!!  %s\n' "[--/--] 作废回执形状不符 -> $REVOKE_JSON" ;;
esac

echo "========== 1b. storageConfigInfo 六种存储类型 =========="
ok 201 "POST   /catalogs (S3 全字段)" -X POST -H "$J" -d '{
  "catalog":{"type":"INTERNAL","name":"s3-demo","properties":{"owner":"qa"},
   "storageConfigInfo":{"storageType":"S3","allowedLocations":["s3://analytics-bucket/warehouse/"],
     "roleArn":"arn:aws:iam::123456789001:role/polaris-s3","externalId":"external-id-1234",
     "userArn":"arn:aws:iam::123456789001:user/polaris","region":"ap-east-1",
     "endpoint":"https://s3.example.com:1234","stsEndpoint":"https://sts.example.com:1234",
     "endpointInternal":"https://s3.internal.example.com:1234","pathStyleAccess":true,
     "stsUnavailable":false,"kmsUnavailable":false,
     "encryptionKeys":["arn:aws:kms:ap-east-1:1:key/enc"],
     "decryptionKeys":["arn:aws:kms:ap-east-1:1:key/dec"]}}}' "$M/catalogs"
ok 200 "GET    /catalogs/s3-demo（S3 字段应原样回读）" "$M/catalogs/s3-demo"
S3_JSON=$(curl -s --noproxy '*' "$M/catalogs/s3-demo")
for f in roleArn externalId userArn region endpoint stsEndpoint endpointInternal pathStyleAccess; do
  case "$S3_JSON" in
    *"\"$f\""*) pass=$((pass + 1)); printf 'ok  %s\n' "[--/--] 回读含 $f" ;;
    *) fail=$((fail + 1)); printf '!!  %s\n' "[--/--] 回读缺 $f -> $S3_JSON" ;;
  esac
done
case "$S3_JSON" in
  *'"tenantId"'*|*'"gcsServiceAccount"'*)
    fail=$((fail + 1)); printf '!!  %s\n' "[--/--] S3 配置不应带出其它类型字段 -> $S3_JSON" ;;
  *) pass=$((pass + 1)); printf 'ok  %s\n' "[--/--] S3 配置不带其它类型字段" ;;
esac
ok 201 "POST   /catalogs (AZURE 全字段)" -X POST -H "$J" -d '{
  "catalog":{"type":"INTERNAL","name":"az-demo","properties":{},
   "storageConfigInfo":{"storageType":"AZURE",
     "allowedLocations":["abfss://container@account.blob.core.windows.net/warehouse/"],
     "tenantId":"72f988bf-86f1-41af-91ab-2d7cd011db47","multiTenantAppName":"polaris-multitenant",
     "consentUrl":"https://login.microsoftonline.com/tenant/adminconsent","hierarchical":true}}}' "$M/catalogs"
ok 400 "POST   /catalogs AZURE 缺 tenantId -> 400" -X POST -H "$J" -d '{
  "catalog":{"type":"INTERNAL","name":"az-bad","properties":{},
   "storageConfigInfo":{"storageType":"AZURE","allowedLocations":["abfss://c@a/"]}}}' "$M/catalogs"
ok 201 "POST   /catalogs (GCS 全字段)" -X POST -H "$J" -d '{
  "catalog":{"type":"INTERNAL","name":"gcs-demo","properties":{},
   "storageConfigInfo":{"storageType":"GCS","allowedLocations":["gs://demo-lake/warehouse/"],
     "gcsServiceAccount":"{\"type\":\"service_account\",\"project_id\":\"demo\"}"}}}' "$M/catalogs"
# OBS / OSS 是本工程超出规格的扩展取值，单独验一遍：它们最容易出的错是
# 「被当成 S3 兼容存储而放行其它类型的字段」，所以除了回读，还要断言不串族。
ok 201 "POST   /catalogs (OBS 全字段)" -X POST -H "$J" -d '{
  "catalog":{"type":"INTERNAL","name":"obs-demo","properties":{},
   "storageConfigInfo":{"storageType":"OBS","allowedLocations":["obs://analytics-bucket/warehouse/"],
     "endpoint":"obs.cn-north-4.myhuaweicloud.com","stsUnavailable":false}}}' "$M/catalogs"
OBS_JSON=$(curl -s --noproxy '*' "$M/catalogs/obs-demo")
for pat in '"storageType":"OBS"' 'obs.cn-north-4.myhuaweicloud.com'; do
  case "$OBS_JSON" in
    *"$pat"*) pass=$((pass + 1)); printf 'ok  %s\n' "[--/--] OBS 回读含 $pat" ;;
    *) fail=$((fail + 1)); printf '!!  %s\n' "[--/--] OBS 回读缺 $pat -> $OBS_JSON" ;;
  esac
done
case "$OBS_JSON" in
  *'"accessKeyId"'*|*'"tenantId"'*|*'"roleArn"'*)
    fail=$((fail + 1)); printf '!!  %s\n' "[--/--] OBS 配置不应带出其它类型字段 -> $OBS_JSON" ;;
  *) pass=$((pass + 1)); printf 'ok  %s\n' "[--/--] OBS 配置不带其它类型字段" ;;
esac
ok 201 "POST   /catalogs (OSS 全字段)" -X POST -H "$J" -d '{
  "catalog":{"type":"INTERNAL","name":"oss-demo","properties":{},
   "storageConfigInfo":{"storageType":"OSS","allowedLocations":["oss://analytics-bucket/warehouse/"],
     "endpoint":"oss-cn-hangzhou.aliyuncs.com"}}}' "$M/catalogs"
OSS_JSON=$(curl -s --noproxy '*' "$M/catalogs/oss-demo")
for pat in '"storageType":"OSS"' 'oss-cn-hangzhou.aliyuncs.com'; do
  case "$OSS_JSON" in
    *"$pat"*) pass=$((pass + 1)); printf 'ok  %s\n' "[--/--] OSS 回读含 $pat" ;;
    *) fail=$((fail + 1)); printf '!!  %s\n' "[--/--] OSS 回读缺 $pat -> $OSS_JSON" ;;
  esac
done
ok 400 "POST   /catalogs allowedLocations 含空串 -> 400" -X POST -H "$J" -d '{
  "catalog":{"type":"INTERNAL","name":"blank-loc","properties":{},
   "storageConfigInfo":{"storageType":"FILE","allowedLocations":["file:///tmp/ok","   "]}}}' "$M/catalogs"
ok 400 "POST   /catalogs 缺 storageType -> 400" -X POST -H "$J" -d '{
  "catalog":{"type":"INTERNAL","name":"no-type","properties":{},
   "storageConfigInfo":{"allowedLocations":["file:///tmp/wh"]}}}' "$M/catalogs"
# 存储位置必须真的传导到数据面：新建的库要落在新位置之下
S3VER=$(fetch "$M/catalogs/s3-demo" "['entityVersion']")
ok 200 "PUT    /catalogs/s3-demo 换成 GCS" -X PUT -H "$J" \
  -d "{\"currentEntityVersion\":$S3VER,\"storageConfigInfo\":{\"storageType\":\"GCS\",\"allowedLocations\":[\"gs://moved-bucket/warehouse/\"],\"gcsServiceAccount\":\"{}\"}}" \
  "$M/catalogs/s3-demo"
ok 200 "POST   /v1/s3-demo/databases（换存储后建库）" -X POST -H "$J" \
  -d '{"name":"after_switch","options":{}}' "$B/v1/s3-demo/databases"
GW=$(curl -s --noproxy '*' "$B/v1/s3-demo/databases/after_switch")
case "$GW" in
  *'gs://moved-bucket/warehouse/after_switch.db'*)
    pass=$((pass + 1)); printf 'ok  %s\n' "[--/--] 库位置跟着存储一起换到 gs://moved-bucket/" ;;
  *) fail=$((fail + 1)); printf '!!  %s\n' "[--/--] 库位置未跟随新存储 -> $GW" ;;
esac
ok 204 "DELETE /catalogs/s3-demo" -X DELETE "$M/catalogs/s3-demo"
ok 204 "DELETE /catalogs/az-demo" -X DELETE "$M/catalogs/az-demo"
ok 204 "DELETE /catalogs/gcs-demo" -X DELETE "$M/catalogs/gcs-demo"
ok 204 "DELETE /catalogs/obs-demo" -X DELETE "$M/catalogs/obs-demo"
ok 204 "DELETE /catalogs/oss-demo" -X DELETE "$M/catalogs/oss-demo"

echo "========== 2. principals（11 个 operation，sync 见第 5 组） =========="
ok 201 "POST   /principals (alice)" -X POST -H "$J" \
  -d '{"principal":{"name":"alice","properties":{"dept":"data"}}}' "$M/principals"
SECRET=$(field "['credentials']['clientSecret']")
CLIENT=$(field "['credentials']['clientId']")
echo "     clientId=${CLIENT:0:8}… clientSecret=${SECRET:0:6}…（明文仅此一次）"
ok 409 "POST   /principals 重复 -> 409" -X POST -H "$J" \
  -d '{"principal":{"name":"alice"}}' "$M/principals"
ok 201 "POST   /principals (bob)" -X POST -H "$J" \
  -d '{"principal":{"name":"bob"}}' "$M/principals"
ok 200 "GET    /principals" "$M/principals"
ok 200 "GET    /principals/alice" "$M/principals/alice"
ok 404 "GET    /principals/nope -> 404" "$M/principals/nope"
AVER=$(fetch "$M/principals/alice" "['entityVersion']")
ok 200 "PUT    /principals/alice" -X PUT -H "$J" \
  -d "{\"currentEntityVersion\":$AVER,\"properties\":{\"dept\":\"science\"}}" "$M/principals/alice"
ok 409 "PUT    /principals/alice 版本不符 -> 409" -X PUT -H "$J" \
  -d '{"currentEntityVersion":9999,"properties":{}}' "$M/principals/alice"
ok 400 "PUT    /principals/alice 缺 currentEntityVersion -> 400" -X PUT -H "$J" \
  -d '{"properties":{}}' "$M/principals/alice"
ok 200 "POST   /principals/alice/rotate" -X POST "$M/principals/alice/rotate"
ok 200 "POST   /principals/alice/reset（服务端生成）" -X POST -H "$J" -d '{}' "$M/principals/alice/reset"
ok 200 "POST   /principals/bob/reset（指定 clientId/secret）" -X POST -H "$J" \
  -d '{"clientId":"bob-fixed-id","clientSecret":"bob-fixed-secret"}' "$M/principals/bob/reset"
ok 404 "POST   /principals/nope/reset -> 404" -X POST -H "$J" -d '{}' "$M/principals/nope/reset"

echo "========== 3. principal roles（6 个 operation） =========="
ok 201 "POST   /principal-roles (data_engineer)" -X POST -H "$J" \
  -d '{"principalRole":{"name":"data_engineer","properties":{"tier":"1"}}}' "$M/principal-roles"
ok 409 "POST   /principal-roles 重复 -> 409" -X POST -H "$J" \
  -d '{"principalRole":{"name":"data_engineer"}}' "$M/principal-roles"
ok 201 "POST   /principal-roles (service_admin)" -X POST -H "$J" \
  -d '{"principalRole":{"name":"service_admin"}}' "$M/principal-roles"
ok 200 "GET    /principal-roles" "$M/principal-roles"
ok 200 "GET    /principal-roles/data_engineer" "$M/principal-roles/data_engineer"
ok 404 "GET    /principal-roles/nope -> 404" "$M/principal-roles/nope"
RVER=$(fetch "$M/principal-roles/data_engineer" "['entityVersion']")
ok 200 "PUT    /principal-roles/data_engineer" -X PUT -H "$J" \
  -d "{\"currentEntityVersion\":$RVER,\"properties\":{\"tier\":\"2\"}}" "$M/principal-roles/data_engineer"
ok 200 "GET    /principal-roles/data_engineer/principals（尚无人持有）" "$M/principal-roles/data_engineer/principals"

echo "========== 4. 主体 ← principal role 授予 =========="
ok 201 "PUT    /principals/alice/principal-roles" -X PUT -H "$J" \
  -d '{"principalRole":{"name":"data_engineer"}}' "$M/principals/alice/principal-roles"
ok 201 "PUT    重复授予（幂等）" -X PUT -H "$J" \
  -d '{"principalRole":{"name":"data_engineer"}}' "$M/principals/alice/principal-roles"
ok 400 "PUT    缺 principalRole.name -> 400" -X PUT -H "$J" -d '{}' "$M/principals/alice/principal-roles"
ok 404 "PUT    未知角色 -> 404" -X PUT -H "$J" \
  -d '{"principalRole":{"name":"ghost"}}' "$M/principals/alice/principal-roles"
ok 200 "GET    /principals/alice/principal-roles" "$M/principals/alice/principal-roles"
ok 200 "GET    /principal-roles/data_engineer/principals（应含 alice）" "$M/principal-roles/data_engineer/principals"

echo "========== 5. 组映射与手动同步（5 + 1 个 operation） =========="
ok 201 "POST   /group-mappings (data → data_engineer)" -X POST -H "$J" \
  -d '{"group":"data","role":"data_engineer"}' "$M/group-mappings"
GMID=$(field "['id']")
ok 409 "POST   同一组同一角色重复 -> 409" -X POST -H "$J" \
  -d '{"group":"data","role":"data_engineer"}' "$M/group-mappings"
ok 404 "POST   映射到不存在的角色 -> 404" -X POST -H "$J" \
  -d '{"group":"data","role":"ghost"}' "$M/group-mappings"
ok 400 "POST   缺 group -> 400" -X POST -H "$J" \
  -d '{"role":"data_engineer"}' "$M/group-mappings"
ok 200 "GET    /group-mappings" "$M/group-mappings"
ok 200 "GET    ?group=dat（包含匹配）" "$M/group-mappings?group=dat"
ok 200 "POST   /group-mappings/preview（不写库）" -X POST -H "$J" \
  -d '{"groups":["data","ops"]}' "$M/group-mappings/preview"
GMVER=$(fetch "$M/group-mappings" "['mappings'][0]['entityVersion']")
ok 200 "PUT    /group-mappings/{id}（停用）" -X PUT -H "$J" \
  -d "{\"currentEntityVersion\":$GMVER,\"enabled\":false}" "$M/group-mappings/$GMID"
ok 409 "PUT    版本不符 -> 409" -X PUT -H "$J" \
  -d '{"currentEntityVersion":9999,"enabled":true}' "$M/group-mappings/$GMID"
ok 400 "POST   /principals/bob/sync 缺 groups -> 400" -X POST -H "$J" \
  -d '{}' "$M/principals/bob/sync"
ok 200 "POST   /principals/bob/sync（幂等）" -X POST -H "$J" \
  -d '{"groups":["data"]}' "$M/principals/bob/sync"
ok 404 "POST   /principals/nope/sync -> 404" -X POST -H "$J" \
  -d '{"groups":[]}' "$M/principals/nope/sync"

echo "========== 6. 权限端点（官方 /v1/{prefix}/permissions） =========="
P="$B/v1/mgmt/permissions"
ok 201 "POST   grant CATALOG_ALL/SELECT -> role:data_engineer" -X POST -H "$J" \
  -d '{"resource":{"type":"CATALOG_ALL"},"access":"SELECT","principal":"role:data_engineer"}' "$P/grant"
ok 201 "POST   重复授予（幂等覆盖）" -X POST -H "$J" \
  -d '{"resource":{"type":"CATALOG_ALL"},"access":"SELECT","principal":"role:data_engineer"}' "$P/grant"
ok 201 "POST   grant DATABASE/CREATETABLE" -X POST -H "$J" \
  -d '{"resource":{"type":"DATABASE","database":"silver"},"access":"CREATETABLE","principal":"user:alice"}' \
  "$P/grant"
ok 201 "POST   grant TABLE/UPDATE" -X POST -H "$J" \
  -d '{"resource":{"type":"TABLE","database":"silver","table":"orders"},"access":"UPDATE","principal":"user:alice"}' \
  "$P/grant"
ok 200 "GET    ?principal=role:data_engineer" "$P?principal=role:data_engineer"
ok 200 "GET    ?resourceType=DATABASE" "$P?resourceType=DATABASE"
ok 400 "POST   access 与资源类型不匹配 -> 400" -X POST -H "$J" \
  -d '{"resource":{"type":"TABLE","database":"a","table":"t"},"access":"CREATETABLE","principal":"user:x"}' \
  "$P/grant"
db_metadata='{"resource":{"type":"DATABASE_ALL","database":"silver"},"access":"DESCRIBE","principal":"user:alice"}'
ok 201 "POST   grant DATABASE_ALL/DESCRIBE" -X POST -H "$J" -d "$db_metadata" "$P/grant"
ok 201 "POST   revoke DATABASE_ALL/DESCRIBE" -X POST -H "$J" -d "$db_metadata" "$P/revoke"
ok 400 "POST   DATABASE_ALL 不允许 CREATETABLE -> 400" -X POST -H "$J" \
  -d '{"resource":{"type":"DATABASE_ALL","database":"silver"},"access":"CREATETABLE","principal":"user:alice"}' \
  "$P/grant"
ok 400 "POST   缺 principal -> 400" -X POST -H "$J" \
  -d '{"resource":{"type":"CATALOG_ALL"},"access":"SELECT"}' "$P/grant"
ok 201 "POST   revoke TABLE/UPDATE" -X POST -H "$J" \
  -d '{"resource":{"type":"TABLE","database":"silver","table":"orders"},"access":"UPDATE","principal":"user:alice"}' \
  "$P/revoke"
ok 201 "POST   revoke 不存在的授权（幂等）" -X POST -H "$J" \
  -d '{"resource":{"type":"VIEW","database":"silver","view":"v"},"access":"SELECT","principal":"user:alice"}' \
  "$P/revoke"

echo "========== 7. 清理（删除 204 语义） =========="
ok 204 "DELETE /group-mappings/{id}（已同步的成员关系保留）" -X DELETE "$M/group-mappings/$GMID"
ok 404 "DELETE 重复删除 -> 404" -X DELETE "$M/group-mappings/$GMID"
# 删除映射不会回收已授出的角色；Bob 那份 IDP 来源的成员关系要显式清掉，
# 否则下一步删 principal role 时会挂在上面
ok 200 "POST   /principals/bob/sync（组清空 → 撤 IDP 角色）" -X POST -H "$J" \
  -d '{"groups":[]}' "$M/principals/bob/sync"
ok 204 "DELETE /principals/alice/principal-roles/data_engineer" -X DELETE \
  "$M/principals/alice/principal-roles/data_engineer"
ok 404 "DELETE 重复撤销 -> 404" -X DELETE \
  "$M/principals/alice/principal-roles/data_engineer"
ok 204 "DELETE /principal-roles/data_engineer" -X DELETE "$M/principal-roles/data_engineer"
ok 204 "DELETE /principal-roles/service_admin" -X DELETE "$M/principal-roles/service_admin"
ok 204 "DELETE /principals/alice" -X DELETE "$M/principals/alice"
ok 204 "DELETE /principals/bob" -X DELETE "$M/principals/bob"
ok 204 "DELETE /catalogs/mgmt（级联，规格 204）" -X DELETE "$M/catalogs/mgmt"
ok 404 "GET    /catalogs/mgmt（已删除）-> 404" "$M/catalogs/mgmt"

echo "========== 8. 两套 API 并存 =========="
ok 200 "GET    /v1/config（管理 API 不影响 catalog API）" "$B/v1/config"
# 两份规格副本不再随服务端分发（在仓库根 spec/ 下），静态路径应为 404。
ok 404 "GET    /rest-catalog-open-api.yaml（已不下发）" "$B/rest-catalog-open-api.yaml"
ok 404 "GET    /polaris-management-service.yml（已不下发）" "$B/polaris-management-service.yml"

echo
printf '通过 %d 项，失败 %d 项\n' "$pass" "$fail"
[ "$fail" -eq 0 ]
