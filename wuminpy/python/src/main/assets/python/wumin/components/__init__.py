"""wumin.components —— 按需联网下载组件（NDK、模型、工具链等）。

App 安装包只带最小运行时，重的组件走这里下载，方便扩展也方便瘦身。

命令行：
    python3 -m wumin.components list
    python3 -m wumin.components install ndk-r29
    python3 -m wumin.components install ndk-r29 --dir /sdcard/ndk
    python3 -m wumin.components remove ndk-r29
    python3 -m wumin.components manifest <url>     # 切换到远程清单

代码里：
    import wumin.components as wc
    wc.install("ndk-r29")
"""
import hashlib
import json
import os
import shutil
import subprocess
import sys
import tarfile
import time
import urllib.request
import zipfile

PKG_DIR = os.path.dirname(os.path.abspath(__file__))
BUNDLED_MANIFEST = os.path.join(PKG_DIR, "manifest.json")


def _files_dir():
    import sysconfig
    bindir = sysconfig.get_config_var("BINDIR") or ""
    if bindir:
        return os.path.dirname(os.path.dirname(bindir))
    return os.path.expanduser("~")


FILES_DIR = _files_dir()
HOME_DIR = os.path.join(FILES_DIR, "home")
CONFIG_DIR = os.path.join(HOME_DIR, ".wumin")
CONFIG_FILE = os.path.join(CONFIG_DIR, "components.json")
CACHE_DIR = os.path.join(FILES_DIR, "cache", "components")


def _load_json(path):
    try:
        with open(path, "r", encoding="utf-8") as f:
            return json.load(f)
    except Exception:
        return None


def _save_json(path, data):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, indent=2)


def load_manifest(refresh=False):
    """合并内置清单、远程清单与本地配置。"""
    config = _load_json(CONFIG_FILE) or {}
    remote_url = config.get("remote_manifest")

    merged = {"version": 1, "components": []}
    seen = {}

    def add(items):
        for item in items or []:
            cid = item.get("id")
            if not cid:
                continue
            if cid in seen:
                seen[cid].update(item)
            else:
                seen[cid] = dict(item)
                merged["components"].append(seen[cid])

    bundled = _load_json(BUNDLED_MANIFEST) or {}
    add(bundled.get("components"))

    if remote_url and (refresh or not os.path.exists(CONFIG_FILE)):
        try:
            with urllib.request.urlopen(remote_url, timeout=30) as r:
                add(json.loads(r.read().decode("utf-8")).get("components"))
        except Exception as exc:
            print("[components] 远程清单加载失败: %s" % exc)

    add(config.get("components"))
    return merged


def find(component_id):
    for c in load_manifest().get("components", []):
        if c.get("id") == component_id:
            return c
    return None


def list_components():
    return load_manifest().get("components", [])


def is_installed(component):
    target = install_dir(component)
    check = component.get("verify_path")
    if check:
        return os.path.exists(os.path.join(target, check))
    return os.path.isdir(target) and any(os.scandir(target))


def install_dir(component):
    rel = component.get("install_to", "home/components/%s" % component["id"])
    if rel.startswith("/"):
        return rel
    return os.path.join(FILES_DIR, rel)


def _url_candidates(url):
    """给国内网络加一层加速镜像。"""
    candidates = [url]
    if url.startswith("https://github.com/"):
        candidates.insert(0, "https://ghproxy.net/" + url)
        candidates.insert(1, "https://ghfast.top/" + url)
    return candidates


def download(component, dest=None, timeout=60):
    os.makedirs(CACHE_DIR, exist_ok=True)
    name = os.path.basename(component["url"].split("?")[0])
    dest = dest or os.path.join(CACHE_DIR, name)

    if os.path.isfile(dest) and component.get("size"):
        if os.path.getsize(dest) == component["size"]:
            print("[components] 已下载: %s" % dest)
            return dest

    last_error = None
    for url in _url_candidates(component["url"]):
        try:
            print("[components] 下载 %s" % url)
            _download_with_progress(url, dest, timeout)
            if component.get("size") and os.path.getsize(dest) != component["size"]:
                raise IOError("大小不匹配: %d != %d" % (os.path.getsize(dest), component["size"]))
            return dest
        except Exception as exc:
            last_error = exc
            print("[components] 失败: %s" % exc)
            if os.path.exists(dest):
                try:
                    os.remove(dest)
                except OSError:
                    pass
    raise IOError("下载失败: %s" % last_error)


