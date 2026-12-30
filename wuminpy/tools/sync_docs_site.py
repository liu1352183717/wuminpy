#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把构建好的 docs-site 静态站同步到 App 的离线文档资源目录。

流程：
    python -m mkdocs build --strict -f wuminpy/docs-site/mkdocs.yml
    python wuminpy/tools/sync_docs_site.py
    python wuminpy/tools/sync_docs_site.py --check   # 只检查是否一致

同步只复制运行所需的静态文件；Material 生成的 .map sourcemap 不进 APK。
App 侧由 WuminDocsActivity 以虚拟 HTTPS origin 从 assets/docs-site 离线提供。
"""
from __future__ import annotations

import argparse
import hashlib
import shutil
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SOURCE = ROOT / "wuminpy" / "docs-site" / "site"
TARGET = ROOT / "wuminpy" / "app" / "src" / "main" / "assets" / "docs-site"
SKIP_SUFFIXES = {".map"}
# sitemap 只服务公开网页；同名的 .xml/.xml.gz 会被 AGP 资源合并判为重复，不随 APK 打包。
SKIP_NAMES = {"sitemap.xml", "sitemap.xml.gz"}
REQUIRED = (
    "index.html",
    "bridge/index.html",
    "bridge/proxy/index.html",
    "search/search_index.json",
    "stylesheets/wumin.css",
    "assets/app-icon.webp",
    "assets/screenshots/app-editor.png",
)


def included_files() -> list[Path]:
    if not SOURCE.is_dir():
        raise SystemExit(
            "找不到 docs-site 构建输出：%s\n"
            "请先在仓库根目录运行：python -m mkdocs build --strict -f wuminpy/docs-site/mkdocs.yml" % SOURCE
        )
    files = [
        p for p in sorted(SOURCE.rglob("*"))
        if p.is_file() and p.suffix.lower() not in SKIP_SUFFIXES and p.name not in SKIP_NAMES
    ]
    if not files:
        raise SystemExit("docs-site 构建输出为空：%s" % SOURCE)
    return files


def digest(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def check_synced(files: list[Path]) -> list[str]:
    problems: list[str] = []
    expected = {p.relative_to(SOURCE).as_posix() for p in files}
    for relative in REQUIRED:
        if relative not in expected:
            problems.append("source missing required file: " + relative)
    if not TARGET.is_dir():
        return problems + ["target missing: " + str(TARGET)]
    actual = {
        p.relative_to(TARGET).as_posix() for p in TARGET.rglob("*")
        if p.is_file() and p.suffix.lower() not in SKIP_SUFFIXES and p.name not in SKIP_NAMES
    }
    for relative in sorted(expected - actual):
        problems.append("not packaged: " + str(relative))
    for relative in sorted(actual - expected):
        problems.append("stale in app assets: " + str(relative))
    for relative in sorted(expected & actual):
        if digest(SOURCE / relative) != digest(TARGET / relative):
            problems.append("content differs: " + str(relative))
    return problems


def sync(files: list[Path]) -> tuple[int, int]:
    if TARGET.exists():
        if TARGET.parent.resolve() != (ROOT / "wuminpy/app/src/main/assets").resolve():
            raise SystemExit("拒绝清理意外的目标目录：%s" % TARGET)
        shutil.rmtree(TARGET)
    total = 0
    for source in files:
        relative = source.relative_to(SOURCE)
        dest = TARGET / relative
        dest.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(source, dest)
        total += source.stat().st_size
    return len(files), total


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="只比较源与 App 资源是否一致，不写入")
    args = parser.parse_args()
    files = included_files()
    if args.check:
        problems = check_synced(files)
        if problems:
            print("FAIL: App 离线文档资源未同步（%d 项）" % len(problems))
            for item in problems[:20]:
                print("  -", item)
            return 1
        print("PASS: App 离线文档资源与 docs-site 构建输出一致（%d 个文件）" % len(files))
        return 0
    count, total = sync(files)
    problems = check_synced(files)
    if problems:
        print("FAIL: 同步后校验失败：%s" % "; ".join(problems[:5]))
        return 1
    print("SYNCED: %d files, %.2f MiB -> %s" % (count, total / (1024 * 1024), TARGET))
    print("Skipped sourcemaps: %s" % ", ".join(sorted(SKIP_SUFFIXES)))
    print("Skipped web-only files: %s" % ", ".join(sorted(SKIP_NAMES)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
