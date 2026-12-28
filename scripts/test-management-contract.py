# SPDX-License-Identifier: Apache-2.0
"""从已提交的端点表构造错误样本，确保校验器逐项拒绝。"""
import subprocess
import sys
import tempfile
from pathlib import Path

spec = "spec/rest-management-open-api.yaml"
doc = Path("docs/paimon-management-contract.md").read_text(encoding="utf-8")
with tempfile.TemporaryDirectory() as directory:
    path = Path(directory) / "contract.md"
    subprocess.run([sys.executable, "scripts/gen-management-contract.py", spec, path], check=True)
    if path.read_text(encoding="utf-8") != doc:
        sys.exit("重新生成的契约与仓库文档不同")
    verify = [sys.executable, "scripts/verify-management-contract.py", spec, path]
    subprocess.run(verify, check=True)
    row = next(line for line in doc.splitlines() if "| listLabels |" in line)
    for before, after in [(row, ""), (row, row + "\n" + row), ("listLabels", "getLabels"),
                          ("PageToken, ", ""), ("UpsertLabelRequest", "—"),
                          ("200 ListLabelsResponse", "204 —"), ("429, ", "")]:
        path.write_text(doc.replace(before, after, 1), encoding="utf-8")
        result = subprocess.run(verify, capture_output=True, text=True)
        if result.returncode != 1 or "Traceback" in result.stderr:
            sys.exit(f"未正确识别错误样本 {before}")
print("7 个变异样本全部拒绝")
