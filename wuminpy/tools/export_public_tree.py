#!/usr/bin/env python3
"""把当前工作区导出成可公开发布的源码树。

规则：
  * 复制整个仓库，剔除构建产物、本地配置、签名文件、以及本脚本的输出目录；
  * 框架包（wumin / wumin_ai / ... 共 13 个）的 **源码目录整体删除**，
    公开树里只留 python/prebuilt/framework 下的 .pyc 产物，
    这样别人能 import、能跑，但看不到实现；
  * 其余 Python 标准库、示例、工具脚本、tests 原样保留。

用法：
  python tools/export_public_tree.py            # 默认输出 dist/wuminpy-public
  python tools/export_public_tree.py --dest D:/pub --force
"""
from __future__ import annotations

import argparse
import os
import shutil
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]          # E:\Android_Project\pydroid

# 框架包：公开树里删除其源码，只保留 prebuilt 字节码
FRAMEWORK_PACKAGES = [
    "wumin", "wumin_ai", "wumin_auto", "wumin_auto_inspector", "wumin_plugin",
    "wumin_ui", "wumin_ui2", "wumin_vision", "wumin_ml", "wumin_components",
    "wumin_agent", "wumin_ocr", "wumin_cv",
]
FRAMEWORK_SRC = REPO / "wuminpy" / "python" / "src" / "main" / "assets" / "python"
PREBUILT = REPO / "wuminpy" / "python" / "prebuilt" / "framework"

# 框架的 C 侧源码同样不外发：公开树里只留编译好的 .so / 二进制
# （Gradle 本来就是从 jniLibs 与 assets/bin 打包，删掉源码不影响构建）。
FRAMEWORK_ROOT_MODULES = [
    "wumin_adapt.py",
    "wumin_images.py",
]

NATIVE_SRC_DROPS = [
    "wuminpy/python/src/main/c",            # bridge C/C++（含由 cython 生成的 wumin/*.c）
    "wuminpy/python/src/main/cython",       # 生成上面 C 代码的 cython 源
    "wuminpy/modules/feature/merminal/src/main/cpp",  # exec_interceptor / getprop 的 C/C++ 源
]

# 目录名层面的黑名单（任意层级匹配）
SKIP_DIRS = {
    ".git", ".gradle", ".idea", ".kotlin", ".dsh", ".venv", ".tmp-audit",
    "build", "dist", "node_modules", "__pycache__", ".tools", "_archive",
    # CPython 运行时（108 MB / 6427 文件）走 Release 附件，不进源码仓
    "prefix",
}
# 文件名/后缀黑名单
SKIP_FILES = {"local.properties", "release-notes.md.bak"}
SKIP_SUFFIX = (".jks", ".keystore", ".iml", ".apk", ".aab", ".log")


def should_skip(path: Path) -> bool:
    if path.is_dir():
        return path.name in SKIP_DIRS
    if path.name in SKIP_FILES:
        return True
    if path.name.startswith(".tmp-"):
        return True
    # debug.keystore 是所有人共用的调试签名，公开树里必须留着，否则 debug 包构建不了；
    # 发布用的 wumin.jks / wuminpy.jks 通过后缀黑名单挡掉。
    if path.name == "debug.keystore":
        return False
    return path.suffix.lower() in SKIP_SUFFIX


def copy_tree(src: Path, dst: Path) -> int:
    copied = 0
    for item in src.rglob("*"):
        rel = item.relative_to(src)
        if any(part in SKIP_DIRS for part in rel.parts):
            continue
        # 不把输出目录自己也拷进去
        if dst == item or dst in item.parents:
            continue
        target = dst / rel
        if item.is_dir():
            target.mkdir(parents=True, exist_ok=True)
            continue
        if should_skip(item):
            continue
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(item, target)
        copied += 1
    return copied


def ensure_debug_keystore(dst: Path) -> None:
    """公开树里放一份标准 debug keystore。

    仓库自身的 local.properties 指向私钥（不入库），缺了它 debug 包连构建都过不去；
    ~/.android/debug.keystore 是所有人共用的调试签名（android/android），不是秘密。
    """
    target = dst / "wuminpy" / "debug.keystore"
    if target.exists():
        return
    home = Path(os.path.expanduser("~")) / ".android" / "debug.keystore"
    if home.is_file():
        shutil.copy2(home, target)
        print(f"已放入调试签名：{target.relative_to(dst)}")


def strip_framework_sources(dst: Path) -> list[str]:
    removed = []
    base = dst / FRAMEWORK_SRC.relative_to(REPO)
    for pkg in FRAMEWORK_PACKAGES:
        p = base / pkg
        if p.is_dir():
            shutil.rmtree(p)
            removed.append(pkg)
    # 框架根目录的单文件模块：只删 .py，保留 .pyi（给用户看 API）
    for name in FRAMEWORK_ROOT_MODULES:
        f = base / name
        if f.is_file():
            f.unlink()
            removed.append(name)
    return removed


