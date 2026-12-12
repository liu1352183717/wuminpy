#!/usr/bin/env python3
"""把 Python 桥接框架（wumin* 包）编译成“只有 .pyc”的发布副本。

用途：公开仓库/发布的 APK 里不再包含框架源码，只包含与 CPython 版本严格对应的
字节码。运行期 import 行为不变（sourceless import），但没有 .py 可读。

要求：必须用与 App 内嵌解释器完全相同的 CPython 版本执行本脚本
（当前是 3.14）。用错版本生成的 .pyc 在设备上会报 ImportError。

用法：
    python tools/build_python_framework.py \
        --src python/src/main/assets/python \
        --out python/prebuilt/framework

产物：
    prebuilt/framework/<pkg>/**/*.pyc   ← 由 .py 编译，位置替换源码
    prebuilt/framework/<pkg>/**/*.json  ← 原样复制（数据资源）
    prebuilt/framework/<pkg>/**/*.pyi   ← 原样复制（类型存根，给用户看 API 用）
    prebuilt/framework/MANIFEST.json    ← 版本与文件清单（含 sha256）
"""

from __future__ import annotations

import argparse
import hashlib
import json
import py_compile
import shutil
import sys
from pathlib import Path

# 需要隐藏源码的包。新增 wumin* 包时记得加进来，否则它会以源码形式进包。
PACKAGES = [
    "wumin",
    "wumin_ai",
    "wumin_auto",
    "wumin_auto_inspector",
    "wumin_plugin",
    "wumin_ui",
    "wumin_ui2",
    "wumin_vision",
    "wumin_ml",
    "wumin_components",
    "wumin_agent",
    "wumin_ocr",
    "wumin_cv",
]

EXPECTED_PY = (3, 14)


def sha256(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def compile_package(src_root: Path, out_root: Path) -> list[dict]:
    rows: list[dict] = []
    for pkg in PACKAGES:
        pkg_src = src_root / pkg
        if not pkg_src.is_dir():
            print(f"[skip] {pkg}: 源码目录不存在")
            continue
        pkg_out = out_root / pkg
        pkg_out.mkdir(parents=True, exist_ok=True)
        for item in sorted(pkg_src.rglob("*")):
            if not item.is_file():
                continue
            rel = item.relative_to(pkg_src)
            # 构建期缓存不发布
            if "__pycache__" in rel.parts:
                continue
            if item.suffix in (".pyc", ".pyo"):
                continue
            dest = pkg_out / rel
            dest.parent.mkdir(parents=True, exist_ok=True)
            if item.suffix == ".py":
                cfile = dest.with_suffix(".pyc")
                py_compile.compile(
                    str(item),
                    cfile=str(cfile),
                    dfile=str(Path(pkg) / rel),  # traceback 里只暴露包内相对路径
                    doraise=True,
                    optimize=2,  # -OO：去掉 docstring 与 assert
                    invalidation_mode=py_compile.PycInvalidationMode.UNCHECKED_HASH,
                )
                rows.append({"path": str(Path(pkg) / rel.with_suffix(".pyc")),
                             "sha256": sha256(cfile), "kind": "pyc"})
            else:
                shutil.copy2(item, dest)
                rows.append({"path": str(Path(pkg) / rel), "sha256": sha256(dest), "kind": "data"})
    return rows


def compile_root_modules(src_root: Path, out_root: Path) -> list[dict]:
    """框架根目录下的单文件模块（wumin_adapt / wumin_images …）同样只发字节码。

    它们在 assets/python 顶层被 import（不是包），所以产物直接放 framework 根，
    和顶层 .py 同目录同名即可被 sourceless import 找到。
    """
    rows: list[dict] = []
    for item in sorted(src_root.glob("wumin_*.py")):
        cfile = out_root / (item.stem + ".pyc")
        cfile.parent.mkdir(parents=True, exist_ok=True)
        py_compile.compile(
            str(item),
            cfile=str(cfile),
            dfile=item.name,
            doraise=True,
            optimize=2,
            invalidation_mode=py_compile.PycInvalidationMode.UNCHECKED_HASH,
        )
        rows.append({"path": cfile.name, "sha256": sha256(cfile), "kind": "pyc"})
    return rows


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--src", default="python/src/main/assets/python")
    ap.add_argument("--out", default="python/prebuilt/framework")
    ap.add_argument("--keep", action="store_true", help="保留旧产物不清空输出目录")
    args = ap.parse_args()

    if sys.version_info[:2] != EXPECTED_PY:
        print(f"错误：必须用 Python {EXPECTED_PY[0]}.{EXPECTED_PY[1]} 运行，"
              f"当前是 {sys.version_info.major}.{sys.version_info.minor}", file=sys.stderr)
        return 2

    src_root = Path(args.src).resolve()
    out_root = Path(args.out).resolve()
    if not src_root.is_dir():
        print(f"错误：源码目录不存在 {src_root}", file=sys.stderr)
        return 2
    if out_root.exists() and not args.keep:
        shutil.rmtree(out_root)
    out_root.mkdir(parents=True, exist_ok=True)

    rows = compile_package(src_root, out_root)
    rows += compile_root_modules(src_root, out_root)
    manifest = {
        "python": f"{sys.version_info.major}.{sys.version_info.minor}.{sys.version_info.micro}",
        "optimize": 2,
        "invalidation": "unchecked-hash",
        "packages": [p for p in PACKAGES if (out_root / p).is_dir()],
        "root_modules": [r["path"] for r in rows if "/" not in r["path"]],
        "files": rows,
    }
    (out_root / "MANIFEST.json").write_text(
        json.dumps(manifest, indent=2, ensure_ascii=False), encoding="utf-8")

    py = sum(1 for r in rows if r["kind"] == "pyc")
    data = len(rows) - py
    print(f"完成：{len(manifest['packages'])} 个包，{py} 个 .pyc，{data} 个数据文件")
    print(f"输出：{out_root}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
