#!/usr/bin/env python3
"""增量代码门禁：把《代码审查标准》里能机器判定的条目变成可执行检查。

对应 wuminpy/docs/code-review-standard.md 的 L0 机器层与 §5 中可自动化的条目。
设计约束（见标准 §1.2 原则二"只对增量负责"）：

1. 存量违规通过 baseline 冻结，不阻塞；只有**新增**违规才失败。
2. `--changed` 只检查本次改动涉及的文件，用于 PR 门禁。
3. 不做风格格式化（那是 ktlint 的事），只查语义/安全/构建类硬规则。

用法：
    python tools/quality_gate.py --staged             # 私仓提交，只检查暂存区
    python tools/quality_gate.py --changed            # PR 门禁（对比 --base）
    python tools/quality_gate.py --all                # 全量扫描（周检）
    python tools/quality_gate.py --all --update-baseline   # 删除已解决的存量记录
    python tools/quality_gate.py --changed --github   # 输出 GitHub Actions 注解

退出码：0 通过；1 存在未冻结的 S0/S1/S2；2 用法或环境错误。
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
BASELINE_PATH = ROOT / "tools" / "quality_gate_baseline.json"

SKIP_DIR_PARTS = {
    "build", ".gradle", ".git", "legacy", "docs", "site", "node_modules",
    "jniLibs", "assets",
}
SKIP_DIR_PREFIXES = (
    "python/src/main/assets/",
    "app/src/main/assets/",
)
# 门禁脚本自身含规则文本，扫描自己必然误报
SKIP_SELF = {"tools/quality_gate.py"}

HOST_NATIVE_SO = ROOT / "python/src/main/jniLibs/arm64-v8a/libwuminpy.so"
STANDALONE_NATIVE_SO = ROOT / "standalone-template/jniLibs/arm64-v8a/libwuminpy.so"
TERMINAL_COMMAND_SRC = "modules/feature/merminal/src/main/cpp/terminal_command.c"
TERMINAL_COMMAND_SO = "modules/feature/merminal/src/main/jniLibs/arm64-v8a/libwumin_command.so"


INDEX: dict[str, bytes] | None = None
APP_BUILD = "app/build.gradle.kts"


def exists(path: Path) -> bool:
    return path.is_file() if INDEX is None else rel(path) in INDEX


def read_text(path: Path) -> str:
    if INDEX is None:
        return path.read_text(encoding="utf-8")
    return INDEX[rel(path)].decode("utf-8")


def _sha256_file(path: Path) -> str:
    if INDEX is not None:
        return hashlib.sha256(INDEX[rel(path)]).hexdigest()
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()

KOTLIN = {".kt"}
BUILD = {".kts", ".gradle", ".sh", ".bat", ".py", ".properties"}
PYTHON = {".py"}
SOURCE_SUFFIXES = KOTLIN | BUILD | {".java"}

# rule: id / sev / exts / pattern / msg / ref
RULES = [
    {
        "id": "kotlin-double-bang",
        "sev": "S1",
        "exts": KOTLIN,
        "pattern": r"!!(?!=)",
        "msg": "禁止 !!：改用 ?. / ?: / requireNotNull 并说明非空依据",
        "ref": "§5.2",
    },
    {
        "id": "kotlin-empty-catch",
        "sev": "S1",
        "exts": KOTLIN,
        "pattern": r"catch\s*\([^)]*\)\s*\{\s*\}",
        "msg": "空 catch：至少记录日志或转换为失败结果",
        "ref": "§5.2",
    },
    {
        "id": "kotlin-swallow-result",
        "sev": "S1",
        "exts": KOTLIN,
        "pattern": r"runCatching[\s\S]{0,400}?\.(getOrNull|getOrDefault)\s*\(",
        "msg": "runCatching 后取 getOrNull 当成功用，会静默失败；须记录或返回带原因的结果",
        "ref": "§5.2",
    },
    {
        "id": "kotlin-global-scope",
        "sev": "S1",
        "exts": KOTLIN,
        "pattern": r"\bGlobalScope\b",
        "msg": "禁止 GlobalScope：用 lifecycleScope / viewModelScope / 可取消的自建 scope",
        "ref": "§5.8",
    },
    {
        "id": "kotlin-print-stacktrace",
        "sev": "S2",
        "exts": KOTLIN,
        "pattern": r"\.printStackTrace\s*\(\s*\)",
        "msg": "printStackTrace 不会进日志系统：用 Log.e(TAG, msg, e)",
        "ref": "§5.2",
    },
    {
        "id": "kotlin-hardcoded-color",
        "sev": "S2",
        "exts": KOTLIN,
        "pattern": r"Color\.parseColor\s*\(\s*\"#|0x[fF]{2}[0-9a-fA-F]{6}",
        "msg": "颜色硬编码：走主题属性或 colors.xml 语义色，否则夜间模式会出错",
        "ref": "§5.9",
    },
    {
        "id": "kotlin-notify-dataset-changed",
        "sev": "S3",
        "exts": KOTLIN,
        "pattern": r"notifyDataSetChanged\s*\(\s*\)",
        "msg": "notifyDataSetChanged 全量刷新：改用 DiffUtil / ListAdapter",
        "ref": "§5.8",
    },
    {
        "id": "kotlin-system-exit",
        "sev": "S2",
        "exts": KOTLIN,
        "pattern": r"\b(exitProcess|System\.exit)\s*\(",
        "msg": "进程级退出：Android 上应走 finish()/状态回调，避免宿主被直接杀掉",
        "ref": "§5.1",
    },
    {
        "id": "build-hardcoded-abs-path",
        "sev": "S0",
        "exts": {".kts", ".gradle", ".sh", ".bat", ".properties"},
        "pattern": r"(?<![\w.])[A-Za-z]:[\\/]{1,2}[\w.-]+|(?<![\w.])/(home|Users|root|opt|mnt)/",
        "msg": "构建脚本硬编码绝对路径：用环境变量 / local.properties / 相对路径",
        "ref": "§5.6",
    },
    {
        "id": "py-hardcoded-abs-path",
        "sev": "S2",
        "exts": PYTHON,
        "pattern": r"(?<![\w.])[A-Za-z]:[\\/]{1,2}[\w.-]+|(?<![\w.])/(home|Users|root|opt|mnt)/",
        "msg": "脚本硬编码绝对路径：换机器即失效，改为参数或相对路径",
        "ref": "§5.6",
    },
    {
        "id": "build-cmd-exe-dependency",
        "sev": "S1",
        "exts": {".kts", ".gradle", ".sh", ".bat"},
        "pattern": r"\bcmd(\.exe)?\s*/\s*[cCkK]\b",
        "msg": "依赖 cmd.exe：非 Windows 环境直接失败，改用跨平台调用",
        "ref": "§5.6",
    },
    {
        "id": "py-shell-true",
        "sev": "S0",
        "exts": PYTHON,
        "pattern": r"shell\s*=\s*True",
        "msg": "subprocess shell=True 存在命令注入面：改用参数数组",
        "ref": "§5.7",
    },
    {
        "id": "py-os-system",
        "sev": "S1",
        "exts": PYTHON,
        "pattern": r"\bos\.system\s*\(",
        "msg": "os.system 无法安全传参：改用 subprocess.run([...])",
        "ref": "§5.7",
    },
    {
        "id": "py-eval-exec",
        "sev": "S1",
        "exts": PYTHON,
        "pattern": r"(?<![\w.])(eval|exec)\s*\(",
        "msg": "eval/exec 执行动态字符串：确认输入可信，否则改用受限解析",
        "ref": "§5.7",
    },
    {
        "id": "secret-literal",
        "sev": "S0",
        "exts": SOURCE_SUFFIXES,
        "pattern": r"(?<![\w?&])(?i:\b(storePassword|keyPassword|api[_-]?key|secret|token))\s*[=:]\s*[\"'][A-Za-z0-9_\-+/=.]{8,}[\"']|BEGIN (RSA |EC |OPENSSH )?PRIVATE KEY",
        "msg": "疑似密钥/口令明文：移出仓库，改用 local.properties 或环境变量",
        "ref": "§5.7",
        "skip_if": r"(?i)(mock|dummy|fake|test|example|placeholder|changeme|xxx|<[^>]*>)",
    },
]

COMMENT_PREFIXES = ("//", "*", "/*", "#", "--")


def rel(path: Path) -> str:
    return path.relative_to(ROOT).as_posix()


def iter_sources(only: list[str] | None = None):
    if only is not None:
        for name in only:
            if name in SKIP_SELF:
                continue
            # 与 --all 同一口径：assets 下的 Python 资产/文档等目录不进入增量质量门禁。
            if any(name.startswith(pref) for pref in SKIP_DIR_PREFIXES):
                continue
            p = ROOT / name
            if p.suffix in SOURCE_SUFFIXES and exists(p):
                yield p
        return
    for dirpath, dirnames, filenames in os.walk(ROOT):
        dirnames[:] = [d for d in dirnames if d not in SKIP_DIR_PARTS]
        for fn in filenames:
            p = Path(dirpath) / fn
            r = rel(p)
            if r in SKIP_SELF:
                continue
            if any(r.startswith(pref) for pref in SKIP_DIR_PREFIXES):
                continue
            if p.suffix not in SOURCE_SUFFIXES:
                continue
            yield p


def is_comment_line(line: str) -> bool:
    return line.lstrip().startswith(COMMENT_PREFIXES)


def scan_file(path: Path) -> list[dict]:
    try:
        text = read_text(path)
    except (OSError, UnicodeError) as error:
        return [dict(rule="read-source", sev="S1", ref="AGENTS.md §7", msg=str(error),
                     file=rel(path), line=1, index=0, snippet="请检查文件权限和 UTF-8 编码")]
    relpath = rel(path)
    ext = path.suffix
    out: list[dict] = []
    lines = text.split("\n")
    for rule in RULES:
        if ext not in rule["exts"]:
            continue
        occurrences: dict[str, int] = {}
        for m in re.finditer(rule["pattern"], text):
            skip = rule.get("skip_if")
            if skip and re.search(skip, m.group(0)):
                continue
            start = m.start()
            line_no = text.count("\n", 0, start) + 1
            line = lines[line_no - 1]
            if is_comment_line(line):
                continue
            # 同文件删掉一个旧问题再引入另一个，不能靠相同的序号继承豁免。
            key = hashlib.sha256((line.strip() + "\n" + m[0]).encode()).hexdigest()[:20]
            idx = occurrences.get(key, 0)
            occurrences[key] = idx + 1
            out.append(
                {
                    "rule": rule["id"],
                    "sev": rule["sev"],
                    "ref": rule["ref"],
                    "msg": rule["msg"],
                    "file": relpath,
                    "line": line_no,
                    "index": idx,
                    "match": key,
                    "snippet": "" if rule["id"] == "secret-literal" else line.strip()[:160],
                }
            )
    return out


def fingerprint(v: dict) -> str:
    return f"{v['rule']}|{v['file']}|{v.get('match', '')}|{v['index']}"


def load_baseline() -> set[str]:
    if not exists(BASELINE_PATH):
        return set()
    try:
        data = json.loads(read_text(BASELINE_PATH))
    except json.JSONDecodeError:
        print(f"baseline 解析失败，按空处理：{BASELINE_PATH}", file=sys.stderr)
        return set()
    return set(data.get("frozen", []))


def save_baseline(frozen: list[str]) -> None:
    payload = {
        "note": "存量违规冻结清单，由 tools/quality_gate.py --update-baseline 生成；不要手工编辑",
        "count": len(frozen),
        "frozen": sorted(frozen),
    }
    BASELINE_PATH.write_text(
        json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8", newline="\n"
    )


def git(*args: str) -> str:
    proc = subprocess.run(["git", "-C", str(ROOT), *args], capture_output=True)
    if proc.returncode:
        raise RuntimeError(proc.stderr.decode("utf-8", "replace").strip() or "git 调用失败")
    return proc.stdout.decode("utf-8")


def git_changed(base: str, staged: bool = False) -> tuple[list[str], str]:
    # -z 保留中文、空格和换行。把重命名拆成删除和新增，移出资源目录也要升版。
    args = ["diff", "--relative", "--name-only", "--no-renames", "-z"]
    if staged:
        args.append("--cached")
        ref = "HEAD" if git("rev-parse", "--revs-only", "HEAD").strip() else ""
    else:
        ref = git("merge-base", base or "HEAD", "HEAD").strip()
        args.append(ref)
    changed = set(git(*args, "--", ".").split("\0"))
    if not staged:
        changed.update(git("ls-files", "--others", "--exclude-standard", "-z", "--", ".").split("\0"))
    return sorted(changed - {""}), ref


def asset_version(source: str) -> int:
    versions = re.findall(r'(?m)^\s*buildConfigField\s*\(\s*"int"\s*,\s*"ASSET_BUNDLE_VERSION"\s*,\s*"(\d+)"', source)
    if len(versions) != 1:
        raise ValueError("请在 app/build.gradle.kts 声明唯一的整数 ASSET_BUNDLE_VERSION")
    return int(versions[0])


def check_asset_version(changed: list[str], base: str) -> list[dict]:
    # 资产目录下会随 ASSET_BUNDLE_VERSION 重新抽取的都是资产（.py/数据文件），
    # 不只是 .py；只排除运行时生成的 __pycache__ 字节码。
    prefix = "python/src/main/assets/python/wumin"
    packages = [p for p in changed
                if p.startswith(prefix) and "__pycache__/" not in p
                and not p.endswith((".pyc", ".pyo"))]
    if not packages or not base or not git("ls-tree", base, "--", APP_BUILD):
        return []
    try:
        previous = asset_version(git("show", base + ":./" + APP_BUILD))
        current = asset_version(read_text(ROOT / APP_BUILD)) if exists(ROOT / APP_BUILD) else 0
        if current > previous:
            return []
        message = f"Python 资源有变化，请提高 ASSET_BUNDLE_VERSION（基线 {previous}，当前 {current}）"
    except ValueError as error:
        message = str(error)
    return [dict(rule="asset-bundle-version", sev="S1", ref="AGENTS.md §2", msg=message,
                 file=APP_BUILD, line=1, index=0, snippet=packages[0])]


def structural_checks(changed: list[str]) -> list[dict]:
    """跨文件一致性：单文件扫描发现不了的规则（§5.6 预编译产物与模板）。"""
    out: list[dict] = []
    if not changed:
        return out
    c_sources = [f for f in changed if f.startswith("python/src/main/c/")
                 and f.endswith((".c", ".cc", ".cpp", ".h", ".hpp"))]
    c_sources.extend(f for f in changed if f.startswith("python/src/main/cython/")
                     and (f.endswith((".pyx", ".pxi", ".pxd"))
                          or Path(f).name in {"bridge.py", "proxy.py", "jtypes.py", "javaerror.py"}))
    so_changed = rel(HOST_NATIVE_SO) in changed and exists(HOST_NATIVE_SO)
    # 诊断开关只改方法表守卫、Debug .so 字节不变时，允许用二进制检查证据代替 .so 变更。
    diag_evidence_ok = False
    if any(f.endswith("diag_switch_binary_check.json") for f in changed):
        try:
            ev = ROOT / "backup" / "diag_switch_binary_check.json"
            diag_evidence_ok = json.loads(read_text(ev) if exists(ev) else "{}").get("ok") is True
        except (OSError, ValueError, json.JSONDecodeError):
            diag_evidence_ok = False
    if c_sources and not so_changed and not diag_evidence_ok:
        out.append(
            {
                "rule": "native-lib-out-of-sync",
                "sev": "S0",
                "ref": "§5.6",
                "msg": "改了 C/Cython 源码但未更新 libwuminpy.so：设备上跑的仍是旧二进制",
                "file": c_sources[0],
                "line": 1,
                "index": 0,
                "snippet": "python/src/main/jniLibs/arm64-v8a/libwuminpy.so 未在本次改动中",
            }
        )
    # 终端命令助手是预编译的可执行文件，Gradle 不重编它；改了源码要重跑构建脚本。
    if (TERMINAL_COMMAND_SRC in changed and TERMINAL_COMMAND_SO not in changed
            and exists(ROOT / TERMINAL_COMMAND_SO)):
        out.append(
            {
                "rule": "terminal-command-out-of-sync",
                "sev": "S1",
                "ref": "§5.6",
                "msg": "改了 terminal_command.c 但未更新 libwumin_command.so：请跑 tools/build_terminal_command.py",
                "file": TERMINAL_COMMAND_SRC,
                "line": 1,
                "index": 0,
                "snippet": TERMINAL_COMMAND_SO + " 未在本次改动中",
            }
        )
    # 宿主与独立模板的预编译桥必须逐字节一致：TemplateInflater 虽会从宿主注入，
    # 但模板 APK 自带 jniLibs 时旧 .so 仍可能被打包/被误用。
    if exists(HOST_NATIVE_SO) and exists(STANDALONE_NATIVE_SO):
        host_hash = _sha256_file(HOST_NATIVE_SO)
        tpl_hash = _sha256_file(STANDALONE_NATIVE_SO)
        if host_hash != tpl_hash:
            out.append(
                {
                    "rule": "standalone-native-lib-out-of-sync",
                    "sev": "S1",
                    "ref": "§5.6",
                    "msg": "standalone-template 的 libwuminpy.so 与宿主预编译产物不一致",
                    "file": "standalone-template/jniLibs/arm64-v8a/libwuminpy.so",
                    "line": 1,
                    "index": 0,
                    "snippet": f"host={host_hash[:12]} template={tpl_hash[:12]}",
                }
            )
    tpl = [f for f in changed if f.startswith("standalone-template/")]
    # template.apk 不含 native 桥（实测 unzip -l 无 libwuminpy.so），运行时由
    # TemplateInflater 从宿主注入；只改 jniLibs 无需刷新被 .gitignore 排除的模板 APK。
    tpl_needs_apk = [f for f in tpl if "/jniLibs/" not in f]
    # template.apk 被 .gitignore 排除、不入库，且每次构建 merge*Assets 前都会由
    # refreshTemplateApk 重新生成；未跟踪时不可能出现在 git diff 里，不能据此报错。
    apk_rel = "app/src/main/assets/template.apk"
    tracked = subprocess.run(
        ["git", "-C", str(ROOT), "ls-files", "--error-unmatch", apk_rel],
        capture_output=True,
        text=True,
    ).returncode == 0
    apk_changed = any(f.endswith("assets/template.apk") for f in changed)
    if tpl_needs_apk and tracked and not apk_changed:
        out.append(
            {
                "rule": "template-apk-not-refreshed",
                "sev": "S2",
                "ref": "§5.6",
                "msg": "改了 standalone-template 但未刷新 template.apk：打包产物可能仍是旧模板（若 CI 会重建可忽略）",
                "file": tpl[0],
                "line": 1,
                "index": 0,
                "snippet": "app/src/main/assets/template.apk 未在本次改动中",
            }
        )
    return out


SEV_ORDER = {"S0": 0, "S1": 1, "S2": 2, "S3": 3}
SEV_LABEL = {
    "S0": "阻断",
    "S1": "严重",
    "S2": "一般",
    "S3": "轻微",
}


def report(violations: list[dict], github: bool, limit: int = 40) -> None:
    violations.sort(key=lambda v: (SEV_ORDER.get(v["sev"], 9), v["file"], v["line"]))
    for v in violations[:limit]:
        if github:
            print(
                f"::error file={v['file']},line={v['line']},title={v['rule']}::"
                f"[{v['sev']}] {v['msg']}（标准 {v['ref']}）"
            )
        else:
            print(f"[{v['sev']}] {v['rule']}  {v['file']}:{v['line']}")
            print(f"       {v['msg']}（标准 {v['ref']}）")
            if v["snippet"]:
                print(f"       > {v['snippet']}")
    if len(violations) > limit:
        print(f"... 另有 {len(violations) - limit} 条未展示，完整结果见 JSON 输出")


def main() -> int:
    ap = argparse.ArgumentParser(description="增量代码门禁")
    global INDEX
    scope_args = ap.add_mutually_exclusive_group()
    scope_args.add_argument("--staged", action="store_true", help="私仓提交，只检查暂存区")
    scope_args.add_argument("--changed", action="store_true", help="只检查本次改动（PR 门禁）")
    scope_args.add_argument("--all", action="store_true", help="全量扫描")
    ap.add_argument("--base", default=os.environ.get("QUALITY_GATE_BASE", ""), help="对比基线，如 origin/main")
    ap.add_argument("--update-baseline", action="store_true", help="仅移除已解决的存量条目")
    ap.add_argument("--github", action="store_true", help="输出 GitHub Actions 注解")
    ap.add_argument("--json", default="", help="把未冻结违规写入该 JSON 文件")
    args = ap.parse_args()

    if args.update_baseline and not args.all:
        ap.error("更新基线必须使用 --all，避免用增量结果覆盖全部基线")

    changed: list[str] = []
    base_used = ""
    if not args.all:
        try:
            changed, base_used = git_changed(args.base, args.staged)
            if args.staged:
                from repo_guard import staged_files
                needed = {f for f in changed if Path(f).suffix in SOURCE_SUFFIXES}
                needed.update({APP_BUILD, rel(BASELINE_PATH), rel(HOST_NATIVE_SO),
                               rel(STANDALONE_NATIVE_SO), "backup/diag_switch_binary_check.json"})
                INDEX = staged_files(needed.__contains__)
        except RuntimeError as exc:
            print(f"无法获取改动列表：{exc}", file=sys.stderr)
            return 2
        targets = changed
        if not targets:
            print(f"本次相对 {base_used} 无源码改动，门禁跳过。")
            return 0
    else:
        targets = None

    violations: list[dict] = []
    for p in iter_sources(targets):
        violations.extend(scan_file(p))
    violations.extend(structural_checks(changed))
    violations.extend(check_asset_version(changed, base_used))

    frozen = load_baseline()
    if args.update_baseline:
        kept = frozen.intersection(fingerprint(v) for v in violations)
        save_baseline(sorted(kept))
        print(f"已删除 {len(frozen) - len(kept)} 条过期记录 → {rel(BASELINE_PATH)}")
    fresh = [v for v in violations if fingerprint(v) not in frozen]

    scope = f"改动文件 {len(changed)} 个（base={base_used}）" if not args.all else "全量"
    print(f"== quality gate: {scope}，命中 {len(violations)} 条，其中新增 {len(fresh)} 条 ==")

    if args.json:
        Path(args.json).write_text(
            json.dumps(fresh, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
        )

    if not fresh:
        print("通过：没有新增的机器可判定违规。")
        return 0

    report(fresh, args.github)
    blocking = [v for v in fresh if v["sev"] in ("S0", "S1", "S2")]
    counts = {}
    for v in fresh:
        counts[v["sev"]] = counts.get(v["sev"], 0) + 1
    summary = "，".join(f"{k} {SEV_LABEL[k]} {counts[k]} 条" for k in sorted(counts) if k in SEV_LABEL)
    print(f"\n合计：{summary}。")
    if blocking:
        print("按标准 §6.2：S0/S1/S2 未清零，本 PR 不允许合并。")
        return 1
    print("仅 S3 轻微项，可合并（建议顺手修）。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
