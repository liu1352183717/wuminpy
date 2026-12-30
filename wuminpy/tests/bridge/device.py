# -*- coding: utf-8 -*-
"""桥接测试/基准共用的设备侧 MCP 客户端。

token 解析顺序：
  1) 环境变量 WUMIN_TOKEN
  2) 设备应用专属目录 /sdcard/Android/data/com.wumin.wuminpy/files/agent-token
     （旧 /sdcard/Download/DSH-Go/.agent-token 仅作老版本回退）
  3) 通过 adb 拉取该文件（PC 上运行）
  4) 当前目录的 .wumin_token（手动放置）

注意：token 文件是两行格式 "token\\n<端口>\\n"，必须只取第一行。
早期用 `adb exec-out cat` 整段读取会把两行拼成一串，导致 401。

除 RPC 外，这里还收拢了设备侧的常用封装（shell/exists/mkdirp/rmrf/write_file/
read_text/fingerprint），让上层脚本不必各写一份字符串拼装。
"""
import json
import os
import re
import shlex
import shutil
import subprocess
import urllib.request

PORT = 8099
URL = "http://127.0.0.1:%d/mcp" % PORT
# App 把 token 写在自身专属外部目录（非公共 Download，避免其他应用直接读取）；
# 旧路径仅作为老版本兼容回退。
DEVICE_TOKEN_FILE = "/sdcard/Android/data/com.wumin.wuminpy/files/agent-token"
LEGACY_TOKEN_FILE = "/sdcard/Download/DSH-Go/.agent-token"
DEVICE_TOKEN_FILES = (
    DEVICE_TOKEN_FILE,
    LEGACY_TOKEN_FILE,
)
APP_PKG = "com.wumin.wuminpy"

# App 生成的 token 是 32 位十六进制。这里放宽到"字母数字 + 少量符号"，够用且能挡住
# `adb exec-out cat` 失败时混进 stdout 的错误文本。
_TOK_RE = re.compile(r"^[0-9A-Za-z._~+/-]{8,128}$")

_url = URL
_token = None


def set_endpoint(url=None, token=None):
    """把端点/凭据指向别处。selftest.py 用它把请求打到本地 mock MCP。"""
    global _url, _token
    if url is not None:
        _url = url
    if token is not None:
        _token = token


def _first_line(text):
    for line in text.splitlines():
        line = line.strip()
        if line:
            return line
    return ""


def _plausible(tok):
    """token 只该是一段无空白的短字符串。

    实测坑：`adb exec-out cat` 在远端文件不存在时，会把
    "cat: /sdcard/...: No such file or directory" 写进 **stdout** 且
    returncode 仍是 0。不做校验就会把这条错误信息当 token 发出去，
    结果是所有设备调用 401、shell 全部静默返回空，最后被误诊成
    "App 没安装"。
    """
    return bool(tok) and bool(_TOK_RE.match(tok))


def load_token():
    """解析 MCP token；成功后缓存，避免每次都走 adb。"""
    global _token
    if _token:
        return _token

    cand = (os.environ.get("WUMIN_TOKEN") or "").strip()
    if _plausible(cand):
        _token = cand
        return _token

    for path in DEVICE_TOKEN_FILES:                 # 直接在设备/proot 上跑
        if not os.path.exists(path):
            continue
        with open(path, encoding="utf-8", errors="replace") as f:
            cand = _first_line(f.read())
        if _plausible(cand):
            _token = cand
            return _token

    adb = shutil.which("adb")
    if adb:                                        # PC 上跑，借 adb 读
        for path in DEVICE_TOKEN_FILES:
            try:
                out = subprocess.run([adb, "exec-out", "cat", path],
                                     capture_output=True, timeout=20)
                cand = _first_line(out.stdout.decode("utf-8", "replace"))
                if (out.returncode == 0 and not out.stderr.strip()
                        and _plausible(cand)):
                    _token = cand
                    return _token
            except Exception:
                pass

    local = os.path.join(os.path.dirname(os.path.abspath(__file__)), ".wumin_token")
    if os.path.exists(local):
        with open(local, encoding="utf-8") as f:
            cand = _first_line(f.read())
        if _plausible(cand):
            _token = cand
            return _token

    raise RuntimeError(
        "未找到可用的 MCP token（%s 不存在，或内容不是 token 首行）。\n"
        "  任选其一：设置环境变量 WUMIN_TOKEN；或把 token 第一行写入 "
        "tests/bridge/.wumin_token。\n"
        "  token 由 App 内 MCP 服务生成，文件是两行（token、端口）——只取第一行。"
        % " / ".join(DEVICE_TOKEN_FILES))


def rpc(method, params=None, timeout=1800, token=None):
    body = {"jsonrpc": "2.0", "id": 1, "method": method}
    if params is not None:
        body["params"] = params
    req = urllib.request.Request(
        _url + "?token=" + (token or load_token()),
        data=json.dumps(body).encode(),
        headers={"Content-Type": "application/json"},
        method="POST")
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read().decode())


def call(tool, token=None, timeout=1800, **args):
    """调用一个 MCP 工具，返回解析后的结果对象；协议层出错抛 RuntimeError。"""
    res = rpc("tools/call", {"name": tool, "arguments": args},
              timeout=timeout, token=token)
    if "error" in res:
        raise RuntimeError(res["error"])
    return json.loads(res["result"]["content"][-1]["text"])


