#!/usr/bin/env python3
"""给随包发行的本地二进制去掉符号表与调试信息。

加固目标：框架的 C 侧（libwuminpy.so、python3、exec_interceptor、getprop …）。
发布包里这些文件如果带着 .symtab / .debug_*，别人可以直接读出函数名、
源码路径和行号，等于把实现结构摊开。

用法：
  python tools/strip_shipped_binaries.py            # 处理并校验
  python tools/strip_shipped_binaries.py --check    # 只校验，不改文件（可用于 CI/门禁）
  python tools/strip_shipped_binaries.py --dir wuminpy/python/src/main/assets/bin

strip 工具查找顺序：--strip 参数 > LLVM_STRIP 环境变量 > local.properties 的
sdk.dir 下各 NDK 的 llvm-strip > PATH。
"""
from __future__ import annotations

import argparse
import os
import shutil
import struct
import subprocess
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
DEFAULT_DIRS = [
    REPO / "wuminpy" / "python" / "src" / "main" / "assets" / "bin",
    REPO / "wuminpy" / "python" / "src" / "main" / "jniLibs",
    REPO / "wuminpy" / "modules" / "feature" / "merminal" / "prebuilt" / "assets" / "bin",
]


def find_strip(explicit: str | None) -> str | None:
    for cand in (explicit, os.environ.get("LLVM_STRIP")):
        if cand and Path(cand).is_file():
            return cand
    # local.properties 里 sdk.dir 指向的 SDK 下的 NDK
    lp = REPO / "wuminpy" / "local.properties"
    sdk = None
    if lp.is_file():
        for line in lp.read_text(encoding="utf-8", errors="ignore").splitlines():
            if line.startswith("sdk.dir="):
                sdk = line.split("=", 1)[1].replace("\\:", ":").replace("\\\\", "\\").strip()
    sdk = sdk or os.environ.get("ANDROID_SDK_ROOT") or os.environ.get("ANDROID_HOME")
    if sdk:
        ndk_root = Path(sdk) / "ndk"
        if ndk_root.is_dir():
            for ndk in sorted(ndk_root.iterdir(), reverse=True):
                for rel in ("toolchains/llvm/prebuilt/windows-x86_64/bin/llvm-strip.exe",
                            "toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip",
                            "toolchains/llvm/prebuilt/darwin-x86_64/bin/llvm-strip"):
                    cand = ndk / rel
                    if cand.is_file():
                        return str(cand)
    return shutil.which("llvm-strip") or shutil.which("llvm-strip.exe")


def elf_sections(data: bytes) -> set[str]:
    if data[:4] != b"\x7fELF":
        return set()
    e_shoff, = struct.unpack_from("<Q", data, 0x28)
    e_shentsize, e_shnum, e_shstrndx = struct.unpack_from("<HHH", data, 0x3A)
    stroff = None
    for i in range(e_shnum):
        off = e_shoff + i * e_shentsize
        _, _, _, _, o, _ = struct.unpack_from("<IIQQQQ", data, off)
        if i == e_shstrndx:
            stroff = o
    if stroff is None:
        return set()
    out = set()
    for i in range(e_shnum):
        off = e_shoff + i * e_shentsize
        nm, _, _, _, _, _ = struct.unpack_from("<IIQQQQ", data, off)
        end = data.index(b"\0", stroff + nm)
        out.add(data[stroff + nm:end].decode("utf-8", "replace"))
    return out


def has_debug(secs: set[str]) -> list[str]:
    return sorted(s for s in secs if s == ".symtab" or s.startswith(".debug"))


def targets(dirs: list[Path]) -> list[Path]:
    files = []
    for d in dirs:
        if not d.is_dir():
            continue
        for p in sorted(d.rglob("*")):
            if p.is_file() and p.read_bytes()[:4] == b"\x7fELF":
                files.append(p)
    return files


def main() -> int:
    try:
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    except Exception:
        pass
    ap = argparse.ArgumentParser()
    ap.add_argument("--dir", action="append", default=None, help="只处理指定目录（可多次）")
    ap.add_argument("--strip", default=None, help="llvm-strip 路径")
    ap.add_argument("--check", action="store_true", help="只校验，不修改")
    args = ap.parse_args()

    dirs = [Path(d).resolve() for d in args.dir] if args.dir else DEFAULT_DIRS
    files = targets(dirs)
    if not files:
        print("没有找到 ELF 文件（目录检查：" + ", ".join(str(d) for d in dirs) + "）")
        return 0

    tool = find_strip(args.strip)
    if not args.check and not tool:
        print("找不到 llvm-strip：用 --strip 指定，或设置 LLVM_STRIP，或装 NDK", file=sys.stderr)
        return 2

    dirty = []
    for f in files:
        rel = f.relative_to(REPO) if f.is_relative_to(REPO) else f
        leftover = has_debug(elf_sections(f.read_bytes()))
        if leftover:
            if args.check:
                dirty.append((rel, leftover))
                continue
            subprocess.run([tool, "--strip-all", str(f)], check=True, capture_output=True)
            leftover2 = has_debug(elf_sections(f.read_bytes()))
            if leftover2:
                dirty.append((rel, leftover2))
                print(f"  [!!] 仍残留：{rel} {leftover2}")
            else:
                print(f"  [ok] {rel}")
        else:
            print(f"  [--] 已干净：{rel}")

    print(f"\n共检查 {len(files)} 个 ELF，使用 {tool or '(未调用)'}")
    if dirty:
        print("以下文件仍带调试信息：")
        for rel, left in dirty:
            print(f"  - {rel}: {left}")
        return 1
    print("全部无 .symtab / .debug_*" if not args.check else "校验通过：全部无 .symtab / .debug_*")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
