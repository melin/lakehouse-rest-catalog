#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""离线核对 FRS 与主规范、验收记录的对应关系。--open 列出开放项。"""
import argparse
import re
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def check(condition, message):
    if not condition:
        raise SystemExit(message)


def read(path):
    return (ROOT / path).read_text(encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--open", action="store_true", help="列出待跟踪需求")
    args = parser.parse_args()
    ledger = read("FRS.md")
    evidence = read("docs/frs/acceptance.md")
    for folder, content in [(ROOT, ledger), (ROOT / "docs/frs", evidence)]:
        for link in re.findall(r"\]\(([^)]+)\)", content):
            if not link.startswith(("https://", "#")):
                check((folder / link.split("#")[0]).is_file(), f"失效链接 {link}")

    specs = {}
    for file in sorted(ROOT.glob("openspec/specs/*/spec.md")):
        for part in read(file).split("### Requirement: ")[1:]:
            title = part.splitlines()[0]
            key = (file.parent.name, title)
            scenarios = re.findall(r"^#### Scenario: (.+)$", part, re.M)
            check(key not in specs and scenarios and len(set(scenarios)) == len(scenarios),
                  f"规格标题重复、无场景或场景重名 {key}")
            specs[key] = set(scenarios)

    records = {}
    for block in evidence.split("\n## ")[1:]:
        number = block.splitlines()[0]
        check(number not in records, f"重复验收段落 {number}")
        records[number] = block
    states = Counter()
    seen = set()
    passed = total = 0
    for line in ledger.splitlines():
        if not line.startswith("| FRS-"):
            continue
        fields = [x.strip() for x in line.strip("|").split("|")]
        check(len(fields) == 6, f"台账列数错误 {line}")
        number, capability, requirement, state, tasks, ref = fields
        check(re.fullmatch(r"FRS-\d{4,}", number) and number not in seen, f"编号错误 {number}")
        seen.add(number)
        check(state in {"待规划", "待复核", "开发中", "待验收", "已完成", "已取消"}, f"未知状态 {number}")
        states[state] += 1
        if args.open and state not in {"已完成", "已取消"}:
            print(line)

        match = re.fullmatch(r"\[(.+?)\]\((openspec/specs/[^)]+)\)", requirement)
        if not match:
            check(tasks == "0/0" and state != "已完成" and "openspec/specs/" not in requirement,
                  f"尚无正式规格或链接格式错误 {number}")
            continue
        title, link = match.groups()
        expected = specs.pop((capability, title), None)
        anchor = title.lower().replace(" ", "-")
        check(expected and link == f"openspec/specs/{capability}/spec.md#requirement-{anchor}",
              f"重复登记或规格不匹配 {number}")
        block = records.pop(number, "")
        check(block and ref == f"[核对](docs/frs/acceptance.md#{number.lower()})", f"证据链接错误 {number}")
        results = {}
        for item in block.splitlines():
            if item.startswith("- 场景验收 "):
                prefix, scenario, result, detail = item.split(" · ", 3)
                check(prefix == f"- 场景验收 {number}" and scenario not in results and detail
                      and result in {"通过", "未通过", "待验收"}, f"场景记录错误 {item}")
                results[scenario] = result
        check(set(results) == expected, f"场景名称或数量不一致 {number}")
        count = list(results.values()).count("通过")
        check(tasks == f"{count}/{len(expected)}", f"通过数或总数不一致 {number}")
        closed = f"{number} 通过" in block.splitlines()
        check(closed == (state == "已完成") and (not closed or count == len(expected)),
              f"完成结论与证据不符 {number}")
        passed += count
        total += len(expected)

    check(not specs and not records, f"遗漏规格 {list(specs)}，孤立记录 {list(records)}")
    print(f"{len(seen)} 条需求，正式场景通过 {passed}/{total}，{dict(states)}")


if __name__ == "__main__":
    main()
