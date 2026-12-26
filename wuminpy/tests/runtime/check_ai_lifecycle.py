"""在已授权 root、允许悬浮窗的专用测试机验证 AI 服务。不会发送对话。"""
import subprocess
import time

import run_runtime_all as rt

COMPONENT = "com.wumin.wuminpy/com.wumin.ai.AIFloatingService"


def root(command):
    return subprocess.check_output(["adb", "shell", "su", "-c", "'" + command + "'"],
                                   timeout=10, text=True).strip()


def agent():
    return next((t for t in rt.pool()["tasks"]
                 if t["type"] == "ai_service" and not t.get("finishedAtMs")), None)


def main():
    rt.device.ensure_forward()
    rt.check(root("id -u") == "0", "测试机未授权 root")
    rt.check(not agent() and not root("pidof com.wumin.wuminpy:ai_service || true"), "已有 AI 服务")
    queue = "/data/data/com.wumin.wuminpy/files/logs/ai_tasks.json"
    rt.check(root("if test -f " + queue + "; then cat " + queue + "; fi") in ("", "[]"),
             "已有待处理 AI 请求，跳过启动")
    try:
        root("am startservice -n " + COMPONENT)
        rt.check(rt.wait_until(lambda: (agent() or {}).get("state") == "RUNNING", timeout=8),
                 "未启动 AI 服务", rt.pool()["tasks"][:2])
        sid = agent()["id"]
        time.sleep(5.5)  # 覆盖旧的 5 秒脚本清理阈值
        procs = rt.device.call("runtime_list_processes")["processes"]
        rt.check(any(p["role"] == "ai_service" and p["managed"] and p.get("slotTaskId") == sid
                     for p in procs), "AI 进程未关联到原任务", procs)
        start = time.monotonic()
        rt.check(rt.device.call("runtime_cancel", script_id=sid).get("ok"), "取消失败", sid)
        rt.check(rt.wait_until(lambda: rt.task_by_id(sid).get("state") == "CANCELLED",
                               timeout=5, interval=0.1), "AI 未在宿主强杀前退出", rt.task_by_id(sid))
        print("PASS ai_service cancelled in %.2fs" % (time.monotonic() - start))
    finally:
        # 部分 Android 版本即便输出 Service stopped 也返回 255，直接核对组件状态。
        root("am stopservice -n " + COMPONENT + " 2>&1 || true")
        remaining = agent()
        if remaining:
            rt.device.call("runtime_cancel", script_id=remaining["id"])
        rt.check(rt.wait_until(lambda: "ServiceRecord{" not in
                               root("dumpsys activity services " + COMPONENT), timeout=4),
                 "悬浮窗服务未停止")


if __name__ == "__main__":
    main()
