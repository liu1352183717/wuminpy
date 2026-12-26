"""专用测试机上的进程长稳测试。按 PID 统计堆分配、PSS、线程和文件描述符。"""
import argparse
import json
from pathlib import Path
import re
import statistics
import subprocess
import sys
import tempfile
import time

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "bridge"))
import device


def adb(command):
    return subprocess.check_output(["adb", "shell", command], encoding="utf-8",
                                   errors="replace", timeout=20)


def sample(pid, name):
    raw = adb(f"dumpsys meminfo {pid}")
    if f"in pid {pid} [{name}]" not in raw:
        raise RuntimeError(f"进程已退出或 PID 已变更: {name} {pid}")
    stats = {"pid": pid}
    for label, key in (("Native Heap", "nativeAllocKb"), ("Dalvik Heap", "javaAllocKb")):
        row = re.search(r"^\s*" + label + r"\s+([\d ]+)", raw, re.M)
        if not row or len(row[1].split()) < 6:
            raise ValueError(f"无法解析 {label}")
        stats[key] = int(row[1].split()[-2])
    stats["pssKb"] = int(re.search(r"^\s*TOTAL\s+(\d+)", raw, re.M)[1])
    proc = adb(f"su -c 'cd /proc/{pid} && ls fd | wc -l; grep ^Threads: status'")
    stats["fds"] = int(proc.strip().splitlines()[0])
    stats["threads"] = int(re.search(r"Threads:\s+(\d+)", proc)[1])
    return stats


def call(tool, **kw):
    result = device.call(tool, timeout=45, **kw)
    if result.get("ok") is False:
        raise RuntimeError(str(result)[:600])
    return result


def until(check, timeout=20):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        value = check()
        if value:
            return value
        time.sleep(0.15)
    raise TimeoutError("等待进程回收或任务完成超时")


def idle():
    pool = call("script_pool", action="status")
    return pool["busy"] == 0 and pool["queued"] == 0


SETUP = """
import gc, json, os, javabridge, wumin.proxy as proxy
from wumin.bridge import JavaClass
from wumin.util import resources
Thread = JavaClass("java.lang.Thread")
class Listener(JavaClass("java.lang.Runnable"), metaclass=proxy.JavaProxyMeta):
    def run(self):
        self.hits += 1
def exercise(n):
    for _ in range(n):
        obj = Listener()
        obj.hits = 0
        try:
            Thread(obj).run()
            if obj.hits != 1:
                raise AssertionError("lost callback")
        finally:
            javabridge.release_object(obj.__proxy__.ref)
def snapshot():
    gc.collect()
    print(json.dumps(dict(pid=os.getpid(), callbacks=len(resources._callbacks),
        proxies=sum(map(len, proxy._script_proxies.values())),
        handles=sum(map(len, proxy._script_java_to_py.values())))))
"""


def evaluate(code):
    result = call("python_eval", engine="app", code=code, timeout_ms=25000)
    if not result.get("session"):
        raise RuntimeError("未在常驻会话中执行")
    return result["output"]


