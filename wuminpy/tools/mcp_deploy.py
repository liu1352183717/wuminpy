#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""WuminPy MCP 一键部署 / 调试脚本。

默认流程（一条命令完成）：
  1) Gradle 构建 benchmark APK（:app:assembleBenchmark；带本地 aapt2 override）
  2) adb install -r -d 覆盖安装
  3) 拉起 MainActivity（--restart 会先 force-stop）
  4) adb forward + 等待设备 MCP 就绪（app_state 可用）
  5) 输出版本 / 当前 Activity / MCP 健康摘要
  6) 可选：--screenshot 截取当前 App 窗口到本机；--ui 推送并运行 .ui.py 界面脚本
     （vdisplay_run，每次调用会重启该脚本，即热重载）

token 由 App 写到应用专属目录
/sdcard/Android/data/com.wumin.wuminpy/files/agent-token，脚本通过
tests/bridge/device.py 自动读取（也支持 WUMIN_TOKEN 环境变量）。

示例（在仓库根目录执行）：
  python wuminpy/tools/mcp_deploy.py
  python wuminpy/tools/mcp_deploy.py --skip-build --serial 4306def2
  python wuminpy/tools/mcp_deploy.py --skip-build --restart --screenshot .tmp-test/home.png
  python wuminpy/tools/mcp_deploy.py --skip-build --ui scripts/demo.ui.py --ui-mode float
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import time
from pathlib import Path

TOOL_DIR = Path(__file__).resolve().parent
ROOT = TOOL_DIR.parent
PKG = "com.wumin.wuminpy"
MAIN_ACTIVITY = "com.wumin.wuminpy/.MainActivity"
BRIDGE_DIR = ROOT / "tests" / "bridge"
DEFAULT_SHOT_SCALE = 0.5


class DeployError(RuntimeError):
    """部署流程中的可读错误。"""


def log(message: str) -> None:
    print(f"[deploy] {message}", flush=True)


def _local_properties() -> dict[str, str]:
    props: dict[str, str] = {}
    path = ROOT / "local.properties"
    if not path.is_file():
        return props
    try:
        for line in path.read_text(encoding="utf-8", errors="replace").splitlines():
            line = line.strip()
            if not line or line.startswith("#") or "=" not in line:
                continue
            key, value = line.split("=", 1)
            value = value.strip().replace("\\:", ":").replace("\\\\", "\\")
            props[key.strip()] = value
    except OSError:
        pass
    return props


def _sdk_dir() -> str:
    sdk = (os.environ.get("ANDROID_SDK_ROOT")
           or os.environ.get("ANDROID_HOME")
           or _local_properties().get("sdk.dir")
           or "")
    return sdk


def find_adb() -> str:
    adb = shutil.which("adb")
    if adb:
        return adb
    sdk = _sdk_dir()
    if sdk:
        candidate = Path(sdk) / "platform-tools" / ("adb.exe" if os.name == "nt" else "adb")
        if candidate.is_file():
            return str(candidate)
    raise DeployError("找不到 adb：请把 platform-tools 加入 PATH，或设置 ANDROID_HOME / ANDROID_SDK_ROOT / local.properties sdk.dir")


def _run(cmd: list[str], *, timeout: float = 120.0, env: dict[str, str] | None = None,
         text: bool = True, check: bool = False) -> subprocess.CompletedProcess:
    kwargs: dict = {
        "capture_output": True,
        "timeout": timeout,
        "env": env,
    }
    if text:
        kwargs.update(text=True, encoding="utf-8", errors="replace")
    try:
        proc = subprocess.run(cmd, **kwargs)
    except FileNotFoundError as exc:
        raise DeployError(f"找不到命令: {cmd[0]}") from exc
    except subprocess.TimeoutExpired as exc:
        raise DeployError(f"命令超时（{timeout:.0f}s）: {' '.join(map(str, cmd))}") from exc
    if check and proc.returncode != 0:
        detail = (proc.stderr or proc.stdout or "").strip()
        if isinstance(detail, bytes):
            detail = detail.decode("utf-8", "replace")
        raise DeployError(f"命令失败（exit={proc.returncode}）: {' '.join(map(str, cmd))}\n{detail}")
    return proc


def adb_run(adb: str, serial: str, *args: str, timeout: float = 120.0,
            check: bool = False, text: bool = True) -> subprocess.CompletedProcess:
    return _run([adb, "-s", serial, *args], timeout=timeout, check=check, text=text)


