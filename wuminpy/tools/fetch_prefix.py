"""按 tools/prefix.lock 取回 prefix/ 运行时包。

prefix/ 是交叉编译好的 CPython 运行时，体积太大不进 Git，只挂在 Release 附件上。
首次构建前跑一次：

    python wuminpy/tools/fetch_prefix.py            # 下载并解压到仓库根 prefix/
    python wuminpy/tools/fetch_prefix.py --check    # 只校验本地已有 prefix/
    python wuminpy/tools/fetch_prefix.py --force    # 已存在也重下

校验依据 tools/prefix.lock 里的 sha256 / size，对不上直接失败，不会留下半成品。
"""

from __future__ import annotations

import argparse
import hashlib
import shutil
import sys
import tempfile
import urllib.request
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
LOCK = Path(__file__).resolve().parent / "prefix.lock"
PREFIX = ROOT / "prefix"


def read_lock() -> dict[str, str]:
    data: dict[str, str] = {}
    for raw in LOCK.read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, value = line.split("=", 1)
        data[key.strip()] = value.strip()
    return data


def urls(lock: dict[str, str]) -> list[str]:
    items = []
    for key, value in lock.items():
        if key.startswith("url") and value:
            items.append(value)
    return items


def sha256_of(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def prefix_size(path: Path) -> tuple[int, int]:
    files = 0
    total = 0
    for item in path.rglob("*"):
        if item.is_file() and not item.is_symlink():
            files += 1
            total += item.stat().st_size
    return files, total


def download(url: str, target: Path) -> None:
    print(f"[i] 下载 {url}")
    request = urllib.request.Request(url, headers={"User-Agent": "wuminpy-fetch-prefix"})
    with urllib.request.urlopen(request, timeout=60) as response, target.open("wb") as out:
        while True:
            chunk = response.read(1 << 20)
            if not chunk:
                break
            out.write(chunk)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="只校验本地 prefix/，不下载")
    parser.add_argument("--force", action="store_true", help="已存在也重新下载")
    args = parser.parse_args()

    if not LOCK.is_file():
        print(f"[x] 缺少 {LOCK}", file=sys.stderr)
        return 1
    lock = read_lock()
    want_sha = lock.get("sha256", "")
    want_size = int(lock.get("size", "0") or 0)
    want_files = int(lock.get("extracted_files", "0") or 0)
    want_extracted = int(lock.get("extracted_size", "0") or 0)
    name = lock.get("name", "prefix.zip")

    if PREFIX.is_dir():
        files, total = prefix_size(PREFIX)
        if not args.force:
            print(f"[ok] prefix/ 已存在：{files} 个文件 / {total / 1048576:.1f} MB")
            if want_extracted and total != want_extracted:
                print(f"[!] 本地体积与 prefix.lock 记录的 {want_extracted} 不一致，"
                      f"如需重置请加 --force")
            elif want_files and files != want_files:
                print(f"[!] 本地文件数 {files} 与记录的 {want_files} 不一致，"
                      f"如需重置请加 --force")
            return 0
        print("[i] --force，删除已有 prefix/")
        shutil.rmtree(PREFIX)

    targets = urls(lock)
    if not targets:
        print("[x] prefix.lock 里没有 url.*，无法下载", file=sys.stderr)
        return 1

    with tempfile.TemporaryDirectory() as tmp:
        archive = Path(tmp) / name
        last_error: Exception | None = None
        for url in targets:
            try:
                download(url, archive)
                last_error = None
                break
            except Exception as error:  # noqa: BLE001 - 逐个镜像回退
                print(f"[!] 失败：{url} -> {error}", file=sys.stderr)
                last_error = error
        if last_error is not None or not archive.is_file():
            print("[x] 所有镜像都下载失败", file=sys.stderr)
            return 1

        got = sha256_of(archive)
        if want_sha and got != want_sha:
            print(f"[x] sha256 不匹配\n  期望 {want_sha}\n  实际 {got}", file=sys.stderr)
            return 1
        if want_size and archive.stat().st_size != want_size:
            print(f"[x] 体积不匹配：期望 {want_size}，实际 {archive.stat().st_size}", file=sys.stderr)
            return 1
        print(f"[ok] 校验通过：{got}")

        print("[i] 解压到仓库根目录")
        with zipfile.ZipFile(archive) as zf:
            bad = zf.testzip()
            if bad:
                print(f"[x] 压缩包损坏：{bad}", file=sys.stderr)
                return 1
            zf.extractall(ROOT)

    if not PREFIX.is_dir():
        print("[x] 解压后没有 prefix/，压缩包结构可能变了", file=sys.stderr)
        return 1
    files, total = prefix_size(PREFIX)
    print(f"[ok] prefix/ 就绪：{files} 个文件 / {total / 1048576:.1f} MB")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
