#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""跨模块 MCP 生命周期回归（真机，依赖 App 已开启 MCP 与代理调试工具）。

覆盖：
  1. Python 任务权威终态：FINISHED→completed、ValueError→failed(保留原因)、
     runtime_cancel→cancelled、已完成再取消不得改写状态；
  2. 通用树录制任务身份：通过 app_record_start / app_action record.* 混合入口，
     录制 A 停止后任务立即终态，启动 B 不复用 A 的任务 ID，取消 A 不影响 B；
  3. 等待类任务取消：logs_wait / app_wait_for 经 mcp_tasks cancel 后返回 cancelled；
  4. 后台 shell job：mcp_tasks cancel 后任务与 job 都进入 cancelled。

用法（在 wuminpy 目录或仓库根目录执行）：
  python wuminpy/tests/mcp/lifecycle_regression.py --serial 4306def2
环境需要 adb 已连接且 App 在前台/已授权过 Python 运行环境。
"""
from __future__ import annotations

import argparse
import json
import os
import sys
import threading
import time
import uuid
from pathlib import Path

HERE = Path(__file__).resolve().parent
BRIDGE = HERE.parent / "bridge"
if str(BRIDGE) not in sys.path:
    sys.path.insert(0, str(BRIDGE))


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="跨模块 MCP 生命周期回归")
    parser.add_argument("--serial", default=os.environ.get("ANDROID_SERIAL", ""),
                        help="adb 设备序列号（写入 ANDROID_SERIAL）")
    parser.add_argument("--timeout", type=float, default=30.0,
                        help="单个任务等待终态的超时秒数，默认 30")
    return parser.parse_args()


def main() -> int:
    args = parse_args()
    if args.serial:
        os.environ["ANDROID_SERIAL"] = args.serial
    import device  # noqa: E402

    device.ensure_forward()

    def call(tool: str, timeout: float = 60.0, **kw):
        return device.call(tool, timeout=timeout, **kw)

    def status(task_id: str):
        return call("mcp_tasks", action="status", id=task_id).get("task") or {}

    def wait_terminal(task_id: str, timeout: float | None = None, states=("completed", "failed",
                      "cancelled", "timed_out")):
        deadline = time.time() + (timeout or args.timeout)
        last = {}
        while time.time() < deadline:
            last = status(task_id)
            if last.get("state") in states:
                return last
            time.sleep(0.15)
        raise AssertionError("任务未在超时内进入终态: %s last=%s" % (task_id, last))

    def running_ids(type_: str) -> set[str]:
        out = call("mcp_tasks", action="list", type=type_, state="running", limit=50)
        return {t.get("id", "") for t in (out.get("tasks") or [])}

    def find_new_running(type_: str, before_ids: set[str], needle: str):
        deadline = time.time() + 5
        while time.time() < deadline:
            out = call("mcp_tasks", action="list", type=type_, state="running", limit=20)
            for task in (out.get("tasks") or []):
                if task.get("id") in before_ids:
                    continue
                if task.get("state") not in ("running", "cancelling"):
                    continue
                label = str(task.get("label") or "")
                if needle in label or needle in str(task.get("id") or ""):
                    return task
            time.sleep(0.1)
        raise AssertionError("找不到本轮运行中的 %s 任务（needle=%s）" % (type_, needle))

    run_id = uuid.uuid4().hex[:8]
    remote_dir = "/sdcard/PYScripts/_lifecycle_%s" % run_id
    created_recordings: list[str] = []
    try:
        assert call("shell_exec", cmd="mkdir -p '%s'" % remote_dir, timeout_ms=5000).get("ok")
        # ---------- 1. Python 终态 ----------
        scripts = {
            "ok": "print('LIFECYCLE_OK', flush=True)\n",
            "fail": "raise ValueError('lifecycle_boom')\n",
            "slow": "import time\nprint('LIFECYCLE_START', flush=True)\ntime.sleep(20)\n",
        }
        paths = {}
        for key, body in scripts.items():
            path = "%s/%s.py" % (remote_dir, key)
            assert call("file_write", path=path, content=body).get("ok")
            paths[key] = path

        def run_py(key: str):
            out = call("python_run", path=paths[key])
            assert out.get("ok") and out.get("task_id"), out
            return out["task_id"]

        t_ok = run_py("ok")
        done = wait_terminal(t_ok)
        assert done.get("state") == "completed", done
        print("PASS python FINISHED -> completed", t_ok)

        t_fail = run_py("fail")
        done = wait_terminal(t_fail)
        assert done.get("state") == "failed", done
        assert "ValueError" in (done.get("error") or "") or "lifecycle_boom" in (done.get("error") or ""), done
        print("PASS python ValueError -> failed:", done.get("error"))

        t_cancel = run_py("slow")
        deadline = time.time() + 10
        while time.time() < deadline:
            s = status(t_cancel)
            if s.get("state") == "running":
                break
            time.sleep(0.1)
        cancel_res = call("mcp_tasks", action="cancel", id=t_cancel)
        assert cancel_res.get("ok"), cancel_res
        done = wait_terminal(t_cancel)
        assert done.get("state") == "cancelled", done
        print("PASS python runtime cancel -> cancelled", t_cancel)

        late = call("mcp_tasks", action="cancel", id=t_ok)
        assert late.get("ok") is False and late.get("cancelled") is False, late
        assert status(t_ok).get("state") == "completed"
        print("PASS cancel after finished rejected; state stays completed")

        # ---------- 2. 录制任务身份（混合入口） ----------
        name_a = "lifecycle_A_%s" % run_id
        name_b = "lifecycle_B_%s" % run_id
        a = call("app_record_start", name=name_a)
        assert a.get("ok") and a.get("task_id") and a.get("path"), a
        task_a, path_a = a["task_id"], a["path"]
        created_recordings.append(path_a)
        stop_a = call("app_action", action="record.stop", args={})
        assert stop_a.get("ok"), stop_a
        done_a = wait_terminal(task_a, timeout=10)
        assert done_a.get("state") == "completed", done_a

        b = call("app_action", action="record.start", args={"name": name_b})
        assert b.get("ok") and b.get("task_id") and b.get("path"), b
        task_b, path_b = b["task_id"], b["path"]
        created_recordings.append(path_b)
        assert task_b != task_a, (task_a, task_b)
        rs = call("app_record_status")
        assert rs.get("recording") is True and rs.get("task_id") == task_b, rs

        stale_cancel = call("mcp_tasks", action="cancel", id=task_a)
        assert stale_cancel.get("ok") is False, stale_cancel
        rs = call("app_record_status")
        assert rs.get("recording") is True and rs.get("task_id") == task_b, rs
        assert status(task_b).get("state") == "running"
        assert status(task_a).get("state") == "completed"
        stop_b = call("app_record_stop")
        assert stop_b.get("ok") and stop_b.get("task_id") == task_b, stop_b
        done_b = wait_terminal(task_b, timeout=10)
        assert done_b.get("state") == "completed", done_b
        print("PASS recording A/B generations isolated:", task_a, "!=", task_b)

        # ---------- 2b. 同名录制不覆盖/不混入历史步骤 ----------
        same = "lifecycle_same_%s" % run_id
        old_path = "/sdcard/PYScripts/recordings/%s.app.jsonl" % same
        old_content = ("{\"type\":\"start\",\"mode\":\"tree\",\"name\":\"%s\",\"ts\":1}\n"
                       "{\"type\":\"ui\",\"action\":\"click\",\"desc\":\"__old_action__\",\"ts\":2}\n"
                       "{\"type\":\"stop\",\"ts\":3}\n") % same
        created_recordings.append(old_path)
        assert call("file_write", path=old_path, content=old_content).get("ok")
        fresh = call("app_record_start", name=same)
        assert fresh.get("ok") and fresh.get("path"), fresh
        new_path = fresh["path"]
        created_recordings.append(new_path)
        assert new_path != old_path and new_path.endswith("_2.app.jsonl"), (old_path, new_path)
        assert fresh.get("requested_name") == same, fresh
        assert fresh.get("name") == same + "_2", fresh
        assert not str(fresh["name"]).endswith(".app.jsonl"), fresh
        stop_fresh = call("app_record_stop")
        assert stop_fresh.get("ok") and stop_fresh.get("steps") == 0, stop_fresh
        assert wait_terminal(fresh["task_id"], timeout=10).get("state") == "completed"
        raw_new = device.read_text(new_path) or ""
        assert "__old_action__" not in raw_new, raw_new
        old_after = device.read_text(old_path) or ""
        assert old_after.strip() == old_content.strip(), old_after
        empty_replay = call("app_replay", path=new_path)
        assert empty_replay.get("ok") is False and "没有可回放步骤" in str(empty_replay.get("error")), empty_replay
        # 按返回的 name 回放也必须命中新文件（空录制），不能执行旧文件中的动作
        by_name = call("app_replay", path=fresh["name"])
        assert by_name.get("ok") is False and "没有可回放步骤" in str(by_name.get("error")), by_name
        print("PASS same-name recording uses unique file:", fresh["requested_name"], "->", fresh["name"], new_path)

        # ---------- 3. 等待任务取消 ----------
        box: dict = {}
        wait_needle = "__lifecycle_%s__" % run_id

        def run_logs_wait():
            try:
                box["logs"] = call("logs_wait", text=wait_needle,
                                   timeout_ms=8000, interval_ms=200)
            except Exception as exc:  # noqa: BLE001
                box["logs_err"] = str(exc)

        before = running_ids("logs_wait")
        th = threading.Thread(target=run_logs_wait)
        th.start()
        task = find_new_running("logs_wait", before, wait_needle)
        cancel_res = call("mcp_tasks", action="cancel", id=task["id"])
        assert cancel_res.get("ok"), cancel_res
        th.join(8)
        assert not th.is_alive() and box.get("logs", {}).get("cancelled") is True, box
        assert wait_terminal(task["id"], timeout=5).get("state") == "cancelled"
        print("PASS logs_wait cancelled:", task["id"])

        box.clear()

        def run_ui_wait():
            try:
                box["ui"] = call("app_wait_for", text=wait_needle,
                                 timeout_ms=8000, interval_ms=100)
            except Exception as exc:  # noqa: BLE001
                box["ui_err"] = str(exc)

        before = running_ids("ui_wait")
        th = threading.Thread(target=run_ui_wait)
        th.start()
        task = find_new_running("ui_wait", before, wait_needle)
        cancel_res = call("mcp_tasks", action="cancel", id=task["id"])
        assert cancel_res.get("ok"), cancel_res
        th.join(8)
        assert not th.is_alive() and box.get("ui", {}).get("cancelled") is True, box
        assert wait_terminal(task["id"], timeout=5).get("state") == "cancelled"
        print("PASS app_wait_for cancelled:", task["id"])

        # ---------- 4. shell job 取消 ----------
        job = call("job_start", cmd="sleep 20", name="lifecycle_sleep")
        assert job.get("ok") and job.get("task_id") and job.get("jobId"), job
        time.sleep(0.4)
        cancel_res = call("mcp_tasks", action="cancel", id=job["task_id"])
        assert cancel_res.get("ok"), cancel_res
        done = wait_terminal(job["task_id"], timeout=10)
        assert done.get("state") == "cancelled", done
        js = call("job_status", id=job["jobId"])
        assert js.get("running") is False and js.get("stage") == "cancelled", js
        print("PASS shell_job cancelled:", job["task_id"])

        # ---------- 5. Shell Job 子进程回收：取消/超时后子进程不得继续写文件 ----------
        for label in ("mcp_cancel", "job_cancel", "timeout"):
            marker = "%s/job_%s_%s.txt" % (remote_dir, label, run_id)
            cmd = "(sleep 3; echo child > '%s') & wait" % marker
            job_name = "lc_%s_%s" % (label, run_id)
            kwargs = {"cmd": cmd, "name": job_name}
            if label == "timeout":
                kwargs["timeout_ms"] = 800
            job = call("job_start", **kwargs)
            assert job.get("ok") and job.get("task_id") and job.get("jobId"), job
            time.sleep(0.4)
            if label == "mcp_cancel":
                res = call("mcp_tasks", action="cancel", id=job["task_id"])
                assert res.get("ok") and res.get("cancelled") is True, res
                done = wait_terminal(job["task_id"], timeout=10)
                assert done.get("state") == "cancelled", done
            elif label == "job_cancel":
                res = call("job_cancel", id=job["jobId"])
                assert res.get("ok") and res.get("killed") is True, res
                done = wait_terminal(job["task_id"], timeout=10)
                assert done.get("state") == "cancelled", done
            else:
                done = wait_terminal(job["task_id"], timeout=10)
                assert done.get("state") == "timed_out", done
            js = call("job_status", id=job["jobId"])
            assert js.get("running") is False, js
            # 子进程原本 3 秒后写文件；等待超过 3 秒确认它确实已被回收
            time.sleep(3.2)
            assert not device.exists(marker), "shell 子进程在 %s 后仍写入文件: %s" % (label, marker)
            print("PASS shell_job child process killed after", label)

        # ---------- 6. 超时两阶段：清理确认后才是 timed_out，期间不得有新输出/子进程写入 ----------
        late_marker = "%s/timeout_late_%s.txt" % (remote_dir, run_id)
        # 子进程写文件时间要晚于“750ms 超时 + 250ms SIGTERM 宽限”，才能验证终态后不再有写入
        cmd = "trap '' TERM; echo ready; (sleep 2; echo late > '%s') & wait" % late_marker
        t0 = time.time()
        job = call("job_start", cmd=cmd, name="lc_timeout_late_%s" % run_id, timeout_ms=750)
        assert job.get("ok") and job.get("task_id") and job.get("jobId"), job
        seen_states: list[str] = []
        saw_timing_out = False
        premature: list = []
        done = None
        deadline = time.time() + 8
        while time.time() < deadline:
            st = status(job["task_id"])
            state = st.get("state")
            if state and (not seen_states or seen_states[-1] != state):
                seen_states.append(state)
            if state == "timing_out":
                saw_timing_out = True
            js = call("job_status", id=job["jobId"])
            if state == "timed_out":
                if js.get("running") is not False:
                    premature.append((state, js))
                done = st
                break
            if state in ("failed", "cancelled", "completed"):
                done = st
                break
            time.sleep(0.02)
        assert done is not None and done.get("state") == "timed_out", (seen_states, done)
        assert not premature, premature
        assert saw_timing_out, seen_states
        js = call("job_status", id=job["jobId"])
        assert js.get("running") is False and js.get("stage") == "timeout", js
        # 清理排队与执行确认分离：终态任务应带清理开始时间/排队耗时，且正常排队不触发告警
        assert done.get("cleanup_started_at"), done
        assert isinstance(done.get("queue_wait_ms"), int), done
        assert done.get("queue_warned") is False, done
        assert not device.exists(late_marker), "超时终态时子进程仍存活写出: " + late_marker
        time.sleep(max(0.0, t0 + 2.6 - time.time()))
        assert not device.exists(late_marker), "超时终态后子进程仍写入: " + late_marker
        js2 = call("job_status", id=job["jobId"])
        assert "late" not in (js2.get("output") or ""), js2.get("output")
        print("PASS timeout two-phase, states=%s, no late output" % "->".join(seen_states))

        # ---------- 7. 手动取消与自动超时竞争：终态唯一且接口返回一致 ----------
        race_results = []
        markers = []
        for i, delay in enumerate((0.05, 0.28, 0.33, 0.35, 0.37, 0.90)):
            marker = "%s/race_%d_%s.txt" % (remote_dir, i, run_id)
            markers.append(marker)
            cmd = "trap '' TERM; (sleep 2; echo late > '%s') & wait" % marker
            job = call("job_start", cmd=cmd, name="lc_race_%d_%s" % (i, run_id), timeout_ms=350)
            assert job.get("ok") and job.get("task_id") and job.get("jobId"), job
            time.sleep(delay)
            jc = call("job_cancel", id=job["jobId"])
            done = wait_terminal(job["task_id"], timeout=10)
            state = done.get("state")
            js = call("job_status", id=job["jobId"])
            assert js.get("running") is False, (i, state, jc, js)
            if state == "timed_out":
                assert jc.get("ok") is False and jc.get("killed") is False, (i, state, jc)
                assert js.get("stage") == "timeout", (i, js)
            elif state == "cancelled":
                assert jc.get("ok") is True and jc.get("killed") is True, (i, state, jc)
                assert js.get("stage") == "cancelled", (i, js)
            else:
                raise AssertionError("unexpected race final state: %s %s %s" % (i, state, done))
            race_results.append("%.2f:%s" % (delay, state))
        time.sleep(2.3)
        for marker in markers:
            assert not device.exists(marker), "取消/超时竞争后子进程仍写入: " + marker
        print("PASS cancel/timeout race consistent:", ", ".join(race_results))

        # ---------- 8. 自然结束与取消/超时竞争：执行器权威结果胜出，task 与 job 状态一致 ----------
        natural_results = []
        for i in range(8):
            job = call("job_start", cmd="echo fast", name="lc_natural_%d_%s" % (i, run_id))
            assert job.get("ok") and job.get("task_id") and job.get("jobId"), job
            jc = call("job_cancel", id=job["jobId"])
            done = wait_terminal(job["task_id"], timeout=10)
            state = done.get("state")
            js = call("job_status", id=job["jobId"])
            assert js.get("running") is False, (i, state, jc, js)
            if state == "completed":
                assert js.get("stage") == "done", (i, state, jc, js)
                assert jc.get("ok") is False and jc.get("killed") is False, (i, state, jc)
            elif state == "cancelled":
                assert js.get("stage") == "cancelled", (i, state, jc, js)
                assert jc.get("ok") is True and jc.get("killed") is True, (i, state, jc)
            else:
                raise AssertionError("unexpected natural/cancel state: %s %s %s" % (i, state, done))
            natural_results.append(state)
        print("PASS natural-exit/cancel race consistent:", ", ".join(natural_results))

        # 极短超时：要么自然结束 completed+done，要么超时 timed_out+timeout，不得出现 failed 或分叉
        quick_results = []
        for i in range(6):
            job = call("job_start", cmd="echo quick", name="lc_quick_%d_%s" % (i, run_id),
                       timeout_ms=3)
            assert job.get("ok") and job.get("task_id") and job.get("jobId"), job
            done = wait_terminal(job["task_id"], timeout=10)
            state = done.get("state")
            js = call("job_status", id=job["jobId"])
            assert state in ("completed", "timed_out"), (i, state, done)
            assert js.get("running") is False, (i, state, js)
            if state == "completed":
                assert js.get("stage") == "done", (i, state, js)
            else:
                assert js.get("stage") == "timeout", (i, state, js)
            quick_results.append(state)
        print("PASS quick-exit/timeout race consistent:", ", ".join(quick_results))

        # ---------- 9. 5 个 Shell Job 并发超时：等待清理线程排队期间 job_status.running 必须为 true ----------
        # 先用 4 个阻塞清理任务占满清理线程，再启动第 5 个短超时任务进入排队。
        premature: list = []
        queued_observations = 0
        queued_waits: list[int] = []
        for round_no in range(3):
            jobs = []
            markers = []
            for i in range(4):
                marker = "%s/queue_%d_block_%d_%s.txt" % (remote_dir, round_no, i, run_id)
                markers.append(marker)
                cmd = "trap '' TERM; echo ready; (sleep 2; echo after > '%s') & wait" % marker
                job = call("job_start", cmd=cmd, name="lc_qb_%d_%d_%s" % (round_no, i, run_id),
                           timeout_ms=500)
                assert job.get("ok") and job.get("task_id") and job.get("jobId"), job
                jobs.append(job)
            time.sleep(0.35)
            marker = "%s/queue_%d_wait_%s.txt" % (remote_dir, round_no, run_id)
            markers.append(marker)
            cmd = "trap '' TERM; echo ready; (sleep 2; echo after > '%s') & wait" % marker
            queued = call("job_start", cmd=cmd, name="lc_qw_%d_%s" % (round_no, run_id),
                          timeout_ms=50)
            assert queued.get("ok") and queued.get("task_id") and queued.get("jobId"), queued
            jobs.append(queued)

            id_to_job = {j["task_id"]: j["jobId"] for j in jobs}
            pending = set(id_to_job)
            deadline = time.time() + 12
            while pending and time.time() < deadline:
                out = call("mcp_tasks", action="list", type="shell_job", limit=50)
                by_id = {t.get("id"): t for t in (out.get("tasks") or [])}
                for tid in list(pending):
                    t = by_id.get(tid)
                    if not t:
                        continue
                    state = t.get("state")
                    if state in ("timed_out", "cancelled", "completed", "failed"):
                        pending.discard(tid)
                    elif state == "timing_out" and not t.get("cleanup_started_at"):
                        js = call("job_status", id=id_to_job[tid])
                        if js.get("running") is not True:
                            premature.append((round_no, tid, state, js.get("running"),
                                              js.get("stage"), js.get("output")))
                        else:
                            queued_observations += 1
                time.sleep(0.02)
            for job in jobs:
                done = wait_terminal(job["task_id"], timeout=12)
                assert done.get("state") == "timed_out", (round_no, done)
                js = call("job_status", id=job["jobId"])
                assert js.get("running") is False and js.get("stage") == "timeout", (round_no, js)
                queued_waits.append(int(status(job["task_id"]).get("queue_wait_ms") or 0))
            # 子进程（sleep 2 后写文件）必须在清理完成前被回收，终态后不得再写
            time.sleep(1.3)
            for m in markers:
                assert not device.exists(m), "并发超时清理后子进程仍写入: " + m
            if queued_observations > 0:
                break
        assert not premature, premature
        assert queued_observations > 0, "未观察到等待清理线程的排队状态: queue_wait_ms=%s" % queued_waits
        assert max(queued_waits) > 0, queued_waits
        print("PASS concurrent timeouts keep job running while queued: observations=%d max_queue_wait_ms=%d"
              % (queued_observations, max(queued_waits)))

        print("ALL_LIFECYCLE_REGRESSION_PASSED")
        return 0
    finally:
        try:
            # 只清理本轮创建的唯一目录与本轮录制返回的精确文件路径。
            parts = ["rm -rf '%s'" % remote_dir.replace("'", "'\\''")]
            for path in created_recordings:
                parts.append("rm -f '%s'" % path.replace("'", "'\\''"))
            call("shell_exec", cmd="; ".join(parts), timeout_ms=5000)
        except Exception:
            pass


if __name__ == "__main__":
    raise SystemExit(main())