def resolve_serial(adb: str, explicit: str | None) -> str:
    serial = (explicit or os.environ.get("ANDROID_SERIAL") or "").strip()
    if serial:
        return serial
    proc = _run([adb, "devices"], timeout=20.0, check=True)
    online: list[str] = []
    offline: list[str] = []
    for line in proc.stdout.splitlines():
        parts = line.split()
        if len(parts) < 2 or parts[0] == "List":
            continue
        if parts[1] == "device":
            online.append(parts[0])
        else:
            offline.append(f"{parts[0]}({parts[1]})")
    if len(online) == 1:
        return online[0]
    if not online:
        extra = f"；检测到但不可用: {', '.join(offline)}" if offline else ""
        raise DeployError(f"没有已连接的在线设备（adb devices）{extra}")
    raise DeployError("检测到多台设备，请用 --serial 指定其中一台: " + ", ".join(online))


def find_aapt2(sdk: str) -> str:
    if not sdk:
        return ""
    build_tools = Path(sdk) / "build-tools"
    if not build_tools.is_dir():
        return ""
    exe = "aapt2.exe" if os.name == "nt" else "aapt2"
    candidates: list[tuple[tuple[int, ...], Path]] = []
    for child in build_tools.iterdir():
        binary = child / exe
        if not binary.is_file():
            continue
        version = tuple(int(part) for part in re.findall(r"\d+", child.name)) or (0,)
        candidates.append((version, binary))
    if not candidates:
        return ""
    candidates.sort(key=lambda item: item[0])
    return str(candidates[-1][1])


def setup_environment(adb: str, serial: str, args: argparse.Namespace) -> dict[str, str]:
    """设置 ANDROID_SERIAL / SDK / JAVA_HOME / PATH，返回子进程环境。"""
    env = os.environ.copy()
    os.environ["ANDROID_SERIAL"] = serial
    env["ANDROID_SERIAL"] = serial

    adb_dir = os.path.dirname(adb)
    if adb_dir:
        os.environ["PATH"] = adb_dir + os.pathsep + os.environ.get("PATH", "")
        env["PATH"] = adb_dir + os.pathsep + env.get("PATH", "")

    sdk = _sdk_dir()
    if sdk:
        for key in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
            os.environ[key] = sdk
            env[key] = sdk
    else:
        log("警告：未找到 Android SDK（ANDROID_HOME / ANDROID_SDK_ROOT / local.properties sdk.dir）")

    java_home = (args.java_home or os.environ.get("JAVA_HOME") or "").strip()
    if not java_home:
        java_bin = shutil.which("java")
        if java_bin:
            candidate = Path(java_bin).resolve().parent.parent
            if (candidate / "bin" / ("javac.exe" if os.name == "nt" else "javac")).is_file():
                java_home = str(candidate)
    if java_home:
        os.environ["JAVA_HOME"] = java_home
        env["JAVA_HOME"] = java_home
        java_bin_dir = str(Path(java_home) / "bin")
        env["PATH"] = java_bin_dir + os.pathsep + env.get("PATH", "")
    return env


def apk_path(variant: str) -> Path:
    return (ROOT / "app" / "build" / "outputs" / "apk" / variant
            / f"app-{variant}.apk")


def build_apk(variant: str, args: argparse.Namespace, env: dict[str, str]) -> Path:
    gradlew = ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")
    if not gradlew.is_file():
        raise DeployError(f"找不到 Gradle wrapper: {gradlew}")
    task = f":app:assemble{variant.capitalize()}"
    cmd = [str(gradlew), task, "--no-daemon", "--console=plain"]
    aapt2 = args.aapt2 or find_aapt2(_sdk_dir())
    if aapt2:
        cmd.append(f"-Pandroid.aapt2FromMavenOverride={aapt2}")
    log(f"构建 {task}（日志: build/reports/mcp-deploy/build-{variant}.log）")
    log_path = ROOT / "build" / "reports" / "mcp-deploy" / f"build-{variant}.log"
    log_path.parent.mkdir(parents=True, exist_ok=True)
    started = time.time()
    try:
        with open(log_path, "wb") as log_file:
            proc = subprocess.run(cmd, cwd=str(ROOT), stdout=log_file,
                                  stderr=subprocess.STDOUT, env=env,
                                  timeout=args.build_timeout)
    except subprocess.TimeoutExpired as exc:
        raise DeployError(f"Gradle 构建超时（{args.build_timeout:.0f}s），日志: {log_path}") from exc
    elapsed = time.time() - started
    if proc.returncode != 0:
        tail = ""
        try:
            lines = log_path.read_text(encoding="utf-8", errors="replace").splitlines()
            tail = "\n".join(lines[-25:])
        except OSError:
            pass
        raise DeployError(f"Gradle 构建失败（exit={proc.returncode}，{elapsed:.1f}s），日志: {log_path}\n{tail}")
    log(f"构建成功（{elapsed:.1f}s）")
    apk = apk_path(variant)
    if not apk.is_file() or apk.stat().st_size == 0:
        raise DeployError(f"构建完成但 APK 不存在: {apk}")
    return apk


