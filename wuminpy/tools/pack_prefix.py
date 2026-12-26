"""把 prefix/ 打成可上传到 Release 的压缩包，并输出 sha256。

prefix/ 是交叉编译出来的 CPython 运行时（当前约 123 MB），体积太大不能进 Git。
发布流程：跑本脚本得到 zip 与校验值，把它作为 Release 附件上传，再把
url/sha256 写进 tools/prefix.lock，克隆者用 tools/fetch_prefix.py 取回。

用法：
    python wuminpy/tools/pack_prefix.py            # 输出到 dist/
    python wuminpy/tools/pack_prefix.py --out dist/prefix
"""

from __future__ import annotations

import argparse
import hashlib
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
PREFIX = ROOT / "prefix"
ABI = "arm64-v8a"


def detect_python_version(prefix: Path) -> str:
    lib = prefix / "lib"
    if lib.is_dir():
        for child in sorted(lib.iterdir()):
            name = child.name
            if name.startswith("python") and (lib / name).is_dir():
                return name.removeprefix("python")
    return "3.14"


def iter_files(base: Path):
    for path in sorted(base.rglob("*")):
        if path.is_symlink():
            continue
        if path.is_file():
            yield path


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", default=str(ROOT / "dist"), help="输出目录，默认 dist/")
    args = parser.parse_args()

    if not PREFIX.is_dir():
        print(f"[x] 找不到 {PREFIX}，prefix/ 不在仓库里，需要先有本机构建环境", file=sys.stderr)
        return 1

    version = detect_python_version(PREFIX)
    out_dir = Path(args.out)
    out_dir.mkdir(parents=True, exist_ok=True)
    archive = out_dir / f"prefix-python{version}-{ABI}.zip"

    files = list(iter_files(PREFIX))
    total = sum(item.stat().st_size for item in files)
    print(f"[i] 打包 {len(files)} 个文件，原始 {total / 1048576:.1f} MB -> {archive}")

    with zipfile.ZipFile(archive, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as zf:
        for item in files:
            arcname = Path("prefix") / item.relative_to(PREFIX)
            zf.write(item, arcname.as_posix())

    size = archive.stat().st_size
    digest = hashlib.sha256(archive.read_bytes()).hexdigest()
    print(f"[ok] {archive.name}")
    print(f"     size: {size} ({size / 1048576:.1f} MB)")
    print(f"     sha256: {digest}")
    print()
    print("把下面两行填进 tools/prefix.lock：")
    print(f"  sha256 = {digest}")
    print(f"  size = {size}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
