"""从管理接口脱敏导出检查升级风险，只输出目录名与风险类别。"""
import argparse
import json
import sys


def risks(config, providers):
    storage = config.get("storageType")
    if storage == "FILE":
        return []
    result = []
    if storage not in {"S3", "OSS", "COS", "OBS", "AZURE", "GCS"}:
        result.append("未知存储")
    if config.get("stsUnavailable"):
        result.append("历史禁用 STS")
    if config.get("noInlinePolicy"):
        result.append("未收窄会话权限")
    if storage == "COS" and config.get("authMethod") == "CAM_ROLE":
        if "cos-cam" not in providers or not config.get("roleArn"):
            result.append("COS CAM 角色或签发器缺失")
        if config.get("accessKeyId") or config.get("useHttps") is False:
            result.append("COS CAM 认证配置冲突")
    elif config.get("roleArn"):
        provider = {"S3": "s3-token", "OSS": "oss-sts"}.get(storage)
        if not provider or provider not in providers or config.get("stsUnavailable"):
            result.append("角色存在降级风险")
        if not config.get("accessKeyId") and config.get("credentialSource") != "WORKLOAD_IDENTITY":
            result.append("缺少显式签名身份")
    elif storage == "OBS" and config.get("authMethod") == "OBS_AGENCY":
        if "obs-agency" not in providers or not config.get("domainId") or not config.get("agencyName"):
            result.append("OBS 委托配置或签发器缺失")
    elif (storage, config.get("authMethod")) in {("AZURE", "MANAGED_IDENTITY"), ("GCS", "WORKLOAD_IDENTITY")}:
        if {"AZURE": "azure-sas", "GCS": "gcs-downscope"}[storage] not in providers:
            result.append("平台身份缺少签发器")
    elif not any(config.get(k) for k in ("accessKeyId", "clientId", "serviceAccountJson")):
        result.append("依赖隐式身份")
    if config.get("stsEndpoint") or config.get("endpointInternal") or config.get("endpoint"):
        result.append("核对端点授权")
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--providers", required=True, help="部署实际启用的签发器，以逗号分隔")
    args = parser.parse_args()
    providers = {item.strip() for item in args.providers.split(",")}
    data = json.load(sys.stdin)
    rows = data if isinstance(data, list) else data["catalogs"]
    report = []
    for row in rows:
        issues = risks(row.get("storageConfigInfo") or {}, providers)
        if issues:
            report.append({"catalog": row["name"], "issues": issues})
    print(json.dumps({"checked": len(rows), "review": report}, ensure_ascii=False, indent=2))
