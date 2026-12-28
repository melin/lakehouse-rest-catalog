#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""校验项目级许可与源码，--artifacts 额外检查本次构建的 JAR 和发行包。"""
import argparse
import hashlib
import subprocess
import sys
import tarfile
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
LICENSE_SHA256 = "cfc7749b96f63bd31c3c42b5c471bf756814053e847c10f3eb003417bc523d30"
URL = "https://www.apache.org/licenses/LICENSE-2.0.txt"


def require(ok, message):
    if not ok:
        raise ValueError(message)


def modules(directory):
    pom = ET.parse(directory / "pom.xml")
    yield directory, pom
    for module in pom.findall("{*}modules/{*}module"):
        yield from modules(directory / module.text)


def verify_poms():
    projects = list(modules(ROOT))
    ids = {p.findtext("{*}artifactId") for _, p in projects}
    for directory, pom in projects:
        licenses = pom.findall("{*}licenses/{*}license")
        parent = pom.findtext("{*}parent/{*}artifactId")
        if parent not in ids or licenses:
            require(len(licenses) == 1 and licenses[0].findtext("{*}name") == "Apache-2.0"
                    and licenses[0].findtext("{*}url") == URL
                    and licenses[0].findtext("{*}distribution") == "repo",
                    f"{directory}/pom.xml 许可声明不符合预期")
    print(f"已核对 {len(projects)} 个 Maven 模块的许可继承")
    return projects


def verify_artifacts(projects, files, release):
    version = projects[0][1].findtext("{*}version")
    count = 0
    for directory, pom in projects:
        if pom.findtext("{*}packaging", "jar") != "jar":
            continue
        name = pom.findtext("{*}artifactId")
        jar = directory / "target" / f"{name}-{version}.jar"
        with zipfile.ZipFile(jar) as archive:
            for filename, data in files.items():
                entry = "META-INF/" + filename
                require(archive.namelist().count(entry) == 1 and archive.read(entry) == data,
                        f"{jar} 缺失、重复或内容不符: {entry}")
        count += 1
    base = "lakehouse-rest-catalog-" + (release or version)
    package = ROOT / "lakehouse-rest-spring-parent/lakehouse-rest-server/target" / (base + ".tar.gz")
    with tarfile.open(package, "r:gz") as archive:
        for filename, data in files.items():
            entry = base + "/" + filename
            require(archive.getnames().count(entry) == 1 and archive.extractfile(entry).read() == data,
                    f"{package} 缺失、重复或内容不符: {entry}")
    print(f"已核对 {count} 个 JAR 和 {package.name}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--artifacts", action="store_true")
    parser.add_argument("--distribution-version", help="构建时指定的 distribution.version")
    args = parser.parse_args()
    files = {name: (ROOT / name).read_bytes() for name in ("LICENSE", "NOTICE")}
    require(hashlib.sha256(files["LICENSE"]).hexdigest() == LICENSE_SHA256, "LICENSE 与 Apache 2.0 官方文本不一致")
    require(files["NOTICE"].startswith(b"Lakehouse Catalog\nCopyright "), "检查 NOTICE 项目归属")
    require("[Apache License 2.0](LICENSE)" in (ROOT / "README.md").read_text(), "README 缺少许可链接")
    subprocess.run([sys.executable, ROOT / "scripts/add-license-headers.py"], check=True)
    projects = verify_poms()
    for path, directory in [("Dockerfile", "/app"), ("lakehouse-rest-optimizer/Dockerfile", "/opt/optimizer")]:
        lines = (ROOT / path).read_text().splitlines()
        require('LABEL org.opencontainers.image.licenses="Apache-2.0"' in lines
                and f"COPY LICENSE NOTICE {directory}/" in lines, f"{path} 缺少许可声明或文件")
    if args.artifacts:
        verify_artifacts(projects, files, args.distribution_version)


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, subprocess.CalledProcessError, zipfile.BadZipFile, tarfile.TarError) as exc:
        sys.exit(f"校验失败: {exc}")
