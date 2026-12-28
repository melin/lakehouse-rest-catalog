#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""独立核对 Paimon 规格与 Markdown 端点表，可传入规格和文档路径。"""
import sys
from pathlib import Path

import yaml

source = Path(sys.argv[1] if len(sys.argv) > 1 else "spec/rest-management-open-api.yaml")
target = Path(sys.argv[2] if len(sys.argv) > 2 else "docs/paimon-management-contract.md")
spec = yaml.safe_load(source.read_text(encoding="utf-8"))


def resolve(obj):
    if "$ref" not in obj:
        return obj
    node = spec
    for key in obj["$ref"].removeprefix("#/").split("/"):
        node = node[key]
    return node


def shape(obj):
    content = resolve(obj).get("content", {})
    if not content:
        return "—"
    if set(content) != {"application/json"}:
        raise ValueError(content.keys())
    model = content["application/json"]["schema"]
    resolve(model)
    return model["$ref"].removeprefix("#/components/schemas/")


rows = {}
for line in target.read_text(encoding="utf-8").splitlines():
    if not line.startswith("|") or line.startswith(("| 方法 |", "| --- |")):
        continue
    method, path, name, params, body, success, errors = map(str.strip, line.strip("|").split("|"))
    key = method, path
    if key in rows:
        sys.exit(f"重复端点 {key}")
    rows[key] = name, params, body, success, errors

failures = []
for path, item in spec["paths"].items():
    for method in ("get", "put", "post", "delete", "patch", "head", "options", "trace"):
        if method not in item:
            continue
        op = item[method]
        names = []
        for scope in (item, op):
            for param in scope.get("parameters", []):
                resolve(param)
                names.append(param["$ref"].removeprefix("#/components/parameters/"))
        ok, bad = [], []
        for code, reply in op["responses"].items():
            resolve(reply)
            if str(code).isdigit() and 200 <= int(code) < 300:
                ok.append(str(code) + " " + shape(reply))
            else:
                bad.append(str(code))
        key = method.upper(), path
        expected = (op["operationId"], ", ".join(names), shape(op.get("requestBody", {})),
                    ", ".join(ok), ", ".join(bad))
        actual = rows.pop(key, None)
        if not ok or actual != expected:
            failures.append(f"{key} 文档 {actual} 规格 {expected}")
if failures or rows:
    sys.exit("\n".join(failures + [f"多余端点 {key}" for key in rows]))
print(f"管理 API 校验通过，共 {len(spec['paths'])} 条路径")