def drop_native_sources(dst: Path) -> list[str]:
    dropped = []
    for rel in NATIVE_SRC_DROPS:
        p = dst / rel
        if p.exists():
            shutil.rmtree(p) if p.is_dir() else p.unlink()
            dropped.append(rel)
    return dropped


def verify(dst: Path) -> list[str]:
    """返回错误列表；空表示通过。"""
    problems = []
    base = dst / FRAMEWORK_SRC.relative_to(REPO)
    for pkg in FRAMEWORK_PACKAGES:
        if (base / pkg).exists():
            problems.append(f"框架源码仍在公开树里：{(base / pkg).relative_to(dst)}")
    for name in FRAMEWORK_ROOT_MODULES:
        if (base / name).exists():
            problems.append(f"框架单文件模块源码仍在公开树里：{(base / name).relative_to(dst)}")
    pre = dst / PREBUILT.relative_to(REPO)
    if not (pre / "MANIFEST.json").is_file():
        problems.append("缺少 prebuilt/framework/MANIFEST.json")
    pyc = list(pre.rglob("*.pyc"))
    py = [p for p in pre.rglob("*.py") if p.name != "__init__.py" or True]
    if not pyc:
        problems.append("prebuilt/framework 里没有 .pyc")
    if py:
        problems.append(f"prebuilt/framework 里混进了 {len(py)} 个 .py 源码")
    # 全树兜底：不允许再出现框架包的 .py
    leaks = []
    for p in dst.rglob("*.py"):
        rel = p.relative_to(dst)
        parts = rel.parts
        for i, part in enumerate(parts[:-1]):
            if part == "python" and i + 1 < len(parts) and parts[i + 1] in FRAMEWORK_PACKAGES:
                # assets/python/<pkg>/... 与 prebuilt/framework/<pkg>/... 之外的都算泄漏
                leaks.append(str(rel))
                break
    if leaks:
        problems.append("疑似框架源码泄漏：" + ", ".join(leaks[:5]))
    for rel in NATIVE_SRC_DROPS:
        if (dst / rel).exists():
            problems.append(f"框架 C 侧源码仍在公开树里：{rel}")
    # 兜底：公开树里不应再有 wumin 自己的 .c/.cpp（第三方库源码除外）
    stale = [str(p.relative_to(dst)) for rel in NATIVE_SRC_DROPS
             for p in (dst / rel).rglob("*") if p.suffix in (".c", ".cpp", ".cc")] if False else []
    return problems


def keep_prebuilt_pyc(dst: Path) -> None:
    """prebuilt/framework 下的 .pyc 是框架的发行形态，必须能进公开仓。

    仓库根 .gitignore 有 `*.py[cod]`，公开树里补一条反向规则，
    否则 `git add -A` 会把 97 个框架字节码整体丢掉。
    """
    ignore = dst / ".gitignore"
    marker = "!wuminpy/python/prebuilt/**"
    if not ignore.exists():
        ignore.write_text(marker + "\n", encoding="utf-8")
        return
    text = ignore.read_text(encoding="utf-8", errors="replace")
    if marker in text:
        return
    ignore.write_text(
        text.rstrip("\n") + "\n\n# 框架以字节码发行：prebuilt 下的 .pyc 必须入库\n" + marker + "\n",
        encoding="utf-8",
    )


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--dest", default=str(REPO / "dist" / "wuminpy-public"))
    ap.add_argument("--force", action="store_true", help="目标已存在时先删掉")
    args = ap.parse_args()

    dst = Path(args.dest).resolve()
    if dst.exists():
        if not args.force:
            print(f"目标已存在：{dst}\n加 --force 覆盖", file=sys.stderr)
            return 2
        shutil.rmtree(dst)
    dst.mkdir(parents=True)

    n = copy_tree(REPO, dst)
    ensure_debug_keystore(dst)
    removed = strip_framework_sources(dst)
    dropped_native = drop_native_sources(dst)
    keep_prebuilt_pyc(dst)
    problems = verify(dst)

    print(f"输出：{dst}")
    print(f"复制文件：{n}")
    print(f"删除框架 py 源码目录：{', '.join(removed) if removed else '(无)'}")
    print(f"删除框架 C 侧源码：{', '.join(dropped_native) if dropped_native else '(无)'}")
    if problems:
        print("校验失败：")
        for p in problems:
            print("  -", p)
        return 1
    print("校验通过：公开树里没有框架源码，只有 prebuilt 字节码。")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