def install_apk(adb: str, serial: str, apk: Path) -> None:
    sha256 = hashlib.sha256(apk.read_bytes()).hexdigest()
    size = apk.stat().st_size
    log(f"安装 {apk.name}（{size} 字节，sha256={sha256[:16]}…）")
    started = time.time()
    proc = adb_run(adb, serial, "install", "-r", "-d", str(apk), timeout=300.0)
    output = (proc.stdout or "") + (proc.stderr or "")
    if proc.returncode != 0 or "Success" not in output:
        raise DeployError(f"安装失败（exit={proc.returncode}）: {output.strip()}")
    log(f"安装成功（{time.time() - started:.1f}s）")


def installed_version_code(adb: str, serial: str) -> str:
    proc = adb_run(adb, serial, "shell",
                   f"dumpsys package {PKG} | grep -E 'versionCode=' | head -1",
                   timeout=30.0)
    match = re.search(r"versionCode=(\d+)", proc.stdout or "")
    return match.group(1) if match else ""


def launch_app(adb: str, serial: str, restart: bool) -> None:
    if restart:
        log("强制停止 App")
        adb_run(adb, serial, "shell", "am", "force-stop", PKG, timeout=30.0)
    proc = adb_run(adb, serial, "shell", "am", "start", "-W", "-a",
                   "android.intent.action.MAIN", "-c",
                   "android.intent.category.LAUNCHER", "-n", MAIN_ACTIVITY,
                   timeout=40.0)
    output = ((proc.stdout or "") + (proc.stderr or "")).strip()
    if proc.returncode != 0 or "Error" in output:
        raise DeployError(f"拉起 MainActivity 失败: {output}")
    match = re.search(r"TotalTime:\s*(\d+)", output)
    if match:
        log(f"已拉起 MainActivity（TotalTime {match.group(1)}ms）")
    elif "brought to the front" in output:
        log("MainActivity 已在栈顶，已带到前台")
    else:
        log("已拉起 MainActivity")


def wait_for_mcp(timeout_s: float):
    """adb forward 后等待 MCP 就绪，返回 (device 模块, app_state 结果)。"""
    if str(BRIDGE_DIR) not in sys.path:
        sys.path.insert(0, str(BRIDGE_DIR))
    import device  # noqa: E402  (依赖已设置的 ANDROID_SERIAL / PATH)

    device.ensure_forward()
    started = time.time()
    deadline = started + timeout_s
    last_error = "尚未连接"
    attempt = 0
    while time.time() < deadline:
        attempt += 1
        try:
            state = device.call("app_state", timeout=10,
                                sections=["app", "activity", "mcp"])
            if state.get("ok"):
                if attempt > 1:
                    log(f"MCP 就绪（第 {attempt} 次探测，{time.time() - started:.1f}s）")
                return device, state
            last_error = str(state.get("error") or json.dumps(state, ensure_ascii=False))
            if "代理调试工具已关闭" in last_error:
                raise DeployError(
                    "MCP 已连接，但“代理调试工具”开关处于关闭状态："
                    "请到 App 的 AI工具 → MCP 页面打开“代理调试工具”后重试。")
        except DeployError:
            raise
        except Exception as exc:  # 401 / forward 未生效 / 服务尚未监听
            last_error = f"{type(exc).__name__}: {exc}"
            device._token = None  # 覆盖安装后 token 可能已轮换，下次重新读取
            try:
                device.ensure_forward()
            except Exception:
                pass
        time.sleep(0.5)
    raise DeployError(f"等待 MCP 就绪超时（{timeout_s:.0f}s）。最近一次错误: {last_error}")