# ---------------------------------------------------------------- 设备侧封装

def shell(cmd, timeout_ms=30000, token=None):
    """执行一条设备 shell 命令，返回 stdout 文本。"""
    spend = max(60.0, timeout_ms / 1000.0 + 30.0)
    r = call("shell_exec", token=token, timeout=spend,
             cmd=cmd, timeout_ms=timeout_ms)
    return r.get("output") or ""


def exists(path, token=None):
    out = shell("test -e %s && echo __YES__ || echo __NO__" % shlex.quote(path),
                timeout_ms=15000, token=token)
    return "__YES__" in out


def mkdirp(path, token=None):
    shell("mkdir -p %s" % shlex.quote(path), timeout_ms=15000, token=token)


def rmrf(path, token=None):
    shell("rm -rf %s" % shlex.quote(path), timeout_ms=30000, token=token)


def write_file(path, content, token=None):
    call("file_write", token=token, path=path, content=content)
    return True


def read_text(path, token=None):
    """读设备上的文本文件；不存在或为空返回 None。"""
    out = shell("cat %s 2>/dev/null" % shlex.quote(path),
                timeout_ms=30000, token=token)
    return out if out.strip() else None


def read_json(path, token=None):
    raw = read_text(path, token=token)
    if not raw:
        return None
    try:
        return json.loads(raw)
    except ValueError:
        return None


def fingerprint(token=None):
    """采集构建指纹，让每次验证结果都能归属到具体版本。"""
    def _prop(name):
        try:
            return shell("getprop " + name, timeout_ms=10000, token=token).strip()
        except Exception:
            return ""

    fp = {
        "model": _prop("ro.product.model"),
        "android": _prop("ro.build.version.release"),
        "sdk": _prop("ro.build.version.sdk"),
        "abi": _prop("ro.product.cpu.abi"),
        "app_installed": False,
        "version_name": "",
        "version_code": "",
    }
    try:
        out = shell("dumpsys package %s | grep -E 'versionName|versionCode' | head -2"
                    % APP_PKG, timeout_ms=20000, token=token)
        fp["app_installed"] = "versionName" in out
        for line in out.splitlines():
            line = line.strip()
            if "versionName=" in line:
                fp["version_name"] = line.split("versionName=", 1)[1].strip()
            elif "versionCode=" in line:
                fp["version_code"] = line.split("versionCode=", 1)[1].split()[0].strip()
    except Exception:
        pass
    return fp


def _adb_executable():
    adb = shutil.which("adb")
    if adb:
        return adb

    sdk = os.environ.get("ANDROID_SDK_ROOT") or os.environ.get("ANDROID_HOME")
    if not sdk:
        properties = os.path.abspath(os.path.join(
            os.path.dirname(__file__), "..", "..", "local.properties"))
        try:
            with open(properties, encoding="utf-8") as f:
                for line in f:
                    if line.startswith("sdk.dir="):
                        sdk = line.split("=", 1)[1].strip()
                        sdk = sdk.replace("\\:", ":").replace("\\\\", "\\")
                        break
        except OSError:
            pass
    if sdk:
        candidate = os.path.join(sdk, "platform-tools",
                                 "adb.exe" if os.name == "nt" else "adb")
        if os.path.isfile(candidate):
            return candidate
    return None


def adb_shell(cmd, timeout_ms=30000):
    """通过宿主 ADB shell 执行命令，而非受限的 App shell_exec。"""
    adb = _adb_executable()
    if not adb:
        raise RuntimeError("adb not found; set ANDROID_SDK_ROOT or ANDROID_HOME")
    result = subprocess.run(
        [adb, "shell", cmd], capture_output=True, text=True,
        encoding="utf-8", errors="replace", timeout=timeout_ms / 1000.0)
    if result.returncode != 0:
        raise RuntimeError("adb shell failed (%d): %s" % (
            result.returncode, result.stderr.strip() or result.stdout.strip()))
    return result.stdout


def ensure_forward():
    """PC 上确保 adb 端口转发存在（设备侧运行则跳过）。"""
    adb = _adb_executable()
    if not adb:
        return
    try:
        subprocess.run([adb, "forward", "tcp:%d" % PORT, "tcp:%d" % PORT],
                       capture_output=True, timeout=20)
    except Exception:
        pass


def git_head(root=None):
    """取当前仓库 HEAD（短 sha + 是否 dirty），拿不到返回空。"""
    root = root or os.path.dirname(os.path.dirname(os.path.dirname(
        os.path.abspath(__file__))))
    try:
        sha = subprocess.run(["git", "-C", root, "rev-parse", "--short", "HEAD"],
                             capture_output=True, text=True, encoding="utf-8",
                             errors="replace", timeout=15).stdout.strip()
        dirty = subprocess.run(["git", "-C", root, "status", "--porcelain"],
                               capture_output=True, text=True, encoding="utf-8",
                               errors="replace", timeout=20).stdout.strip()
        return {"head": sha, "dirty": bool(dirty)}
    except Exception:
        return {"head": "", "dirty": None}
