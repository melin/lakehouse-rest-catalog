# Paimon REST Management API 契约

由 `scripts/gen-management-contract.py` 根据 [Paimon 规格](../spec/rest-management-open-api.yaml) 生成。
参数列列出路径与查询参数的组件名。空请求体或空响应体以 — 表示。服务端扩展见[管理 API 概览](management-api-overview.md)。

| 方法 | 路径 | 操作 | 参数 | 请求体 | 成功响应 | 错误码 |
| --- | --- | --- | --- | --- | --- | --- |
| GET | /v1/{prefix}/labels/{entityType}/{entityName} | listLabels | Prefix, LabelEntityType, LabelEntityName, PageToken, MaxResults | — | 200 ListLabelsResponse | 400, 401, 403, 404, 429, 500, 503 |
| POST | /v1/{prefix}/labels/{entityType}/{entityName}/{key} | upsertLabel | Prefix, LabelEntityType, LabelEntityName, LabelKey | UpsertLabelRequest | 200 — | 400, 401, 403, 404, 429, 500, 503 |
| GET | /v1/{prefix}/labels/{entityType}/{entityName}/{key} | getLabel | Prefix, LabelEntityType, LabelEntityName, LabelKey | — | 200 GetLabelResponse | 400, 401, 403, 404, 429, 500, 503 |
| DELETE | /v1/{prefix}/labels/{entityType}/{entityName}/{key} | deleteLabel | Prefix, LabelEntityType, LabelEntityName, LabelKey | — | 200 — | 400, 401, 403, 404, 429, 500, 503 |
| GET | /v1/{prefix}/permissions | listPermissions | Prefix, ResourceTypeQuery, DatabaseQuery, TableQuery, FunctionQuery, ViewQuery, PrincipalQuery, AccessQuery, PageToken, MaxResults | — | 200 ListPermissionsResponse | 400, 401, 403, 404, 429, 500, 503 |
| POST | /v1/{prefix}/permissions/grant | grantPermission | Prefix | GrantPermissionRequest | 200 — | 400, 401, 403, 404, 409, 429, 500, 503 |
| POST | /v1/{prefix}/permissions/revoke | revokePermission | Prefix | RevokePermissionRequest | 200 — | 400, 401, 403, 404, 429, 500, 503 |
| GET | /v1/{prefix}/databases/{database}/tables/{table}/policies | listTablePolicies | Prefix, Database, Table, PolicyTypeQuery, PrincipalQuery, PolicyColumnQuery, PageToken, MaxResults | — | 200 ListPoliciesResponse | 400, 401, 403, 404, 429, 500, 503 |
| POST | /v1/{prefix}/databases/{database}/tables/{table}/policies | createTablePolicy | Prefix, Database, Table | PolicyRequest | 200 — | 400, 401, 403, 404, 409, 429, 500, 503 |
| POST | /v1/{prefix}/databases/{database}/tables/{table}/policies/drop | dropTablePolicy | Prefix, Database, Table | DropPolicyRequest | 200 — | 400, 401, 403, 404, 429, 500, 503 |
