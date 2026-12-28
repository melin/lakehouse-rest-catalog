#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""从专用主体换取短期令牌，只更新指定自建集群。管理令牌由标准输入传入。"""
import argparse
import getpass
import http.client
import json
import os
import re
import sys
import time
from pathlib import Path
from urllib.parse import urlencode, urlsplit


def require(condition, message):
    if not condition:
        raise SystemExit(message)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("url", help="服务端 HTTPS 地址或本机端口转发地址")
    parser.add_argument("catalog")
    parser.add_argument("database")
    parser.add_argument("table")
    parser.add_argument("--credentials", type=Path, required=True)
    args = parser.parse_args()
    for name in (args.catalog, args.database, args.table):
        require(re.fullmatch(r"[A-Za-z0-9_-]+", name), "目录、库或表名不合法")
    url = urlsplit(args.url)
    require(url.hostname and not url.username and not url.password and url.path in ("", "/")
            and not url.query and not url.fragment, "请指定服务根地址")
    require(url.scheme == "https" or (url.scheme == "http" and url.hostname in ("127.0.0.1", "::1")),
            "仅允许 HTTPS 或本机端口转发")
    transport = http.client.HTTPSConnection if url.scheme == "https" else http.client.HTTPConnection

    def request(method, path, token=None, body=None, form=False):
        headers = {}
        if token:
            headers["Authorization"] = "Bearer " + token
        if body is not None:
            headers["Content-Type"] = "application/x-www-form-urlencoded" if form else "application/json"
            body = urlencode(body) if form else json.dumps(body)
        conn = transport(url.hostname, url.port, timeout=30)
        try:
            conn.request(method, path, body, headers)
            res = conn.getresponse()
            require(200 <= res.status < 300, f"{method} {path} 返回 HTTP {res.status}")
            return json.load(res)
        finally:
            conn.close()

    with args.credentials.open() as source:
        st = os.fstat(source.fileno())
        require(st.st_uid == os.getuid() and not st.st_mode & 0o077, "客户端凭据必须由当前用户独占读取")
        creds = json.load(source)
    admin = getpass.getpass("管理令牌 ") if sys.stdin.isatty() else sys.stdin.readline().strip()
    require(admin, "缺少管理令牌")
    path = f"/api/management/v1/catalogs/{args.catalog}/execution-cluster"
    current = request("GET", path, admin)
    require(current["clusterType"] == "SELF_HOSTED" and current["enabled"], "仅支持已启用的自建集群")
    issued = request("POST", "/api/catalog/v1/oauth/tokens", body={
        "grant_type": "client_credentials", "client_id": creds["clientId"],
        "client_secret": creds["clientSecret"], "scope": "PRINCIPAL_ROLE:ALL"
    }, form=True)
    token = issued["access_token"]
    require(token and token != admin, "需要独立执行身份")
    table = f"/v1/{args.catalog}/databases/{args.database}/tables/{args.table}"
    request("GET", table, token)
    ticket = request("GET", table + "/token", token)
    require(ticket["token"].get("s3.session-token") and ticket["expiresAtMillis"] > time.time() * 1000,
            "目标表没有可用的 S3 STS 临时凭据，未更新")
    # 不回传脱敏过的 kubeconfig、服务账号及 Spark 参数，沿用原值。
    body = {k: current[k] for k in ("entityVersion", "enabled", "clusterType", "contextName",
                                    "namespace", "image", "imagePullPolicy", "callbackBaseUrl")}
    body["catalogToken"] = token
    saved = request("PUT", path, admin, body)
    require(saved["hasCatalogToken"], "保存后未检测到数据面令牌")
    probe = request("POST", path + "/probe?full=true", admin)
    require(probe["status"] in ("PASS", "WARN"), "令牌已更新，但集群探活失败，请检查控制台")
    print(f"{args.catalog} 配置版本 {saved['entityVersion']}，令牌有效期 {issued['expires_in']} 秒，探活 {probe['status']}")


if __name__ == "__main__":
    main()