def print_health(state: dict, version_code: str) -> None:
    sections = state.get("sections") or {}
    app = sections.get("app") or {}
    activity = sections.get("activity") or {}
    mcp = sections.get("mcp") or {}
    code = app.get("versionCode") or version_code or "?"
    log("健康摘要:")
    log(f"  App       {app.get('package', PKG)} {app.get('versionName', '?')} "
        f"(versionCode={code}) pid={app.get('pid', '?')} "
        f"Android {app.get('release', '?')} / SDK {app.get('sdk', '?')} "
        f"{app.get('model', '')} {app.get('width', '?')}x{app.get('height', '?')}")
    log(f"  Activity  {activity.get('current', '?')} resumed={activity.get('resumed')} "
        f"count={activity.get('count')}")
    log(f"  MCP       enabled={mcp.get('enabled')} running={mcp.get('running')} "
        f"lan={mcp.get('lan')} port={mcp.get('port')} "
        f"agentDebug={mcp.get('agentDebugEnabled')}")


def _has_class(node: dict | None, needle: str) -> bool:
    if not isinstance(node, dict):
        return False
    if needle in str(node.get("cls") or ""):
        return True
    for child in node.get("children") or []:
        if _has_class(child, needle):
            return True
    return False


def wait_for_ui_ready(device, timeout_s: float) -> None:
    """等启动动画（SplashOverlayView）退场，避免截图/操作拍到启动画面。"""
    if timeout_s <= 0:
        return
    started = time.time()
    deadline = started + timeout_s
    last_error = ""
    while time.time() < deadline:
        try:
            tree = device.call("app_ui_tree", timeout=15, max_depth=8, max_nodes=600)
            if tree.get("ok") and not _has_class(tree.get("root"), "SplashOverlayView"):
                log(f"首屏就绪（{time.time() - started:.1f}s）")
                return
        except Exception as exc:
            last_error = f"{type(exc).__name__}: {exc}"
        time.sleep(0.25)
    log(f"提示：等待首屏渲染超时（{timeout_s:.0f}s，启动动画可能仍在播放）{last_error}")


def take_screenshot(device, adb: str, serial: str, host_path: str, scale: float) -> Path:
    result = device.call("app_screenshot", timeout=40,
                         name=f"mcp_deploy_{int(time.time())}", scale=scale)
    if not result.get("ok"):
        raise DeployError(f"app_screenshot 失败: {result.get('error') or result}")
    remote_path = result.get("path") or ""
    if not remote_path:
        raise DeployError(f"app_screenshot 未返回路径: {result}")
    proc = adb_run(adb, serial, "exec-out", "cat", remote_path, timeout=60.0, text=False)
    data = proc.stdout or b""
    if proc.returncode != 0 or not data.startswith(b"\x89PNG\r\n\x1a\n"):
        raise DeployError(f"拉取截图失败或内容不是 PNG: {remote_path}")
    target = Path(host_path).expanduser()
    if not target.is_absolute():
        target = Path.cwd() / target
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_bytes(data)
    log(f"截图已保存: {target}（{result.get('width')}x{result.get('height')}，"
        f"{result.get('source')}，{len(data)} 字节；设备路径 {remote_path}）")
    return target


