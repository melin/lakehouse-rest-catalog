#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""为专属空库初始化 Realm，或通过 CONTROL 注册和首次激活。"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import ssl
import subprocess
import sys
import tempfile
import urllib.error
import urllib.parse
import urllib.request
import uuid
import zipfile


def required(name):
    value = os.environ.get(name)
    if not value:
        raise ValueError(f"缺少环境变量 {name}")
    return value


def init(args):
    if not re.fullmatch(r"[a-zA-Z0-9_]+", args.database) or not re.fullmatch(r"[a-zA-Z0-9_]+", args.legacy):
        raise ValueError("库名和停用账号只接受字母、数字、下划线")
    keys = ("LAKEHOUSE_DB_URL", "LAKEHOUSE_DB_USERNAME", "LAKEHOUSE_DB_PASSWORD",
            "REALM_DBA_USER", "REALM_DBA_PASSWORD")
    env = {key: required(key) for key in keys}
    url = env["LAKEHOUSE_DB_URL"]
    if not url.startswith(("jdbc:mysql://", "jdbc:postgresql://")):
        raise ValueError("仅支持 MySQL 或 PostgreSQL JDBC URL")
    parsed = urllib.parse.urlsplit(url[5:])
    if not parsed.hostname or parsed.username or parsed.path != "/" + args.database:
        raise ValueError("数据库名称与 JDBC URL 不匹配，或地址包含用户信息")
    java = Path(required("JAVA_HOME")) / "bin/java"
    helper = "io.github.melin.lakehouse.rest.config.RealmStore"
    with tempfile.TemporaryDirectory() as folder, zipfile.ZipFile(args.jar) as jar:
        for item in jar.namelist():
            if item.startswith(("BOOT-INF/classes/", "BOOT-INF/lib/")):
                jar.extract(item, folder)
        # 兼容尚未内置共享初始化器的 V23 包。
        if not (Path(folder) / "BOOT-INF/classes/io/github/melin/lakehouse/rest/config/RealmStore.class").exists():
            helper = (Path(__file__).resolve().parents[1] / "lakehouse-rest-spring-parent/lakehouse-rest-server"
                      / "src/main/java/io/github/melin/lakehouse/rest/config/RealmStore.java")
        result = subprocess.run([java, "-cp", "BOOT-INF/classes" + os.pathsep + "BOOT-INF/lib/*",
                                 helper, args.mode, args.database, args.legacy], env=env, cwd=folder,
                                capture_output=True, text=True, timeout=900)
    if result.returncode:
        # JDBC 异常可能回显连接信息，限制诊断为类名和本工具的固定错误。
        errors = re.findall(r"(?:Exception in thread \"main\" |Caused by: )([\w.]+)", result.stderr)
        reason = next((x for x in ["not an empty store", "separate accounts required", "cutover refused",
                                   "guard mismatch", "quota mismatch", "catalog exists", "expected V23"]
                       if x in result.stderr), errors[-1] if errors else "JDK/JAR")
        raise ValueError(f"初始化失败 ({reason})，请检查目标库、迁移历史和门禁。不会自动重建或清理")
    identity = re.search(r"^STORE=([0-9a-f-]{36})$", result.stdout, re.M)
    if not identity:
        raise ValueError("未获取到已切换的库 UUID")
    return {"mode": args.mode, "storeId": str(uuid.UUID(identity[1]))}


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None


def register(args):
    key = args.key
    if key == "DEFAULT" or not re.fullmatch("[A-Z][A-Z0-9_]{0,62}", key):
        raise ValueError("无效或保留的 Realm key")
    host = args.host
    if len(host) > 253 or not re.fullmatch(r"(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?[.])+[a-z](?:[a-z0-9-]{0,61}[a-z0-9])?", host):
        raise ValueError("需要规范的小写域名")
    base = args.control.rstrip("/")
    url = urllib.parse.urlsplit(base)
    if (not url.hostname or url.username is not None or url.path or url.query or url.fragment
            or not (url.scheme == "https" or url.scheme == "http" and url.hostname in ("127.0.0.1", "::1"))):
        raise ValueError("CONTROL 仅允许 HTTPS 或本机回环 HTTP")
    token = required("REALM_OPERATOR_TOKEN")
    client = urllib.request.build_opener(urllib.request.ProxyHandler({}), NoRedirect(),
                                        urllib.request.HTTPSHandler(context=ssl.create_default_context(cafile=args.ca)))
    binding = {"storeId": str(args.store), "gatewayHost": host}

    def call(method, payload=None):
        headers = {"Authorization": "Bearer " + token, "Content-Type": "application/json"}
        if payload is not None:
            op = json.dumps([method, key, binding, payload], sort_keys=True)
            headers["Idempotency-Key"] = hashlib.sha256(op.encode()).hexdigest()
        request = urllib.request.Request(base + "/api/operations/v1/realms/" + key,
                                         json.dumps(payload).encode() if payload else None, headers, method=method)
        try:
            with client.open(request, timeout=20) as response:
                entry = json.load(response)
        except urllib.error.HTTPError as exc:
            raise ValueError(f"{method} {key} HTTP {exc.code}") from None
        if entry["realmKey"] != key or any(entry[k] != v for k, v in binding.items()):
            raise ValueError("CONTROL 返回的库或主机绑定不一致")
        return entry

    call("PUT", binding)
    current = call("GET")
    if args.activate and current["state"] != "ACTIVE":
        if current["state"] != "PROVISIONING" or current["revision"] != 1:
            raise ValueError("仅允许首次激活，拒绝自动恢复或重建")
        call("PATCH", {"state": "ACTIVE", "expectedRevision": 1})
        current = call("GET")
        if current["state"] != "ACTIVE":
            raise ValueError("激活后状态不符")
    return current


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    actions = parser.add_subparsers(dest="action", required=True)
    db = actions.add_parser("init", help="初始化预建的空库并执行版本门禁")
    db.add_argument("--jar", required=True)
    db.add_argument("--mode", choices=["CONTROL", "MEMBER"], required=True)
    db.add_argument("--database", required=True)
    db.add_argument("--legacy", required=True, help="已停用的旧账号或初始化专用账号")
    api = actions.add_parser("register", help="注册域并读取最新回执")
    api.add_argument("--control", required=True)
    api.add_argument("--key", required=True)
    api.add_argument("--host", required=True)
    api.add_argument("--store", type=uuid.UUID, required=True)
    api.add_argument("--ca")
    api.add_argument("--activate", action="store_true")
    args = parser.parse_args()
    try:
        print(json.dumps(init(args) if args.action == "init" else register(args)))
    except (ValueError, KeyError, OSError, zipfile.BadZipFile, subprocess.TimeoutExpired) as error:
        sys.exit(str(error))


if __name__ == "__main__":
    main()