def run(args, rows, start):
    device.ensure_forward()
    if not idle():
        raise RuntimeError("已有脚本或会话运行，请使用空闲测试机")
    processes = call("runtime_list_processes")
    pkg = processes["package"]
    main = next(p["pid"] for p in processes["processes"] if p["self"])

    expected_ids = []

    def record(phase, iteration, session=None):
        row = dict(phase=phase, iteration=iteration, main=sample(main, pkg))
        if session:
            info = json.loads(evaluate("snapshot()").strip().splitlines()[-1])
            if info["pid"] != session["pid"]:
                raise RuntimeError("会话进程被替换")
            row["session"] = {**sample(info["pid"], session["process"]), **info}
        tasks = call("runtime_list_tasks", limit=200)["tasks"]
        row["history"] = sum("finishedAtMs" in t for t in tasks)
        row["elapsedSec"] = round(time.monotonic() - start, 2)
        rows.append(row)
        print(json.dumps(row), flush=True)
        if row["history"] > 64:
            raise AssertionError("历史任务超过 64 条")
        if expected_ids and not set(expected_ids).issubset(t["id"] for t in tasks):
            raise AssertionError("最近结束的任务被提前淘汰")
        if session and any(info[k] for k in ("callbacks", "proxies", "handles")):
            raise AssertionError("资源登记未回到空闲状态")

    record("idle", 0)
    if args.requests:
        try:
            evaluate(SETUP + "\nexercise(50)")
            session = next(p for p in call("runtime_list_processes")["processes"]
                           if p["role"] == "session")
            record("requests", 0, session)
            for i in range(1, args.requests + 1):
                evaluate(f"exercise({args.proxies})")
                if i % args.every == 0 or i == args.requests:
                    record("requests", i, session)
        finally:
            call("python_session", action="stop")
            until(idle)
        record("stopped", 0)

    if args.scripts:
        path = f"/sdcard/PYScripts/_memory_{time.time_ns()}.py"
        try:
            device.write_file(path, SETUP + "\nexercise(10)\n")
            record("scripts", 0)
            for i in range(1, args.scripts + 1):
                sid = call("python_run", path=path)["scriptId"]
                until(idle)
                task = next(t for t in call("runtime_list_tasks", limit=10)["tasks"]
                            if t["id"] == sid)
                if task["state"] != "FINISHED":
                    raise RuntimeError(str(task))
                expected_ids.append(sid)
                del expected_ids[:-64]
                if i % args.script_every == 0 or i == args.scripts:
                    record("scripts", i)
        finally:
            device.rmrf(path)
    # 生命周期线程池空闲 30 秒后才回收，避免把正常的常驻时间当成线程泄漏。
    time.sleep(args.cooldown)
    record("idle", 1)


def summarize(rows):
    summary = {}
    for phase, role in (("requests", "session"), ("requests", "main"), ("scripts", "main")):
        series = [r[role] for r in rows if r["phase"] == phase and r["iteration"] > 0]
        if not series:
            continue
        n = min(3, max(1, len(series) // 2))
        metrics = {}
        for key in ("javaAllocKb", "nativeAllocKb", "pssKb", "threads", "fds"):
            values = [point[key] for point in series]
            metrics[key] = dict(firstMedian=statistics.median(values[:n]),
                                lastMedian=statistics.median(values[-n:]), peak=max(values))
        summary[f"{phase}.{role}"] = dict(samples=len(series), window=n, metrics=metrics)
    return summary


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--requests", type=int, default=500)
    parser.add_argument("--proxies", type=int, default=10)
    parser.add_argument("--every", type=int, default=50)
    parser.add_argument("--scripts", type=int, default=80)
    parser.add_argument("--script-every", type=int, default=8)
    parser.add_argument("--cooldown", type=int, default=35, help="最后一次空闲采样前等待的秒数")
    parser.add_argument("--out", type=Path)
    args = parser.parse_args()
    if min(args.requests, args.scripts, args.proxies, args.cooldown) < 0 or min(args.every, args.script_every) < 1:
        parser.error("轮数和等待时间不能为负，采样间隔必须大于零")
    path = args.out or Path(tempfile.gettempdir()) / f"wumin_memory_{time.time_ns()}.json"
    rows = []
    start = time.monotonic()
    completed = False
    try:
        run(args, rows, start)
        completed = True
    finally:
        report = dict(config=vars(args), completed=completed, samples=rows, summary=summarize(rows))
        path.write_text(json.dumps(report, indent=2, default=str), encoding="utf-8")
        for key, stats in report["summary"].items():
            print(key, " ".join(f"{k}={v['firstMedian']}->{v['lastMedian']}"
                               for k, v in stats["metrics"].items()))
        print("report:", path)


if __name__ == "__main__":
    main()
