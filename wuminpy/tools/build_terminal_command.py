#!/usr/bin/env python3
"""Build libwumin_command.so from terminal_command.c.

Gradle 不构建 merminal 的 CMake 目标（externalNativeBuild 未开启），所以改了
modules/feature/merminal/src/main/cpp/terminal_command.c 之后要手动跑：

    python tools/build_terminal_command.py              # 构建并写回 jniLibs
    python tools/build_terminal_command.py --no-install # 只构建到 build/terminal_command

依赖 Android SDK 的 CMake 与 Ninja 包、以及一个带 android-24 arm64-v8a
工具链的 NDK。SDK 取 ANDROID_SDK_ROOT / ANDROID_HOME / local.properties；
NDK 取 ANDROID_NDK_HOME，否则取 sdk/ndk 下版本最新的一个。
"""
from __future__ import annotations

import argparse
import hashlib
import os
import re
import shutil
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SOURCE = ROOT / "modules" / "feature" / "merminal" / "src" / "main" / "cpp"
OUTPUT = ROOT / "modules" / "feature" / "merminal" / "src" / "main" / "jniLibs" / "arm64-v8a" / "libwumin_command.so"
BUILD = ROOT / "build" / "terminal_command"
TARGET = "wumin_command"
ABI = "arm64-v8a"
PLATFORM = "android-24"


def _version_key(path: Path) -> tuple[int, ...]:
    return tuple(int(part) for part in re.findall(r"\d+", path.name)) or (0,)


def find_sdk() -> Path:
    for key in ("ANDROID_SDK_ROOT", "ANDROID_HOME"):
        value = os.environ.get(key)
        if value and Path(value).is_dir():
            return Path(value)
    local = ROOT / "local.properties"
    if local.is_file():
        for line in local.read_text(encoding="utf-8", errors="ignore").splitlines():
            match = re.match(r"\s*sdk\.dir\s*=\s*(.+)$", line)
            if match:
                # local.properties 是 Java properties：D\:\\Android_SDK
                raw = match.group(1).strip().replace("\\:", ":").replace("\\\\", "\\")
                if Path(raw).is_dir():
                    return Path(raw)
    raise SystemExit("找不到 Android SDK：设置 ANDROID_SDK_ROOT 或在 local.properties 写 sdk.dir")


def find_ndk(sdk: Path) -> Path:
    value = os.environ.get("ANDROID_NDK_HOME")
    if value and Path(value).is_dir():
        return Path(value)
    root = sdk / "ndk"
    if root.is_dir():
        candidates = [p for p in root.iterdir() if p.is_dir()]
        if candidates:
            return max(candidates, key=_version_key)
    raise SystemExit("找不到 NDK：设置 ANDROID_NDK_HOME 或安装 NDK 到 sdk/ndk")


def find_tool(sdk: Path, name: str) -> Path:
    exe = name + (".exe" if os.name == "nt" else "")
    cmake_root = sdk / "cmake"
    if cmake_root.is_dir():
        versions = sorted((p for p in cmake_root.iterdir() if p.is_dir()),
                          key=_version_key, reverse=True)
        for version in versions:
            candidate = version / "bin" / exe
            if candidate.is_file():
                return candidate
    found = shutil.which(name)
    if found:
        return Path(found)
    raise SystemExit(f"找不到 {name}：在 SDK Manager 里安装 CMake（含 Ninja）")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--no-install", action="store_true", help="只构建，不写回 jniLibs")
    parser.add_argument("--build-dir", type=Path, default=BUILD)
    args = parser.parse_args(argv)

    sdk = find_sdk()
    ndk = find_ndk(sdk)
    cmake = find_tool(sdk, "cmake")
    ninja = find_tool(sdk, "ninja")
    build = args.build_dir.resolve()
    build.mkdir(parents=True, exist_ok=True)

    subprocess.run([
        str(cmake), "-S", str(SOURCE), "-B", str(build), "-G", "Ninja",
        f"-DCMAKE_TOOLCHAIN_FILE={ndk / 'build' / 'cmake' / 'android.toolchain.cmake'}",
        f"-DANDROID_ABI={ABI}", f"-DANDROID_PLATFORM={PLATFORM}",
        f"-DCMAKE_MAKE_PROGRAM={ninja}",
    ], check=True)
    subprocess.run([str(cmake), "--build", str(build), "--target", TARGET], check=True)

    built = build / "libwumin_command.so"
    if not built.is_file():
        raise SystemExit(f"构建完成但找不到 {built}")
    digest = hashlib.sha256(built.read_bytes()).hexdigest()
    print(f"built {built.name}: {built.stat().st_size} bytes sha256={digest[:16]}")
    if args.no_install:
        return 0
    OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(built, OUTPUT)
    print(f"installed -> {OUTPUT.relative_to(ROOT)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
