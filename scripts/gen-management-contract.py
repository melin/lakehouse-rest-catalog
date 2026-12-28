#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""生成 Paimon 管理端点表，保留原 Polaris 存档。"""
import sys
from pathlib import Path

import yaml

source = Path(sys.argv[1] if len(sys.argv) > 1 else "spec/rest-management-open-api.yaml")
target = Path(sys.argv[2] if len(sys.argv) > 2 else "docs/paimon-management-contract.md")
spec = yaml.safe_load(source.read_text(encoding="utf-8"))


def schema(body):
    if "$ref" in body:
        body = spec["components"]["requestBodies"][body["$ref"].split("/")[-1]]
    if "content" not in body:
        return "—"
    name = body["content"]["application/json"]["schema"]["$ref"].split("/")[-1]
    if name not in spec["components"]["schemas"]:
        raise ValueError(name)
    return name


lines = [
    "# Paimon REST Management API 契约",
    "",
    "由 `scripts/gen-management-contract.py` 根据 [Paimon 规格](../spec/rest-management-open-api.yaml) 生成。",
    "参数列列出路径与查询参数的组件名。空请求体或空响应体以 — 表示。服务端扩展见[管理 API 概览](management-api-overview.md)。",
    "",
    "| 方法 | 路径 | 操作 | 参数 | 请求体 | 成功响应 | 错误码 |",
    "| --- | --- | --- | --- | --- | --- | --- |",
]
seen = set()
for path, item in spec["paths"].items():
    for method, op in item.items():
        if method == "parameters":
            continue
        name = op["operationId"]
        if name in seen:
            raise ValueError(name)
        seen.add(name)
        params = item.get("parameters", []) + op.get("parameters", [])
        args = ", ".join(p["$ref"].split("/")[-1] for p in params)
        success, errors = [], []
        for code, response in op["responses"].items():
            if str(code).startswith("2"):
                success.append(f"{code} {schema(response)}")
            else:
                errors.append(str(code))
        if not success:
            raise ValueError(name)
        cells = [method.upper(), path, name, args, schema(op.get("requestBody", {})),
                 ", ".join(success), ", ".join(errors)]
        lines.append("| " + " | ".join(cells) + " |")
target.write_text("\n".join(lines) + "\n", encoding="utf-8")