def run_ui_script(device, adb: str, serial: str, local_path: str,
                  mode: str, debug: bool) -> None:
    source = Path(local_path).expanduser()
    if not source.is_absolute():
        source = Path.cwd() / source
    if not source.is_file():
        raise DeployError(f"UI 脚本不存在: {source}")
    if source.suffix != ".py":
        raise DeployError(f"UI 脚本应为 .py 或 .ui.py: {source}")
    remote_dir = "/sdcard/PYScripts"
    remote_path = f"{remote_dir}/_mcp_deploy_{source.name}"
    adb_run(adb, serial, "shell", "mkdir", "-p", remote_dir, timeout=20.0, check=True)
    proc = adb_run(adb, serial, "push", str(source), remote_path, timeout=60.0)
    if proc.returncode != 0:
        raise DeployError(f"推送 UI 脚本失败: {(proc.stdout or '') + (proc.stderr or '')}")
    log(f"启动 UI 脚本 mode={mode}: {remote_path}")
    result = device.call("vdisplay_run", timeout=120, path=remote_path,
                         mode=mode, debug=debug)
    if not result.get("ok"):
        raise DeployError(f"vdisplay_run 失败: {result.get('error') or result}")
    session = result.get("session") if isinstance(result.get("session"), dict) else result
    log("UI 会话: " + json.dumps(
        {k: session.get(k) for k in ("mode", "scriptPath", "requestId", "lastError")
         if k in session},
        ensure_ascii=False))
    log("用 vdisplay_tree / vdisplay_click / vdisplay_capture 观察与操作，vdisplay_stop 停止")


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="WuminPy MCP 一键部署/调试：构建 → 安装 → 拉起 → 等 MCP 就绪 → 健康检查。",
        formatter_class=argparse.RawDescriptionHelpFormatter,
        epilog=("示例" + __doc__.split("示例", 1)[-1]) if "示例" in __doc__ else None,
    )
    parser.add_argument("--serial", help="目标设备序列号，默认取 ANDROID_SERIAL 或唯一在线设备")
    parser.add_argument("--variant", choices=("benchmark", "debug"), default="benchmark",
                        help="构建变体，默认 benchmark")
    parser.add_argument("--skip-build", action="store_true", help="跳过 Gradle 构建")
    parser.add_argument("--skip-install", action="store_true", help="跳过 adb 安装")
    parser.add_argument("--no-launch", action="store_true", help="不拉起 App")
    parser.add_argument("--restart", action="store_true", help="拉起前先 force-stop App")
    parser.add_argument("--wait-timeout", type=float, default=20.0,
                        help="等待 MCP 就绪的秒数，默认 20")
    parser.add_argument("--ui-ready-timeout", type=float, default=10.0,
                        help="等待启动动画退场的秒数，默认 10；0 表示不等")
    parser.add_argument("--build-timeout", type=float, default=900.0,
                        help="Gradle 构建超时秒数，默认 900")
    parser.add_argument("--screenshot", metavar="PATH",
                        help="截取当前 App 窗口保存到本机 PATH")
    parser.add_argument("--screenshot-scale", type=float, default=DEFAULT_SHOT_SCALE,
                        help="截图缩放 0.1-1，默认 0.5")
    parser.add_argument("--ui", metavar="PATH",
                        help="推送并运行本地 .ui.py 界面脚本（重复执行即热重启）")
    parser.add_argument("--ui-mode", choices=("float", "virtual"), default="float",
                        help="vdisplay_run 宿主模式，默认 float")
    parser.add_argument("--ui-debug", action="store_true", help="vdisplay_run 调试模式")
    parser.add_argument("--java-home", help="JDK 目录，默认取 JAVA_HOME 或 PATH 中的 java")
    parser.add_argument("--aapt2", help="aapt2 可执行文件，默认取 SDK 下最高版本 build-tools")
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    if not 0.1 <= args.screenshot_scale <= 1.0:
        print("ERROR: --screenshot-scale 必须在 0.1-1.0 之间", file=sys.stderr)
        return 2
    try:
        adb = find_adb()
        serial = resolve_serial(adb, args.serial)
        env = setup_environment(adb, serial, args)
        log(f"设备 {serial}")

        if not args.skip_build:
            build_apk(args.variant, args, env)
        apk = None
        if not args.skip_install:
            apk = apk_path(args.variant)
            if not apk.is_file():
                raise DeployError(f"APK 不存在: {apk}（去掉 --skip-build 先构建）")
            install_apk(adb, serial, apk)

        if not args.no_launch:
            launch_app(adb, serial, args.restart)

        version_code = installed_version_code(adb, serial)
        device, state = wait_for_mcp(args.wait_timeout)
        log("MCP 已连接")
        wait_for_ui_ready(device, args.ui_ready_timeout)
        print_health(state, version_code)

        if args.screenshot:
            take_screenshot(device, adb, serial, args.screenshot, args.screenshot_scale)
        if args.ui:
            run_ui_script(device, adb, serial, args.ui, args.ui_mode, args.ui_debug)

        log("部署完成")
        return 0
    except DeployError as exc:
        print(f"\nERROR: {exc}", file=sys.stderr)
        return 1
    except KeyboardInterrupt:
        print("\nERROR: 已中断", file=sys.stderr)
        return 130


if __name__ == "__main__":
    raise SystemExit(main())
