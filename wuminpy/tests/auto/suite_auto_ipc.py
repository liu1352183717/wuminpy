# -*- coding: utf-8 -*-
"""无障碍 IPC 与节点悬浮窗回归套件（需要前台靶子 target_ui.ui.py）。"""
import json
import threading
import time

RESULT = "/sdcard/PYScripts/auto_suite_ipc.json"
passed, failed = [], []


def check(name, fn):
    try:
        ok = fn()
        (passed if ok else failed).append(name if ok else {"name": name, "err": "false"})
    except Exception as e:
        failed.append({"name": name, "err": "%s: %s" % (type(e).__name__, str(e)[:160])})


out = {"passed": passed, "failed": failed}
try:
    import wumin.auto as auto
    import wumin.auto_inspector as inspector
    from wumin.auto.client import IpcClient

    check("service.ready", lambda: auto.is_service_ready())
    check("package.fast", lambda: auto.currentPackage(fast=True) == "com.wumin.wuminpy")
    check("package.accurate", lambda: auto.currentPackage() == "com.wumin.wuminpy")

    def edit_helpers():
        values = [auto.copy(), auto.cut(), auto.selectAll()]
        return all(isinstance(v, bool) for v in values)

    check("edit_helpers.no_name_error", edit_helpers)

    def event_click_delivery():
        events = auto.events
        events.removeAllListeners("click")
        hits = []
        events.on("click", lambda e: hits.append(e))
        time.sleep(0.4)
        clicked = auto.click("CLICK_ME")
        time.sleep(1.2)
        return bool(clicked) and len(hits) >= 1

    check("events.click_delivery", event_click_delivery)

    def event_thread_converges_and_restarts():
        events = auto.events

        def stopped():
            thread = getattr(events, "_thread", None)
            return (events._state.get("running") is False
                    and (thread is None or not thread.is_alive()))

        def wait_for(pred, timeout):
            deadline = time.time() + timeout
            while time.time() < deadline:
                if pred():
                    return True
                time.sleep(0.05)
            return pred()

        # 先清理上一用例残留监听并等待线程退出，避免重启竞态
        events.removeAllListeners()
        if not wait_for(stopped, 1.5):
            raise AssertionError("pre-clean event thread not stopped: state=%r"
                                 % (events._state,))

        # 注册监听后轮询线程应在运行
        events.on("click", lambda e: None)
        if not wait_for(lambda: events._state.get("running") is True
                        and getattr(events, "_thread", None) is not None
                        and events._thread.is_alive(), 1.5):
            raise AssertionError("event thread not started after on(): state=%r"
                                 % (events._state,))

        # 全部监听移除后最多 1.5s 内线程收敛
        events.removeAllListeners()
        if not wait_for(stopped, 1.5):
            raise AssertionError("event thread still running after removeAllListeners: "
                                 "state=%r thread=%r"
                                 % (events._state, getattr(events, "_thread", None)))

        # 重新注册后事件恢复投递
        hits = []
        events.on("click", lambda e: hits.append(e))
        try:
            time.sleep(0.5)
            clicked = auto.click("CLICK_ME")
            time.sleep(1.2)
            if not clicked:
                raise AssertionError("click CLICK_ME returned %r" % clicked)
            if len(hits) < 1:
                raise AssertionError("click event not delivered after restart")
        finally:
            events.removeAllListeners()
            wait_for(stopped, 1.0)
        return True

    check("events.thread_converges_and_restarts",
          event_thread_converges_and_restarts)

    def event_long_poll_few_requests():
        events = auto.events

        def stopped():
            thread = getattr(events, "_thread", None)
            return (events._state.get("running") is False
                    and (thread is None or not thread.is_alive()))

        def wait_for(pred, timeout):
            deadline = time.time() + timeout
            while time.time() < deadline:
                if pred():
                    return True
                time.sleep(0.05)
            return pred()

        events.removeAllListeners()
        if not wait_for(stopped, 1.5):
            raise AssertionError("pre-clean event thread not stopped: state=%r"
                                 % (events._state,))

        cls = IpcClient
        original = cls.send_cmd
        calls = {"get_events": 0}

        def counting_send_cmd(self, *args, **kwargs):
            cmd = args[0] if args else kwargs.get("cmd_dict")
            if isinstance(cmd, dict) and cmd.get("action") == "get_events":
                calls["get_events"] += 1
            return original(self, *args, **kwargs)

        cls.send_cmd = counting_send_cmd
        hits = []
        try:
            events.on("click", lambda e: hits.append(e))
            time.sleep(2.2)
            count = calls["get_events"]
            if count < 1:
                raise AssertionError("get_events not called during idle (%d)" % count)
            if count > 6:
                raise AssertionError("get_events too frequent during idle: %d" % count)
            clicked = auto.click("CLICK_ME")
            deadline = time.time() + 1.5
            while time.time() < deadline and not hits:
                time.sleep(0.05)
            if not clicked:
                raise AssertionError("click CLICK_ME returned %r" % clicked)
            if not hits:
                raise AssertionError("click event not delivered within 1.5s")
        finally:
            cls.send_cmd = original
            events.removeAllListeners()
            wait_for(stopped, 1.5)
        return True

    check("events.long_poll_few_requests", event_long_poll_few_requests)

    def unknown_action():
        c = IpcClient()
        try:
            started = time.time()
            res = c.send_cmd({"action": "__no_such_action__"})
            return res.get("status") == "error" and time.time() - started < 3.0
        finally:
            c.close()

    check("ipc.unknown_action_returns_error", unknown_action)

    def selectors_with_filters():
        outside = auto.text("AUTO_TARGET").bounds(0, 0, 1, 1).findOne(timeout=300)
        rejected = auto.text("AUTO_TARGET").filter(lambda n: False).findOne(timeout=300)
        matched = auto.text("AUTO_TARGET").filter(
            lambda n: "AUTO" in n.text()).findOne(timeout=1200)
        return outside is None and rejected is None and matched is not None

    check("selector.timeout_applies_bounds_and_filter", selectors_with_filters)

    def wait_isolation():
        c1 = IpcClient()
        c2 = IpcClient()
        first = {}
        second = {}

        def wait(c, key, text, timeout):
            started = time.time()
            try:
                res = c.send_cmd({"action": "wait_for_query",
                                  "query": {"text": text}, "timeout": timeout})
                (first if key == 1 else second).update(
                    status=res.get("status"), elapsed=time.time() - started)
            except Exception as e:
                (first if key == 1 else second).update(error=repr(e),
                                                       elapsed=time.time() - started)

        try:
            t1 = threading.Thread(target=wait, args=(c1, 1, "NO_SUCH_A_IPC", 300))
            t2 = threading.Thread(target=wait, args=(c2, 2, "NO_SUCH_B_IPC", 1200))
            t1.start()
            time.sleep(0.12)
            t2.start()
            t1.join(timeout=5)
            t2.join(timeout=5)
            return (first.get("status") == "timeout"
                    and second.get("status") == "timeout"
                    and second.get("elapsed", 0) >= 0.9)
        finally:
            c1.close()
            c2.close()

    check("ipc.concurrent_waits_do_not_overwrite", wait_isolation)

    def wait_concurrent_hits_distinct():
        expected = ["AUTO_TARGET", "CLICK_ME", "尾部文本"]
        for round_index in range(2):
            clients = [IpcClient() for _ in expected]
            results = [{} for _ in expected]
            barrier = threading.Barrier(len(expected))

            def run(index, c, text):
                started = None
                try:
                    barrier.wait(timeout=3)
                    started = time.time()
                    res = c.send_cmd({"action": "wait_for_query",
                                      "query": {"text": text}, "timeout": 1500})
                    node = res.get("node") or {}
                    results[index].update(status=res.get("status"),
                                          text=node.get("text"),
                                          elapsed=time.time() - started)
                except Exception as e:
                    results[index].update(
                        error=repr(e),
                        elapsed=(time.time() - started) if started else 0)

            threads = [threading.Thread(target=run,
                                        args=(i, clients[i], text), daemon=True)
                       for i, text in enumerate(expected)]
            try:
                for t in threads:
                    t.start()
                for t in threads:
                    t.join(timeout=5)
                for i, t in enumerate(threads):
                    if t.is_alive():
                        raise AssertionError("round %d thread %d still alive"
                                             % (round_index, i))
                    r = results[i]
                    if r.get("error"):
                        raise AssertionError("round %d thread %d error %s"
                                             % (round_index, i, r["error"]))
                    if r.get("status") != "ok":
                        raise AssertionError("round %d thread %d status=%r"
                                             % (round_index, i, r.get("status")))
                    if r.get("text") != expected[i]:
                        raise AssertionError("round %d thread %d text=%r expected=%r"
                                             % (round_index, i, r.get("text"),
                                                expected[i]))
                    if r.get("elapsed", 9) >= 1.2:
                        raise AssertionError("round %d thread %d slow %.3fs"
                                             % (round_index, i, r["elapsed"]))
            finally:
                for c in clients:
                    c.close()
        return True

    check("wait.concurrent_hits_distinct", wait_concurrent_hits_distinct)

    def wait_concurrent_mixed_hit_timeout():
        for round_index in range(2):
            c_hit = IpcClient()
            c_miss = IpcClient()
            hit = {}
            miss = {}
            barrier = threading.Barrier(2)

            def wait_hit():
                try:
                    barrier.wait(timeout=3)
                    t0 = time.time()
                    res = c_hit.send_cmd({"action": "wait_for_query",
                                          "query": {"text": "AUTO_TARGET"},
                                          "timeout": 1500})
                    node = res.get("node") or {}
                    hit.update(status=res.get("status"), text=node.get("text"),
                               elapsed=time.time() - t0)
                except Exception as e:
                    hit.update(error=repr(e))

            def wait_miss():
                try:
                    barrier.wait(timeout=3)
                    t0 = time.time()
                    res = c_miss.send_cmd({"action": "wait_for_query",
                                           "query": {"text": "NO_SUCH_MULTI_WAIT"},
                                           "timeout": 350})
                    miss.update(status=res.get("status"),
                                elapsed=time.time() - t0)
                except Exception as e:
                    miss.update(error=repr(e))

            t1 = threading.Thread(target=wait_hit, daemon=True)
            t2 = threading.Thread(target=wait_miss, daemon=True)
            try:
                t1.start()
                t2.start()
                t1.join(timeout=5)
                t2.join(timeout=5)
                if t1.is_alive() or t2.is_alive():
                    raise AssertionError("round %d wait thread still alive"
                                         % round_index)
                if hit.get("error") or miss.get("error"):
                    raise AssertionError("round %d error hit=%r miss=%r"
                                         % (round_index, hit, miss))
                if hit.get("status") != "ok" or hit.get("text") != "AUTO_TARGET":
                    raise AssertionError("round %d hit invalid: %r"
                                         % (round_index, hit))
                if hit.get("elapsed", 9) >= 1.2:
                    raise AssertionError("round %d hit slow %.3fs"
                                         % (round_index, hit["elapsed"]))
                if miss.get("status") != "timeout":
                    raise AssertionError("round %d miss status=%r"
                                         % (round_index, miss.get("status")))
                if not (0.2 <= miss.get("elapsed", 0) <= 1.2):
                    raise AssertionError("round %d miss elapsed %.3fs"
                                         % (round_index, miss.get("elapsed", 0)))
            finally:
                c_hit.close()
                c_miss.close()
        return True

    check("wait.concurrent_mixed_hit_timeout", wait_concurrent_mixed_hit_timeout)

    def wait_does_not_block_global_client():
        state = {}

        def waiter():
            t0 = time.time()
            try:
                state["node"] = auto.text("NO_SUCH_AUTO_WAIT").findOne(timeout=1200)
            except Exception as e:
                state["error"] = repr(e)
            finally:
                state["elapsed"] = time.time() - t0
                state["done"] = True

        t = threading.Thread(target=waiter, daemon=True)
        t.start()
        time.sleep(0.15)
        try:
            t0 = time.time()
            w, h = auto.getDeviceSize()
            pkg = auto.currentPackage(fast=True)
            exists = auto.text("AUTO_TARGET").exists()
            main_elapsed = time.time() - t0
            still_waiting = t.is_alive()
        finally:
            t.join(timeout=5)
        if state.get("error"):
            raise AssertionError("waiter error: %s" % state["error"])
        if state.get("node") is not None:
            raise AssertionError("waiter unexpectedly found node")
        if not state.get("done"):
            raise AssertionError("waiter did not finish after join")
        if not (w > 0 and h > 0):
            raise AssertionError("bad device size: %r" % ((w, h),))
        if pkg != "com.wumin.wuminpy":
            raise AssertionError("bad package: %r" % pkg)
        if not exists:
            raise AssertionError("AUTO_TARGET missing in main thread")
        if main_elapsed >= 0.9:
            raise AssertionError("global client blocked %.3fs" % main_elapsed)
        if not still_waiting:
            raise AssertionError("waiter finished before main calls ended")
        if state.get("elapsed", 0) < 0.8:
            raise AssertionError("waiter elapsed %.3fs < 0.8s" % state.get("elapsed", 0))
        return True

    check("wait.global_client_not_blocked", wait_does_not_block_global_client)

    def repeated_waits_reuse():
        for i in range(5):
            t0 = time.time()
            node = auto.text("AUTO_TARGET").findOne(timeout=800)
            cost = time.time() - t0
            if node is None or node.text() != "AUTO_TARGET":
                raise AssertionError("round %d failed to find AUTO_TARGET" % i)
            if cost >= 0.9:
                raise AssertionError("round %d slow %.3fs" % (i, cost))
        return True

    check("wait.repeated_hits_reuse", repeated_waits_reuse)

    def wait_reuse_after_timeout():
        for i in range(2):
            t0 = time.time()
            miss = auto.text("NO_SUCH_POOL_%d" % i).findOne(timeout=300)
            miss_elapsed = time.time() - t0
            if miss is not None:
                raise AssertionError("round %d unexpected node" % i)
            if not (0.18 <= miss_elapsed <= 1.5):
                raise AssertionError("round %d timeout elapsed %.3fs"
                                     % (i, miss_elapsed))
            t0 = time.time()
            hit = auto.text("AUTO_TARGET").findOne(timeout=800)
            hit_elapsed = time.time() - t0
            if hit is None or hit.text() != "AUTO_TARGET":
                raise AssertionError("round %d hit after timeout failed" % i)
            if hit_elapsed >= 0.9:
                raise AssertionError("round %d hit after timeout slow %.3fs"
                                     % (i, hit_elapsed))
        return True

    check("wait.reuse_after_timeout", wait_reuse_after_timeout)

    def bounded_filter_timeout():
        b = auto.text("AUTO_TARGET").findOne().bounds()
        hit = (b["left"], b["top"], b["right"], b["bottom"])
        outside = auto.text("AUTO_TARGET").bounds(0, 0, 1, 1).filter(
            lambda n: True).findOne(timeout=300)
        rejected = auto.text("AUTO_TARGET").bounds(*hit).filter(
            lambda n: False).findOne(timeout=300)
        t0 = time.time()
        matched = auto.text("AUTO_TARGET").bounds(*hit).filter(
            lambda n: n.text() == "AUTO_TARGET").findOne(timeout=800)
        match_elapsed = time.time() - t0
        if outside is not None:
            raise AssertionError("outside bounds + filter matched")
        if rejected is not None:
            raise AssertionError("filter false matched")
        if matched is None or matched.text() != "AUTO_TARGET":
            raise AssertionError("bounded filter match failed")
        if match_elapsed >= 0.9:
            raise AssertionError("bounded filter slow %.3fs" % match_elapsed)
        return True

    check("selector.bounded_filter_timeout", bounded_filter_timeout)

    def concurrent_clients():
        clients = [IpcClient(), IpcClient()]
        results = [None, None]
        barrier = threading.Barrier(2)

        def run(index):
            try:
                barrier.wait(timeout=3)
                for _ in range(10):
                    res = clients[index].send_cmd({"action": "get_device_size"})
                    if res.get("status") != "ok":
                        results[index] = False
                        return
                results[index] = True
            except Exception:
                results[index] = False

        threads = [threading.Thread(target=run, args=(i,)) for i in range(2)]
        try:
            for t in threads:
                t.start()
            for t in threads:
                t.join(timeout=10)
            return all(results)
        finally:
            for c in clients:
                c.close()

    check("ipc.clients_can_run_concurrently", concurrent_clients)

    def inspector_roundtrip():
        inspector.stop()
        if inspector.is_active():
            return False
        if not inspector.start():
            return False
        active = inspector.is_active()
        started = inspector.stop()
        time.sleep(0.2)
        return active and started and not inspector.is_active()

    check("inspector.start_active_stop", inspector_roundtrip)

    def inspector_start_stop_race():
        for _ in range(3):
            if not inspector.start():
                return False
            if not inspector.stop():
                return False
            if inspector.is_active():
                return False
        return True

    check("inspector.repeated_start_stop", inspector_start_stop_race)
except Exception as e:
    failed.append({"name": "fatal", "err": "%s: %s" % (type(e).__name__, str(e)[:160])})
finally:
    try:
        inspector.stop()
    except Exception:
        pass

out["total"] = len(passed) + len(failed)
out["passed_count"] = len(passed)
try:
    with open(RESULT, "w", encoding="utf-8") as f:
        json.dump(out, f, ensure_ascii=False)
except Exception:
    pass
print(json.dumps({"passed": len(passed), "failed": len(failed)}))