def _download_with_progress(url, dest, timeout=60):
    req = urllib.request.Request(url, headers={"User-Agent": "wuminpy-components"})
    with urllib.request.urlopen(req, timeout=timeout) as resp, open(dest, "wb") as out:
        total = int(resp.headers.get("Content-Length") or 0)
        done = 0
        last = 0
        while True:
            chunk = resp.read(256 * 1024)
            if not chunk:
                break
            out.write(chunk)
            done += len(chunk)
            if total and time.time() - last > 1:
                last = time.time()
                print("\r[components] %5.1f%% %d/%d MB" % (
                    done * 100.0 / total, done // 1048576, total // 1048576), end="", flush=True)
        print("")


def verify(component, path):
    expected = (component.get("sha256") or "").lower()
    if not expected:
        raise IOError("清单缺少 sha256，拒绝安装（安全策略）")
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    actual = h.hexdigest()
    if actual != expected:
        raise IOError("sha256 不匹配: %s != %s" % (actual, expected))
    return True


def _extract(archive, target):
    os.makedirs(target, exist_ok=True)
    lower = archive.lower()
    tar_bin = os.path.join(FILES_DIR, "usr/bin/tar")
    if lower.endswith((".tar.xz", ".txz")) and os.path.exists(tar_bin):
        print("[components] 解压中（系统 tar）...")
        subprocess.run([tar_bin, "-xJf", archive, "-C", target], check=True)
        return
    if lower.endswith((".tar.gz", ".tgz")) and os.path.exists(tar_bin):
        print("[components] 解压中（系统 tar）...")
        subprocess.run([tar_bin, "-xzf", archive, "-C", target], check=True)
        return
    if lower.endswith(".zip"):
        print("[components] 解压中（zip）...")
        with zipfile.ZipFile(archive) as z:
            z.extractall(target)
        return
    print("[components] 解压中（Python tarfile，较慢）...")
    mode = "r:xz" if lower.endswith((".tar.xz", ".txz")) else "r:gz"
    with tarfile.open(archive, mode) as t:
        t.extractall(target)


def install(component_id, target_dir=None, keep_archive=True):
    component = find(component_id)
    if not component:
        raise KeyError("未知组件: %s（先看 python3 -m wumin.components list）" % component_id)

    if target_dir:
        component = dict(component, install_to=target_dir)

    if is_installed(component):
        print("[components] 已安装: %s -> %s" % (component_id, install_dir(component)))
        return install_dir(component)

    archive = download(component)
    verify(component, archive)

    target = install_dir(component)
    print("[components] 安装到 %s" % target)
    _extract(archive, target)

    for rel in component.get("exec", []):
        exe = os.path.join(target, rel)
        if os.path.isfile(exe):
            try:
                os.chmod(exe, 0o755)
            except OSError:
                pass
    check = component.get("verify_path")
    if check and not os.path.exists(os.path.join(target, check)):
        raise IOError("安装校验失败，缺少 %s" % check)

    if not keep_archive and os.path.exists(archive):
        os.remove(archive)

    print("[components] 完成: %s" % component_id)
    if component_id.startswith("ndk"):
        print("[components] 新开终端后 clang/pip 会自动可用（.bashrc 自动探测 ~/ndk）")
    return target


def remove(component_id):
    component = find(component_id)
    if not component:
        raise KeyError("未知组件: %s" % component_id)
    target = install_dir(component)
    if os.path.isdir(target):
        shutil.rmtree(target)
        print("[components] 已删除 %s" % target)
    else:
        print("[components] 未安装: %s" % component_id)


def set_remote_manifest(url):
    config = _load_json(CONFIG_FILE) or {}
    config["remote_manifest"] = url
    _save_json(CONFIG_FILE, config)
    print("[components] 远程清单: %s" % url)


def _human(size):
    if not size:
        return "?"
    for unit in ("B", "KB", "MB", "GB"):
        if size < 1024:
            return "%.1f %s" % (size, unit)
        size /= 1024.0
    return "%.1f TB" % size


def main(argv):
    if len(argv) < 2 or argv[1] in ("-h", "--help", "help"):
        print(__doc__)
        return 0
    cmd = argv[1]
    if cmd == "list":
        for c in list_components():
            mark = "✓" if is_installed(c) else " "
            print("%s %-14s %-8s %-30s %s" % (
                mark, c["id"], c.get("version", ""), _human(c.get("size")),
                c.get("name", "")))
        return 0
    if cmd == "install":
        if len(argv) < 3:
            print("用法: python3 -m wumin.components install <id> [--dir 目录]")
            return 1
        target = None
        if "--dir" in argv:
            target = argv[argv.index("--dir") + 1]
        install(argv[2], target_dir=target)
        return 0
    if cmd == "remove":
        remove(argv[2])
        return 0
    if cmd == "manifest":
        set_remote_manifest(argv[2])
        return 0
    print(__doc__)
    return 1


if __name__ == "__main__":
    sys.exit(main(sys.argv))
