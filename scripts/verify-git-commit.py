#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""检查 Git 暂存区和中文原子提交说明。仅依赖 Python 标准库及 Git。"""
import argparse
import re
import subprocess
import sys
from pathlib import Path

TITLE = re.compile(
    r"(feat|fix|refactor|perf|test|docs|build|chore|revert)"
    r"\([a-z][a-z0-9._-]*\): (\S.*)"
)
FRS = re.compile(r"\bFRS-[0-9]{4}\b", re.ASCII)


def git(*args):
    return subprocess.check_output(["git", *args])


def warn(message):
    print("提示：" + message, file=sys.stderr)


def check_staged():
    if git("ls-files", "--unmerged", "-z"):
        raise ValueError("暂存区仍有未解决的合并冲突")
    # 使用 Git 自身的冲突标记长度和空白规则，只检查本次新增的行。
    git("diff", "--cached", "--check")
    entries = iter(git("diff", "--cached", "--numstat", "-z", "-M").split(b"\0"))
    files = lines = 0
    for entry in entries:
        if not entry:
            break
        added, deleted, name = entry.split(b"\t", 2)
        if not name:  # -z 的重命名记录后面另附旧路径、新路径。
            next(entries)
            next(entries)
        files += 1
        if added != b"-":
            lines += int(added) + int(deleted)
    if files > 10:
        warn(f"暂存了 {files} 个文件，超过 10 个，请复核是否只涉及一个问题")
    if lines > 500:
        warn(f"增删共 {lines} 行，超过 500 行，请优先继续拆分")
    elif lines > 300:
        warn(f"增删共 {lines} 行，超过 300 行，请复核提交范围")


def check_message(message):
    title = message.split("\n", 1)[0]
    match = TITLE.fullmatch(title)
    if not match or not re.search(r"[\u3400-\u9fff]", match.group(2)):
        raise ValueError("标题须为 type(scope): 中文描述，例如 fix(quality): 修复微批重复写入")
    # 仅以暂存补丁中新增行的编号为线索，不从整个台账推断关联。
    patch = git("diff", "--cached", "--no-ext-diff", "--no-textconv", "-U0").decode(
        "utf-8", errors="replace"
    )
    hints = {key for line in patch.splitlines() if line.startswith("+")
             and not line.startswith("+++") for key in FRS.findall(line)}
    refs = {key for line in message.splitlines() if line.startswith("Refs: ")
            for key in FRS.findall(line)}
    if hints - refs:
        warn("请核对是否应添加 Refs: " + ", ".join(sorted(hints - refs)))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    group = parser.add_mutually_exclusive_group()
    group.add_argument("--message", help="同时校验给定提交说明")
    group.add_argument("--message-file", type=Path, help="同时校验 UTF-8 提交说明文件")
    parser.add_argument("--message-only", action="store_true", help="供 commit-msg 使用，跳过重复的暂存区检查")
    args = parser.parse_args()
    if args.message_only and args.message is None and args.message_file is None:
        parser.error("--message-only 需要提交说明")
    try:
        if not args.message_only:
            check_staged()
        if args.message_file is not None:
            check_message(args.message_file.read_text(encoding="utf-8"))
        elif args.message is not None:
            check_message(args.message)
    except subprocess.CalledProcessError as exc:
        if exc.output:
            sys.stderr.buffer.write(exc.output)
        print("Git 检查失败，请检查仓库状态、冲突标记及空白错误", file=sys.stderr)
        return 1
    except (ValueError, OSError) as exc:
        print(f"提交检查失败：{exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
