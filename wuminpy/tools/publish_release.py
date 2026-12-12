"""把当前版本发布到 Gitee / GitHub Releases（默认只演练，不真的上传）。

做的事：
  1. 校验 app/build.gradle.kts 的 versionName 与 --version 对齐（tag 必须等于版本号）；
  2. 校验 APK / prefix 压缩包存在，算 sha256；
  3. 取 release notes（--notes 指定，默认 release-notes-<version>.md）；
  4. 在两边创建（或复用）Release，并把附件传上去。

依赖只有标准库。令牌从环境变量读，不落盘：
  GITHUB_TOKEN  有 repo 权限的 PAT
  GITEE_TOKEN   Gitee 私人令牌（projects 权限）

用法：
  python wuminpy/tools/publish_release.py --version v2.6.4                     # 演练
  python wuminpy/tools/publish_release.py --version v2.6.4 --apply             # 真发
  python wuminpy/tools/publish_release.py --version v2.6.4 --apply --targets github
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import sys
import urllib.error
import urllib.request
import uuid
from pathlib import Path

PROJECT = Path(__file__).resolve().parents[1]        # wuminpy/
WORKSPACE = PROJECT.parent                            # 仓库根（prefix/ dist/ 在这一层）
APP_GRADLE = PROJECT / "app" / "build.gradle.kts"
APK = PROJECT / "app" / "build" / "outputs" / "apk" / "release" / "app-release.apk"

OWNER = "liu1352183717"
REPO = "wuminpy"

GITHUB_API = "https://api.github.com"
GITEE_API = "https://gitee.com/api/v5"


def sha256_of(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def read_version_name() -> str:
    text = APP_GRADLE.read_text(encoding="utf-8")
    match = re.search(r'versionName\s*=\s*"([^"]+)"', text)
    if not match:
        raise SystemExit(f"[x] 在 {APP_GRADLE} 里找不到 versionName")
    return match.group(1)


def clean(version: str) -> str:
    return version.strip().lstrip("vV")


def request(url: str, method: str = "GET", data: bytes | None = None,
            headers: dict[str, str] | None = None) -> tuple[int, bytes]:
    req = urllib.request.Request(url, data=data, method=method, headers=headers or {})
    try:
        with urllib.request.urlopen(req, timeout=120) as response:
            return response.status, response.read()
    except urllib.error.HTTPError as error:
        return error.code, error.read()


def multipart(fields: dict[str, str], files: dict[str, Path]) -> tuple[bytes, str]:
    boundary = f"----wuminpy{uuid.uuid4().hex}"
    parts: list[bytes] = []
    for name, value in fields.items():
        parts.append(
            f"--{boundary}\r\nContent-Disposition: form-data; name=\"{name}\"\r\n\r\n{value}\r\n"
            .encode("utf-8")
        )
    for name, path in files.items():
        parts.append(
            f"--{boundary}\r\nContent-Disposition: form-data; name=\"{name}\"; "
            f"filename=\"{path.name}\"\r\nContent-Type: application/octet-stream\r\n\r\n"
            .encode("utf-8")
        )
        parts.append(path.read_bytes())
        parts.append(b"\r\n")
    parts.append(f"--{boundary}--\r\n".encode("utf-8"))
    return b"".join(parts), f"multipart/form-data; boundary={boundary}"


def github_release(version: str, notes: str, dry: bool) -> dict | None:
    token = os.environ.get("GITHUB_TOKEN", "").strip()
    if not token:
        print("[!] 没有 GITHUB_TOKEN，跳过 GitHub")
        return None
    headers = {
        "Authorization": f"Bearer {token}",
        "Accept": "application/vnd.github+json",
        "X-GitHub-Api-Version": "2022-11-28",
    }
    # 先查有没有同 tag 的 release，有就复用
    status, body = request(f"{GITHUB_API}/repos/{OWNER}/{REPO}/releases/tags/{version}",
                           headers=headers)
    if status == 200:
        release = json.loads(body)
        print(f"[i] GitHub 已有 Release：{release.get('html_url')}")
        return release
    if dry:
        print(f"[dry] GitHub 会创建 Release {version}")
        return None
    payload = json.dumps({
        "tag_name": version,
        "name": f"WuminPy {version}",
        "body": notes,
        "draft": False,
        "prerelease": False,
    }).encode("utf-8")
    status, body = request(f"{GITHUB_API}/repos/{OWNER}/{REPO}/releases", "POST", payload,
                           {**headers, "Content-Type": "application/json"})
    if status not in (200, 201):
        print(f"[x] GitHub 创建 Release 失败：{status} {body[:300]!r}")
        return None
    release = json.loads(body)
    print(f"[ok] GitHub Release 已创建：{release.get('html_url')}")
    return release


def github_upload(release: dict, path: Path, dry: bool) -> None:
    token = os.environ.get("GITHUB_TOKEN", "").strip()
    if not token:
        return
    if dry:
        print(f"[dry] GitHub 会传附件 {path.name}（{path.stat().st_size}）")
        return
    upload_url = release["upload_url"].split("{")[0]
    url = f"{upload_url}?name={urllib.request.quote(path.name)}"
    status, body = request(url, "POST", path.read_bytes(), {
        "Authorization": f"Bearer {token}",
        "Accept": "application/vnd.github+json",
        "Content-Type": "application/octet-stream",
    })
    if status not in (200, 201):
        if status == 422 and b"already_exists" in body:
            print(f"[ok] GitHub 附件 {path.name} 已存在，跳过")
            return
        print(f"[x] GitHub 上传 {path.name} 失败：{status} {body[:300]!r}")
        return
    print(f"[ok] GitHub 附件 {path.name} 已上传")


def gitee_release(version: str, notes: str, dry: bool) -> dict | None:
    token = os.environ.get("GITEE_TOKEN", "").strip()
    if not token:
        print("[!] 没有 GITEE_TOKEN，跳过 Gitee")
        return None
    query = f"access_token={urllib.request.quote(token)}"
    status, body = request(f"{GITEE_API}/repos/{OWNER}/{REPO}/releases/tags/{version}?{query}")
    if status == 200:
        existing = json.loads(body) if body else None
        if isinstance(existing, dict) and existing.get("id"):
            print(f"[i] Gitee 已有 Release：{existing.get('html_url', existing.get('id'))}")
            return existing
        # Gitee 在“没有这个 tag 的 Release”时会返回 200 + null，继续往下创建
    if dry:
        print(f"[dry] Gitee 会创建 Release {version}")
        return None
    payload = json.dumps({
        "tag_name": version,
        "name": f"WuminPy {version}",
        "body": notes,
        "prerelease": False,
        "target_commitish": "master",
    }).encode("utf-8")
    status, body = request(f"{GITEE_API}/repos/{OWNER}/{REPO}/releases?{query}", "POST",
                           payload, {"Content-Type": "application/json"})
    if status not in (200, 201):
        print(f"[x] Gitee 创建 Release 失败：{status} {body[:300]!r}")
        return None
    release = json.loads(body)
    print(f"[ok] Gitee Release 已创建：{release.get('html_url', release.get('id'))}")
    return release


def gitee_upload(release: dict, path: Path, dry: bool) -> None:
    token = os.environ.get("GITEE_TOKEN", "").strip()
    if not token:
        return
    if dry:
        print(f"[dry] Gitee 会传附件 {path.name}（{path.stat().st_size}）")
        return
    url = (f"{GITEE_API}/repos/{OWNER}/{REPO}/releases/{release['id']}/attach_files"
           f"?access_token={urllib.request.quote(token)}")
    payload, content_type = multipart({}, {"file": path})
    status, body = request(url, "POST", payload, {"Content-Type": content_type})
    if status not in (200, 201):
        print(f"[x] Gitee 上传 {path.name} 失败：{status} {body[:300]!r}")
        return
    print(f"[ok] Gitee 附件 {path.name} 已上传")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--version", required=True, help="tag，例如 v2.6.4")
    parser.add_argument("--notes", help="release notes 文件，默认 release-notes-<version>.md")
    parser.add_argument("--apk", default=str(APK), help="APK 路径")
    parser.add_argument("--prefix", default="",
                        help="prefix 压缩包路径；只有同时给 --with-prefix 才会传")
    parser.add_argument("--with-prefix", action="store_true",
                        help="连 prefix 运行时一起传。只在换过 CPython 运行时/依赖时才需要，"
                             "平时不传：tools/prefix.lock 固定指向首次上传的那个 Release")
    parser.add_argument("--targets", default="github,gitee", help="github,gitee")
    parser.add_argument("--apply", action="store_true", help="真的上传；默认只演练")
    args = parser.parse_args()

    dry = not args.apply
    version = args.version.strip()
    current = read_version_name()
    print(f"[i] 仓库版本 versionName = {current}，准备发布 tag = {version}")
    if clean(current) != clean(version):
        print(f"[x] 版本没对齐：versionName({current}) != tag({version})。"
              f"先把 app/build.gradle.kts 改成 {clean(version)} 再发。", file=sys.stderr)
        return 1

    notes_path = Path(args.notes) if args.notes else PROJECT / f"release-notes-{version}.md"
    if not notes_path.is_absolute():
        notes_path = PROJECT / notes_path
    if not notes_path.is_file():
        print(f"[x] 找不到 release notes：{notes_path}", file=sys.stderr)
        return 1
    notes = notes_path.read_text(encoding="utf-8").strip()

    apk = Path(args.apk)
    if not apk.is_absolute():
        apk = PROJECT / apk
    if not apk.is_file():
        print(f"[x] 找不到 APK：{apk}（先跑 :app:assembleRelease）", file=sys.stderr)
        return 1

    artifacts = [apk]
    if args.with_prefix:
        prefix_arg = args.prefix or str(WORKSPACE / "dist" / "prefix-python3.14-arm64-v8a.zip")
        prefix_zip = Path(prefix_arg)
        if not prefix_zip.is_absolute():
            prefix_zip = WORKSPACE / prefix_zip
        if not prefix_zip.is_file():
            print(f"[x] 找不到 prefix 压缩包：{prefix_zip}（换运行时先跑 tools/pack_prefix.py）",
                  file=sys.stderr)
            return 1
        artifacts.append(prefix_zip)
    else:
        print("[i] 不传 prefix 运行时（自 2.6.6 起只有换 CPython/依赖时才加 --with-prefix）")

    print(f"[i] release notes：{notes_path}（{len(notes)} 字符）")
    for item in artifacts:
        print(f"[i] 附件 {item.name}  {item.stat().st_size} B  sha256={sha256_of(item)[:16]}…")
    print(f"[i] 模式：{'演练（加 --apply 才真发）' if dry else '真发'}")

    targets = {item.strip() for item in args.targets.split(",") if item.strip()}
    if "github" in targets:
        release = github_release(version, notes, dry)
        if release:
            for item in artifacts:
                github_upload(release, item, dry)
    if "gitee" in targets:
        release = gitee_release(version, notes, dry)
        if release:
            for item in artifacts:
                gitee_upload(release, item, dry)

    print("[done]")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
