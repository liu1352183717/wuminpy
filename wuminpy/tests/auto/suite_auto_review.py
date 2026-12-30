# -*- coding: utf-8 -*-
"""审查问题回归套件（需要前台靶子 review_target.ui.py）。"""
import json
import time

RESULT = "/sdcard/PYScripts/auto_suite_review.json"
MARK_OLD = "/sdcard/PYScripts/review_old.txt"
MARK_NEW = "/sdcard/PYScripts/review_new.txt"
MARK_METRIC = "/sdcard/PYScripts/review_metric.txt"
passed, failed = [], []


def check(name, fn):
    try:
        ok = fn()
        (passed if ok else failed).append(name if ok else {"name": name, "err": "false"})
    except Exception as e:
        failed.append({"name": name, "err": "%s: %s" % (type(e).__name__, str(e)[:160])})


def read_mark(path):
    try:
        with open(path, encoding="utf-8") as f:
            return f.read()
    except Exception:
        return ""


def clear_mark(path):
    try:
        import os
        if os.path.exists(path):
            os.remove(path)
    except Exception:
        pass


out = {"passed": passed, "failed": failed}
try:
    import wumin.auto as auto
    from wumin.auto.client import IpcClient

    check("service.ready", lambda: auto.is_service_ready())

    def page_ready():
        deadline = time.time() + 3.0
        while time.time() < deadline:
            if auto.text("SAFE_OLD").exists():
                return True
            time.sleep(0.1)
        return False

    check("page.ready", page_ready)

    def expired_node_no_misfire():
        clear_mark(MARK_OLD)
        clear_mark(MARK_NEW)
        old = auto.text("SAFE_OLD").findOne()
        if old is None:
            raise AssertionError("SAFE_OLD not found")
        clicked = auto.click("SWAP_NOW")
        if not clicked:
            raise AssertionError("SWAP_NOW click failed")
        if auto.text("SAFE_NEW").findOne(timeout=1000) is None:
            raise AssertionError("SAFE_NEW did not appear within 1s")
        if old.click() is not False:
            raise AssertionError("expired old.click() must return False")
        if old.click(fallback=True) is not False:
            raise AssertionError("expired old.click(fallback=True) must return False")
        result = old.tryClick()
        if result.success is not False:
            raise AssertionError("tryClick success=%r" % (result.success,))
        if result.reason not in ("NODE_EXPIRED", "NODE_NOT_FOUND"):
            raise AssertionError("tryClick reason=%r" % (result.reason,))
        if result.method != "none":
            raise AssertionError("tryClick method=%r" % (result.method,))
        time.sleep(0.3)
        if "new" in read_mark(MARK_NEW):
            raise AssertionError("expired node misfired into SAFE_NEW: %r"
                                 % read_mark(MARK_NEW))
        fresh = auto.text("SAFE_NEW").findOne()
        if fresh is None:
            raise AssertionError("SAFE_NEW disappeared")
        if fresh.click() is not True:
            raise AssertionError("SAFE_NEW click must return True")
        time.sleep(0.4)
        if "new" not in read_mark(MARK_NEW):
            raise AssertionError("SAFE_NEW click not recorded")
        if old.isValid() is not False:
            raise AssertionError("old.isValid() must be False")
        if old.refresh() is not False:
            raise AssertionError("old.refresh() must be False")
        return True

    check("safety.expired_node_no_misfire", expired_node_no_misfire)

    def click_center_real_coords():
        real_w, real_h = auto.getDeviceSize()
        auto.setScreenMetrics(540, 1065)
        try:
            clear_mark(MARK_METRIC)
            node = auto.text("METRIC_BTN").findOne()
            if node is None:
                raise AssertionError("METRIC_BTN not found")
            center = node.center()
            if not center or len(center) != 2:
                raise AssertionError("bad center %r" % (center,))
            cx, cy = center
            if not (0 <= cx <= real_w and 0 <= cy <= real_h):
                raise AssertionError("center %r not in real screen %dx%d"
                                     % (center, real_w, real_h))
            ok = node.clickCenter()
            time.sleep(0.5)
            if ok is not True:
                raise AssertionError("clickCenter returned %r" % (ok,))
            if "metric" not in read_mark(MARK_METRIC):
                raise AssertionError("clickCenter did not hit METRIC_BTN (center=%r)"
                                     % (center,))
            return True
        finally:
            auto.setScreenMetrics(real_w, real_h)

    check("safety.click_center_real_coords", click_center_real_coords)

    def gesture_failure_returns_false():
        original = IpcClient.send_cmd

        def fake_send_cmd(self, cmd_dict, *args, **kwargs):
            action = cmd_dict.get("action") if isinstance(cmd_dict, dict) else None
            if action in ("gesture_click", "gesture_long_press"):
                return {"status": "fail", "reason": "GESTURE_FAILED"}
            return original(self, cmd_dict, *args, **kwargs)

        IpcClient.send_cmd = fake_send_cmd
        try:
            click_result = auto.click(10, 10)
            long_result = auto.longClick(10, 10)
        finally:
            IpcClient.send_cmd = original
        if click_result is not False:
            raise AssertionError("auto.click returned %r" % (click_result,))
        if long_result is not False:
            raise AssertionError("auto.longClick returned %r" % (long_result,))
        return True

    check("safety.gesture_failure_returns_false", gesture_failure_returns_false)

    def live_refresh_finds_target():
        tick_before = auto.textStartsWith("TICK_").findOne()
        t0 = time.time()
        node = auto.text("READY_WM").findOne(timeout=1550)
        elapsed = time.time() - t0
        if node is None:
            raise AssertionError("READY_WM not found (elapsed=%.3fs)" % elapsed)
        if node.text() != "READY_WM":
            raise AssertionError("READY_WM text=%r" % (node.text(),))
        if elapsed >= 1.0:
            raise AssertionError("READY_WM found too slowly: %.3fs" % elapsed)
        if tick_before is None:
            raise AssertionError("TICK_ text missing during wait")
        time.sleep(0.2)
        tick_after = auto.textStartsWith("TICK_").findOne()
        if tick_after is None:
            raise AssertionError("TICK_ text missing after wait")
        if tick_after.text() == tick_before.text():
            raise AssertionError("TICK text did not update: %r" % tick_before.text())
        return True

    check("wait.live_refresh_finds_target", live_refresh_finds_target)
except Exception as e:
    failed.append({"name": "fatal", "err": "%s: %s" % (type(e).__name__, str(e)[:160])})

out["total"] = len(passed) + len(failed)
out["passed_count"] = len(passed)
try:
    with open(RESULT, "w", encoding="utf-8") as f:
        json.dump(out, f, ensure_ascii=False)
except Exception:
    pass
print(json.dumps({"passed": len(passed), "failed": len(failed)}))
