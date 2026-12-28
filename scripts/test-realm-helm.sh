#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# 本地渲染，不访问 Kubernetes。
set -euo pipefail
cd "$(dirname "$0")/.."
chart=deploy/helm/lakehouse-catalog
base=(--set-string image=example.invalid/catalog:test,existingSecret=test)
member=(--set-string realm.mode=MEMBER,realm.key=TEAM_A,realm.gatewayHost=a.catalog.test,realm.owner=11111111-1111-4111-8111-111111111111-2,realm.tlsSecret=a-tls)
render() { helm template example "$chart" "${base[@]}" "$@"; }
reject() { if render "$@" >/dev/null 2>&1; then echo "unexpected success $*" >&2;exit 1;fi; }
helm lint "$chart" "${base[@]}" --set warehouseClaim=data
single=$(render --set warehouseClaim=data)
[[ "$single" == *'port: 8080'* && "$single" == *'mode=SINGLE'* && "$single" != *NetworkPolicy* ]]
control=$(render --set realm.mode=CONTROL)
[[ "$control" == *'ingress: []'* && "$control" != *persistentVolumeClaim* && "$control" == *REALM_OPERATOR_TOKEN* ]]
tenant=$(render "${member[@]}" --set warehouseClaim=data)
[[ "$tenant" == *'port: 8443'* && "$tenant" == *'realm-roots['* && "$tenant" == *REALM_REGISTRY_PASSWORD* && "$tenant" != *REALM_OPERATOR_TOKEN* ]]
cloud=$(render "${member[@]}" --set realm.warehouse=s3://example/team-a,realm.allocationsSecret=roots)
[[ "$cloud" == *'/run/allocations/roots.yaml'* && "$cloud" != *persistentVolumeClaim* ]]
reject --set realm.mode=UNKNOWN
reject --set realm.mode=CONTROL,warehouseClaim=data
reject --set realm.mode=MEMBER
reject "${member[@]}" --set-string warehouseClaim=data,realm.key=DEFAULT
reject "${member[@]}" --set-string warehouseClaim=data,realm.gatewayHost=a.test:443
reject "${member[@]}" --set-string warehouseClaim=data,realm.owner=1
reject "${member[@]}" --set-string warehouseClaim=data,realm.tlsSecret=
reject "${member[@]}" --set-string realm.warehouse=s3://example/team-a
reject "${member[@]}" --set-string warehouseClaim=data,realm.warehouse=s3://example/team-a
echo "Realm Helm checks passed"
