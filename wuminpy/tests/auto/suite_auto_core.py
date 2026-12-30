# -*- coding: utf-8 -*-
"""无障碍核心套件：选择器、点击、输入、等待、坐标手势。"""
import json
import time

RESULT = "/sdcard/PYScripts/auto_suite_core.json"
JSON_TEXT = 'JSON"引号\\反斜杠\n换行\t制表😀'
passed, failed = [], []


def check(name, fn):
    try:
        ok = fn()
        (passed if ok else failed).append(name if ok else {"name": name, "err": "false"})
    except Exception as e:
        failed.append({"name": name, "err": "%s: %s" % (type(e).__name__, str(e)[:120])})


out = {"passed": passed, "failed": failed}
try:
    import wumin.auto as auto

    check("service.ready", lambda: auto.is_service_ready())
    check("selector.text_exists", lambda: auto.text("AUTO_TARGET").exists())
    check("selector.text_contains", lambda: auto.textContains("副标题").exists())
    # 文本前缀/后缀按字面量匹配；textMatches 仍保持正则语义
    check("selector.text_starts_with", lambda: auto.textStartsWith("AUTO").exists())
    check("selector.text_starts_with_literal",
          lambda: auto.textStartsWith("REGEX.A+").exists())
    check("selector.text_starts_with_not_regex",
          lambda: auto.textStartsWith("REGEX.?A+").findOne() is None)
    check("selector.text_ends_with", lambda: auto.textEndsWith("文本").exists())
    check("selector.text_ends_with_literal",
          lambda: auto.textEndsWith("B[测试]").exists())
    check("selector.text_ends_with_not_regex",
          lambda: auto.textEndsWith("B.测试]").findOne() is None)
    check("selector.text_matches_regex",
          lambda: auto.textMatches("^AUTO_.*").exists())
    # JSON 特殊字符字面量往返：精确匹配与包含匹配（验证 raw JSON 转义正确）
    check("selector.json_text_exists",
          lambda: auto.text(JSON_TEXT).exists())

    def json_text_roundtrip():
        node = auto.text(JSON_TEXT).findOne()
        return node is not None and node.text() == JSON_TEXT

    check("selector.json_text_roundtrip", json_text_roundtrip)

    def json_text_contains_special():
        node = auto.textContains('"引号\\反斜杠').findOne()
        return node is not None and node.text() == JSON_TEXT

    check("selector.json_text_contains_special", json_text_contains_special)

    def json_text_contains_control():
        node = auto.textContains('\t制表😀').findOne()
        return node is not None and node.text() == JSON_TEXT

    check("selector.json_text_contains_control", json_text_contains_control)

    def json_text_wait():
        t0 = time.time()
        node = auto.text(JSON_TEXT).findOne(timeout=800)
        return (node is not None and node.text() == JSON_TEXT
                and (time.time() - t0) < 1.0)

    check("selector.json_text_wait", json_text_wait)

    def find_json_text_roundtrip():
        nodes = auto.classContains("").find()
        matched = [n for n in nodes if n.text() == JSON_TEXT]
        return len(matched) == 1 and isinstance(matched[0].bounds(), dict)

    check("selector.find_json_text_roundtrip", find_json_text_roundtrip)
    check("selector.class", lambda: len(auto.className("android.widget.TextView").find()) >= 3)
    check("selector.clickable", lambda: len(auto.clickable(True).find()) >= 1)
    check("selector.editable", lambda: auto.editable(True).exists())
    check("selector.visible_to_user",
          lambda: len(auto.UiSelector().visibleToUser(True).find()) >= 5)
    check("selector.index", lambda: auto.UiSelector().classContains("Text").index(0).exists())
    check("selector.bounds", lambda: auto.text("AUTO_TARGET").bounds(0, 0, 2000, 3000).exists())
    check("selector.filter", lambda: len(
        auto.UiSelector().classContains("TextView").filter(
            lambda n: "AUTO" in n.text()).find()) >= 1)
    check("selector.find_once", lambda: auto.text("AUTO_TARGET").findOnce() is not None)
    check("uobject.text", lambda: auto.text("AUTO_TARGET").findOne().text() == "AUTO_TARGET")
    check("uobject.bounds", lambda: isinstance(auto.text("AUTO_TARGET").findOne().bounds(), dict))
    check("uobject.parent", lambda: auto.text("AUTO_TARGET").findOne().parent() is not None)

    # 全量节点列表解析（大响应路径）：返回列表且每个节点可访问 text/bounds
    def all_nodes_usable():
        nodes = auto.classContains("").find()
        if not isinstance(nodes, list) or len(nodes) < 6:
            return False
        target_found = False
        for n in nodes:
            t = n.text()
            b = n.bounds()
            if not isinstance(t, str) or not isinstance(b, dict):
                return False
            for key in ("left", "top", "right", "bottom"):
                if key not in b:
                    return False
            if t == "AUTO_TARGET":
                if b["right"] <= b["left"] or b["bottom"] <= b["top"]:
                    return False
                target_found = True
        return target_found

    check("selector.find_all_nodes_usable", all_nodes_usable)

    # 点击
    try:
        import os
        if os.path.exists("/sdcard/PYScripts/auto_click_ok.txt"):
            os.remove("/sdcard/PYScripts/auto_click_ok.txt")
    except Exception:
        pass
    clicked = auto.click("CLICK_ME")
    time.sleep(0.6)
    check("action.click_text", lambda: clicked is True)
    check("action.click_callback",
          lambda: open("/sdcard/PYScripts/auto_click_ok.txt").read().count("clicked") >= 1)

    # 节点移交缓存：find()/findOne()/findOne(timeout) 返回的节点后续仍可点击/查询
    def click_count():
        try:
            with open("/sdcard/PYScripts/auto_click_ok.txt") as f:
                return f.read().count("clicked")
        except Exception:
            return 0

    def click_nodes_from_find():
        try:
            import os
            if os.path.exists("/sdcard/PYScripts/auto_click_ok.txt"):
                os.remove("/sdcard/PYScripts/auto_click_ok.txt")
        except Exception:
            pass
        for i in range(3):
            nodes = auto.text("CLICK_ME").find()
            if not nodes:
                raise AssertionError("round %d find() returned no CLICK_ME" % i)
            node = nodes[0]
            if node.text() != "CLICK_ME":
                raise AssertionError("round %d wrong text %r" % (i, node.text()))
            before = click_count()
            ok = node.click()
            time.sleep(0.6)
            after = click_count()
            if ok is not True:
                raise AssertionError("round %d node.click() returned %r" % (i, ok))
            if after <= before:
                raise AssertionError("round %d click not recorded (%d -> %d)"
                                     % (i, before, after))
        if click_count() < 3:
            raise AssertionError("expected >=3 click records, got %d" % click_count())
        return True

    check("transfer.find_click_repeat", click_nodes_from_find)

    def click_node_from_wait():
        t0 = time.time()
        node = auto.text("CLICK_ME").findOne(timeout=800)
        cost = time.time() - t0
        if node is None:
            raise AssertionError("findOne(timeout=800) returned None")
        if node.text() != "CLICK_ME":
            raise AssertionError("wait node wrong text %r" % node.text())
        if cost >= 0.9:
            raise AssertionError("wait hit slow %.3fs" % cost)
        before = click_count()
        ok = node.click()
        time.sleep(0.6)
        after = click_count()
        if ok is not True or after <= before:
            raise AssertionError("wait node click ok=%r record %d -> %d"
                                 % (ok, before, after))
        return True

    check("transfer.wait_find_click", click_node_from_wait)

    def node_parent_and_child_query():
        list_nodes = auto.text("CLICK_ME").find()
        find_node = auto.text("CLICK_ME").findOne()
        wait_node = auto.text("CLICK_ME").findOne(timeout=800)
        if not list_nodes or find_node is None or wait_node is None:
            raise AssertionError("CLICK_ME node missing: list=%d findOne=%r wait=%r"
                                 % (len(list_nodes), find_node is not None,
                                    wait_node is not None))
        targets = (("list", list_nodes[0]), ("findOne", find_node),
                   ("wait", wait_node))

        def ancestor_with_text(node, label):
            parent = node.parent()
            if parent is None:
                raise AssertionError("%s parent() returned None" % label)
            cur = parent
            for _ in range(6):
                if cur is None:
                    break
                found = cur.find(auto.text("AUTO_TARGET"))
                if found:
                    if found[0].text() != "AUTO_TARGET":
                        raise AssertionError("%s child query wrong text" % label)
                    one = cur.findOne(auto.text("CLICK_ME"))
                    if one is None or one.text() != "CLICK_ME":
                        raise AssertionError("%s findOne(CLICK_ME) failed" % label)
                    return True
                cur = cur.parent()
            raise AssertionError("%s no ancestor finds AUTO_TARGET" % label)

        for label, node in targets:
            ancestor_with_text(node, label)
        return True

    check("transfer.parent_child_query", node_parent_and_child_query)

    def find_all_stable():
        counts = []
        last = []
        for _ in range(3):
            nodes = auto.classContains("").find()
            if not isinstance(nodes, list):
                raise AssertionError("find() returned %r" % type(nodes))
            counts.append(len(nodes))
            last = nodes
        if len(set(counts)) != 1:
            raise AssertionError("node counts unstable: %r" % counts)
        if counts[0] < 6:
            raise AssertionError("too few nodes: %r" % counts)
        for n in (last[0], last[len(last) // 2], last[-1]):
            t = n.text()
            b = n.bounds()
            if not isinstance(t, str):
                raise AssertionError("invalid text %r" % (t,))
            if not isinstance(b, dict) or not all(
                    k in b for k in ("left", "top", "right", "bottom")):
                raise AssertionError("invalid bounds %r" % (b,))
        return True

    check("transfer.find_all_stable", find_all_stable)

    # 查询执行器/节点属性回归：子树过滤与超时、bounds-only、属性一致性、生命周期、tryClick
    def subtree_filter_applied():
        parent = auto.text("AUTO_TARGET").findOne().parent()
        if parent is None:
            raise AssertionError("AUTO_TARGET parent missing")
        selector = auto.textStartsWith("AUTO").filter(
            lambda n: n.text() == "AUTO_TARGET")
        found = parent.find(selector)
        if len(found) != 1 or found[0].text() != "AUTO_TARGET":
            raise AssertionError("parent.find(selector) returned %r" % (found,))
        if parent.findOne(auto.textStartsWith("AUTO").filter(
                lambda n: False)) is not None:
            raise AssertionError("parent.findOne accepted filter=False")
        alt = parent.findOne(auto.textStartsWith("AUTO").filter(
            lambda n: n.text() == "AUTO_INPUT"))
        if alt is None or alt.text() != "AUTO_INPUT":
            raise AssertionError("parent.findOne did not select AUTO_INPUT via filter")
        if parent.findOne(auto.textStartsWith("AUTO").filter(
                lambda n: n.text().endswith("_NOPE"))) is not None:
            raise AssertionError("parent.findOne accepted non-matching filter")
        return True

    check("query.subtree_filter_applied", subtree_filter_applied)

    def subtree_findOne_timeout():
        parent = auto.text("AUTO_TARGET").findOne().parent()
        if parent is None:
            raise AssertionError("AUTO_TARGET parent missing")
        t0 = time.time()
        found = parent.findOne(auto.textContains("NO_SUCH_SUBTREE").filter(
            lambda n: False), timeout=250)
        elapsed = time.time() - t0
        if found is not None:
            raise AssertionError("subtree findOne unexpected node %r" % (found,))
        if elapsed >= 0.9:
            raise AssertionError("subtree findOne timeout slow %.3fs" % elapsed)
        return True

    check("query.subtree_findOne_timeout", subtree_findOne_timeout)

    def bounds_only_findone():
        b = auto.text("AUTO_TARGET").findOne().bounds()
        hit = (b["left"], b["top"], b["right"], b["bottom"])
        if auto.text("AUTO_TARGET").bounds(*hit).findOne() is None:
            raise AssertionError("bounds hit findOne returned None")
        if auto.text("AUTO_TARGET").bounds(0, 0, 1, 1).findOne() is not None:
            raise AssertionError("bounds miss findOne returned node")
        if auto.text("AUTO_TARGET").bounds(*hit).filter(
                lambda n: n.text() == "AUTO_TARGET").findOne() is None:
            raise AssertionError("bounds+filter hit returned None")
        if auto.text("AUTO_TARGET").bounds(*hit).filter(
                lambda n: False).findOne() is not None:
            raise AssertionError("bounds+filter false returned node")
        if auto.text("AUTO_TARGET").bounds(0, 0, 1, 1).filter(
                lambda n: True).findOne() is not None:
            raise AssertionError("bounds miss+filter true returned node")
        return True

    check("query.bounds_only_findone", bounds_only_findone)

    def attributes_consistent():
        button = auto.text("CLICK_ME").findOne()
        if button is None:
            raise AssertionError("CLICK_ME missing")
        parent = button.parent()
        if parent is None:
            raise AssertionError("CLICK_ME parent missing")
        children = parent.children()
        child = None
        for c in children:
            if c.text() == "CLICK_ME":
                child = c
                break
        if child is None:
            raise AssertionError("CLICK_ME not in parent.children()")
        checks = (
            ("isClickable", child.isClickable(), button.isClickable()),
            ("isEnabled", child.isEnabled(), button.isEnabled()),
            ("index", child.index(), button.index()),
            ("center", child.center(), button.center()),
            ("childCount", child.childCount(), button.childCount()),
        )
        for name, got, expected in checks:
            if got != expected:
                raise AssertionError("%s mismatch: %r != %r"
                                     % (name, got, expected))
        if child.isClickable() is not True:
            raise AssertionError("CLICK_ME child not clickable")
        if parent.childCount() != len(children) or parent.childCount() <= 0:
            raise AssertionError("parent childCount=%r children=%d"
                                 % (parent.childCount(), len(children)))
        return True

    check("node.attributes_consistent", attributes_consistent)

    def refresh_isvalid_release():
        n = auto.text("AUTO_TARGET").findOne()
        if n is None:
            raise AssertionError("AUTO_TARGET missing")
        if n.isValid() is not True:
            raise AssertionError("initial isValid must be True")
        if n.refresh() is not True:
            raise AssertionError("refresh must return True")
        if n.text() != "AUTO_TARGET":
            raise AssertionError("text changed after refresh: %r" % n.text())
        if n.release() is not True:
            raise AssertionError("release must return True")
        if n.isValid() is not False:
            raise AssertionError("isValid after release must be False")
        if n.click() is not False:
            raise AssertionError("click after release must return False")
        s = auto.text("AUTO_TARGET").snapshot().findOne()
        if s is None:
            raise AssertionError("snapshot findOne returned None")
        if s.text() != "AUTO_TARGET":
            raise AssertionError("snapshot text=%r" % s.text())
        if not isinstance(s.bounds(), dict):
            raise AssertionError("snapshot bounds invalid: %r" % (s.bounds(),))
        if s.isValid() is not False:
            raise AssertionError("snapshot isValid must be False")
        if s.click() is not False:
            raise AssertionError("snapshot click must return False")
        if s.id is not None:
            raise AssertionError("snapshot id must be None, got %r" % (s.id,))
        snaps = auto.classContains("").snapshot().find()
        if len(snaps) < 6:
            raise AssertionError("snapshot find count=%d" % len(snaps))
        first = snaps[0]
        if not isinstance(first.text(), str) or not isinstance(first.bounds(), dict):
            raise AssertionError("snapshot first node unreadable")
        return True

    check("node.refresh_isvalid_release", refresh_isvalid_release)

    def try_click_result():
        node = auto.text("CLICK_ME").findOne()
        if node is None:
            raise AssertionError("CLICK_ME missing")
        res = node.tryClick()
        if res.success is not True:
            raise AssertionError("tryClick success=%r reason=%r"
                                 % (res.success, getattr(res, "reason", None)))
        if res.reason != "OK":
            raise AssertionError("tryClick reason=%r" % (res.reason,))
        if not res.method:
            raise AssertionError("tryClick method empty")
        if not (res.elapsed_ms >= 0):
            raise AssertionError("tryClick elapsed_ms=%r" % (res.elapsed_ms,))
        if node.click() is not True:
            raise AssertionError("node.click() after tryClick failed")
        return True

    check("action.try_click_result", try_click_result)

    def snapshot_context_reuse_queries():
        with auto.snapshot() as page:
            tvs = page.className("android.widget.TextView").find()
            live_tvs = auto.className("android.widget.TextView").find()
            if len(tvs) != len(live_tvs):
                raise AssertionError("TextView count snapshot=%d live=%d"
                                     % (len(tvs), len(live_tvs)))
            tv_texts = [n.text() for n in tvs]
            if "AUTO_TARGET" not in tv_texts or "尾部文本" not in tv_texts:
                raise AssertionError("snapshot TextViews missing expected text: %r"
                                     % (tv_texts,))
            target = page.text("AUTO_TARGET").findOne()
            if target is None or target.text() != "AUTO_TARGET":
                raise AssertionError("snapshot text findOne wrong: %r"
                                     % (target,))
            if target.id is not None:
                raise AssertionError("snapshot node id must be None, got %r"
                                     % (target.id,))
            snap_starts = sorted(n.text() for n in page.textStartsWith("AUTO").find())
            live_starts = sorted(n.text() for n in auto.textStartsWith("AUTO").find())
            if snap_starts != live_starts:
                raise AssertionError("startsWith snapshot %r != live %r"
                                     % (snap_starts, live_starts))
            snap_clickable = sorted(n.text() for n in page.clickable().find())
            live_clickable = sorted(n.text() for n in auto.clickable(True).find())
            if snap_clickable != live_clickable:
                raise AssertionError("clickable snapshot %r != live %r"
                                     % (snap_clickable, live_clickable))
            if "CLICK_ME" not in snap_clickable:
                raise AssertionError("snapshot clickable missing CLICK_ME: %r"
                                     % (snap_clickable,))
            auto_input = page.textContains("AUTO").filter(
                lambda n: n.text() == "AUTO_INPUT").findOne()
            if auto_input is None or auto_input.text() != "AUTO_INPUT":
                raise AssertionError("snapshot textContains+filter failed: %r"
                                     % (auto_input,))
            b = target.bounds()
            hit = (b["left"], b["top"], b["right"], b["bottom"])
            if page.text("AUTO_TARGET").bounds(*hit).findOne() is None:
                raise AssertionError("snapshot bounds hit returned None")
            if page.text("AUTO_TARGET").bounds(0, 0, 1, 1).findOne() is not None:
                raise AssertionError("snapshot bounds miss returned node")
            if page.text("AUTO_TARGET").bounds(*hit).filter(
                    lambda n: n.text() == "AUTO_TARGET").findOne() is None:
                raise AssertionError("snapshot bounds+filter hit returned None")
            if target.click() is not False:
                raise AssertionError("snapshot click must return False")
            res = target.tryClick()
            if res.success is not False or res.reason != "SNAPSHOT_ONLY":
                raise AssertionError("snapshot tryClick success=%r reason=%r"
                                     % (res.success,
                                        getattr(res, "reason", None)))
            if target.isValid() is not False:
                raise AssertionError("snapshot isValid must be False")
            repeated = [n.text() for n in page.text("AUTO_TARGET").find()]
            if repeated != ["AUTO_TARGET"]:
                raise AssertionError("snapshot repeated query=%r" % (repeated,))
            later = page.text("尾部文本").findOne()
            if later is None or later.text() != "尾部文本":
                raise AssertionError("snapshot page reuse failed: %r" % (later,))
        return True

    check("snapshot_context.reuse_queries", snapshot_context_reuse_queries)

    def expired_query_strict():
        err_cls = getattr(auto, "NodeUnavailableError", None)
        if err_cls is None:
            try:
                from wumin.auto import NodeUnavailableError as err_cls
            except Exception as e:
                raise AssertionError("NodeUnavailableError unavailable: %r" % (e,))
        if not isinstance(err_cls, type) or not issubclass(err_cls, Exception):
            raise AssertionError("invalid NodeUnavailableError: %r" % (err_cls,))
        n = auto.text("AUTO_TARGET").findOne()
        if n is None:
            raise AssertionError("AUTO_TARGET missing")
        if n.release() is not True:
            raise AssertionError("release() returned False")

        def expect_strict(fn, label):
            try:
                fn()
            except err_cls as e:
                reason = getattr(e, "reason", None)
                if reason not in ("NODE_EXPIRED", "NODE_NOT_FOUND"):
                    raise AssertionError("%s wrong reason=%r" % (label, reason))
                return
            except Exception as e:
                raise AssertionError("%s raised %s: %s"
                                     % (label, type(e).__name__, e))
            raise AssertionError("%s did not raise NodeUnavailableError" % label)

        expect_strict(lambda: n.parent(strict=True), "parent(strict=True)")
        expect_strict(lambda: n.children(strict=True), "children(strict=True)")
        expect_strict(lambda: n.find(auto.text("AUTO_TARGET"), strict=True),
                      "find(strict=True)")
        expect_strict(lambda: n.findOne(auto.text("AUTO_TARGET"), strict=True),
                      "findOne(strict=True)")
        if n.parent() is not None:
            raise AssertionError("non-strict parent() after release must be None")
        if n.children() != []:
            raise AssertionError("non-strict children() after release must be []")
        if n.find(auto.text("AUTO_TARGET")) != []:
            raise AssertionError("non-strict find() after release must be []")
        if n.findOne(auto.text("AUTO_TARGET")) is not None:
            raise AssertionError("non-strict findOne() after release must be None")
        ok = auto.text("AUTO_TARGET").findOne()
        if ok is None:
            raise AssertionError("fresh AUTO_TARGET missing")
        parent = ok.parent(strict=True)
        if parent is None:
            raise AssertionError("live parent(strict=True) returned None")
        if not parent.children(strict=True):
            raise AssertionError("live children(strict=True) returned empty")
        return True

    check("node.expired_query_strict", expired_query_strict)

    def server_expired_query_reason():
        from wumin.auto.client import IpcClient

        raw = IpcClient()
        try:
            unknown = "n999999999"
            for action, payload in (
                ("get_parent", {"action": "get_parent", "node_id": unknown}),
                ("get_children", {"action": "get_children", "node_id": unknown}),
                ("find_children_nodes",
                 {"action": "find_children_nodes", "node_id": unknown,
                  "query": {"text": "AUTO_TARGET"}, "limit": 1}),
            ):
                res = raw.send_cmd(payload)
                if not isinstance(res, dict) or res.get("status") != "fail":
                    raise AssertionError("unknown %s returned %r" % (action, res))
                if res.get("reason") != "NODE_NOT_FOUND":
                    raise AssertionError("unknown %s expected NODE_NOT_FOUND got %r"
                                         % (action, res.get("reason")))
            n = auto.text("AUTO_TARGET").findOne()
            if n is None:
                raise AssertionError("AUTO_TARGET missing")
            if getattr(n, "_released", None) is not False:
                raise AssertionError("fresh node _released=%r"
                                     % getattr(n, "_released", None))
            node_id = n.id
            if not node_id:
                raise AssertionError("node id missing")
            rel = raw.send_cmd({"action": "release_node", "node_id": node_id})
            if not isinstance(rel, dict) or rel.get("status") != "ok":
                raise AssertionError("raw release_node failed: %r" % (rel,))
            if getattr(n, "_released", None) is not False:
                raise AssertionError("raw release changed python _released: %r"
                                     % getattr(n, "_released", None))
            err_cls = getattr(auto, "NodeUnavailableError", None)
            if err_cls is None:
                from wumin.auto import NodeUnavailableError as err_cls

            def expect_expired(fn, label):
                try:
                    fn()
                except err_cls as e:
                    if getattr(e, "reason", None) != "NODE_EXPIRED":
                        raise AssertionError("%s wrong reason=%r"
                                             % (label, getattr(e, "reason", None)))
                    return
                except Exception as e:
                    raise AssertionError("%s raised %s: %s"
                                         % (label, type(e).__name__, e))
                raise AssertionError("%s did not raise NodeUnavailableError" % label)

            expect_expired(lambda: n.parent(strict=True), "server parent(strict=True)")
            expect_expired(lambda: n.children(strict=True),
                           "server children(strict=True)")
            expect_expired(lambda: n.find(auto.text("AUTO_TARGET"), strict=True),
                           "server find(strict=True)")
            t0 = time.time()
            expect_expired(
                lambda: n.findOne(auto.text("AUTO_TARGET"), timeout=200, strict=True),
                "server findOne(timeout=200, strict=True)")
            if time.time() - t0 >= 0.6:
                raise AssertionError("strict findOne slow %.3fs" % (time.time() - t0))
            if n.parent() is not None:
                raise AssertionError("server non-strict parent() must be None")
            if n.children() != []:
                raise AssertionError("server non-strict children() must be []")
            if n.find(auto.text("AUTO_TARGET")) != []:
                raise AssertionError("server non-strict find() must be []")
            if n.findOne(auto.text("AUTO_TARGET")) is not None:
                raise AssertionError("server non-strict findOne() must be None")
            after = raw.send_cmd({"action": "get_parent", "node_id": node_id})
            if not isinstance(after, dict) or after.get("status") != "fail" \
                    or after.get("reason") != "NODE_EXPIRED":
                raise AssertionError("released id get_parent expected NODE_EXPIRED: %r"
                                     % (after,))
            again = raw.send_cmd({"action": "get_parent", "node_id": unknown})
            if not isinstance(again, dict) or again.get("status") != "fail" \
                    or again.get("reason") != "NODE_NOT_FOUND":
                raise AssertionError("unknown id get_parent expected NODE_NOT_FOUND: %r"
                                     % (again,))
            return True
        finally:
            raw.close()

    check("node.server_expired_query_reason", server_expired_query_reason)

    def server_action_failed_strict():
        from wumin.auto.client import IpcClient

        original = IpcClient.send_cmd
        calls = {"get_parent": 0, "get_children": 0, "find_children_nodes": 0}

        def fake_send_cmd(self, cmd_dict, *args, **kwargs):
            action = cmd_dict.get("action") if isinstance(cmd_dict, dict) else None
            if action in calls:
                calls[action] += 1
                return {"status": "fail", "reason": "ACTION_FAILED",
                        "method": "none"}
            return original(self, cmd_dict, *args, **kwargs)

        IpcClient.send_cmd = fake_send_cmd
        try:
            err_cls = getattr(auto, "NodeUnavailableError", None)
            if err_cls is None:
                from wumin.auto import NodeUnavailableError as err_cls
            node = auto.UiObject("n1", {"text": "X"})
            if node.id != "n1":
                raise AssertionError("UiObject id=%r" % (node.id,))
            if getattr(node, "_released", None) is not False:
                raise AssertionError("fresh UiObject _released=%r"
                                     % getattr(node, "_released", None))

            def expect_action_failed(fn, label):
                t0 = time.time()
                try:
                    fn()
                except err_cls as e:
                    elapsed = time.time() - t0
                    if getattr(e, "reason", None) != "ACTION_FAILED":
                        raise AssertionError("%s wrong reason=%r"
                                             % (label, getattr(e, "reason", None)))
                    if elapsed >= 0.5:
                        raise AssertionError("%s slow %.3fs" % (label, elapsed))
                    return
                except Exception as e:
                    raise AssertionError("%s raised %s: %s"
                                         % (label, type(e).__name__, e))
                raise AssertionError("%s did not raise NodeUnavailableError" % label)

            expect_action_failed(lambda: node.parent(strict=True),
                                 "parent(strict=True)")
            expect_action_failed(lambda: node.children(strict=True),
                                 "children(strict=True)")
            expect_action_failed(
                lambda: node.find(auto.text("AUTO_TARGET"), strict=True),
                "find(strict=True)")
            expect_action_failed(
                lambda: node.findOne(auto.text("AUTO_TARGET"), timeout=200,
                                     strict=True),
                "findOne(timeout=200, strict=True)")
            if node.parent() is not None:
                raise AssertionError("non-strict parent() must be None")
            if node.children() != []:
                raise AssertionError("non-strict children() must be []")
            if node.find(auto.text("AUTO_TARGET")) != []:
                raise AssertionError("non-strict find() must be []")
            before = calls["find_children_nodes"]
            t0 = time.time()
            if node.findOne(auto.text("AUTO_TARGET"), timeout=200) is not None:
                raise AssertionError("non-strict findOne(timeout=200) must be None")
            elapsed = time.time() - t0
            after = calls["find_children_nodes"]
            if elapsed >= 0.5:
                raise AssertionError("non-strict findOne(timeout=200) slow %.3fs"
                                     % elapsed)
            if after - before != 1:
                raise AssertionError("non-strict findOne polled %d times"
                                     % (after - before))
            if node.findOne(auto.text("AUTO_TARGET")) is not None:
                raise AssertionError("non-strict findOne(timeout=0) must be None")
            return True
        finally:
            IpcClient.send_cmd = original

    check("node.server_action_failed_strict", server_action_failed_strict)

    def snapshot_projected_fields():
        allowed = {"text", "bounds", "clickable"}
        nodes = auto.classContains("").snapshot(
            fields=["text", "bounds", "clickable"]).find()
        if len(nodes) < 6:
            raise AssertionError("projected snapshot nodes=%d" % len(nodes))
        for idx, n in enumerate((nodes[0], nodes[len(nodes) // 2], nodes[-1])):
            info = n.info
            extra = set(info.keys()) - allowed
            if extra:
                raise AssertionError("sample%d unexpected projected keys: %r"
                                     % (idx, sorted(extra)))
            if "id" in info or n.id is not None:
                raise AssertionError("sample%d has id: keys=%r id=%r"
                                     % (idx, sorted(info.keys()), n.id))
            if not isinstance(n.text(), str):
                raise AssertionError("sample%d text invalid: %r" % (idx, n.text()))
            b = n.bounds()
            if not isinstance(b, dict) or not all(
                    k in b for k in ("left", "top", "right", "bottom")):
                raise AssertionError("sample%d bounds invalid: %r" % (idx, b))
            c = n.center()
            if not isinstance(c, (tuple, list)) or len(c) != 2:
                raise AssertionError("sample%d center invalid: %r" % (idx, c))
        fields2 = ["text", "bounds", "clickable", "class", "package"]
        with auto.snapshot(fields=fields2) as page:
            target = page.text("AUTO_TARGET").findOne()
            if target is None or target.text() != "AUTO_TARGET":
                raise AssertionError("projected page target wrong: %r" % (target,))
            if target.id is not None:
                raise AssertionError("projected page target id=%r" % (target.id,))
            extra = set(target.info.keys()) - set(fields2)
            if extra:
                raise AssertionError("projected page extra keys: %r"
                                     % (sorted(extra),))
            clickable_texts = {n.text() for n in page.clickable().find()}
            if "CLICK_ME" not in clickable_texts:
                raise AssertionError("projected clickable missing CLICK_ME: %r"
                                     % (clickable_texts,))
            auto_input = page.textContains("AUTO").filter(
                lambda n: n.text() == "AUTO_INPUT").findOne()
            if auto_input is None or auto_input.text() != "AUTO_INPUT":
                raise AssertionError("projected filter findOne failed: %r"
                                     % (auto_input,))
            b = target.bounds()
            hit = (b["left"], b["top"], b["right"], b["bottom"])
            if page.text("AUTO_TARGET").bounds(*hit).findOne() is None:
                raise AssertionError("projected page bounds hit returned None")
            if not page.text("AUTO_TARGET").exists():
                raise AssertionError("projected page exists() False")
            if target.click() is not False:
                raise AssertionError("projected snapshot click must be False")
            res = target.tryClick()
            if res.success is not False or res.reason != "SNAPSHOT_ONLY":
                raise AssertionError("projected tryClick success=%r reason=%r"
                                     % (res.success,
                                        getattr(res, "reason", None)))
        return True

    check("snapshot.projected_fields", snapshot_projected_fields)

    def snapshot_projected_missing_field():
        with auto.snapshot(fields=["bounds"]) as page2:
            matched = page2.text("AUTO_TARGET").find()
            if matched != []:
                raise AssertionError("text not projected but matched: %r"
                                     % (matched,))
            clickable_nodes = page2.clickable(True).find()
            if clickable_nodes != []:
                raise AssertionError("clickable not projected but matched: %r"
                                     % (clickable_nodes,))
            bounds_nodes = page2.bounds(0, 0, 2000, 3000).find()
            if len(bounds_nodes) < 1:
                raise AssertionError("bounds query on bounds-only snapshot returned none")
            for n in bounds_nodes[:3]:
                if set(n.info.keys()) - {"bounds"}:
                    raise AssertionError("bounds-only node extra keys: %r"
                                         % (sorted(n.info.keys()),))
                b = n.bounds()
                if not isinstance(b, dict) or not all(
                        k in b for k in ("left", "top", "right", "bottom")):
                    raise AssertionError("bounds-only node bounds invalid: %r" % (b,))
                c = n.center()
                if not isinstance(c, (tuple, list)) or len(c) != 2:
                    raise AssertionError("bounds-only node center invalid: %r" % (c,))
            nodes = page2.classContains("").find()
            if not isinstance(nodes, list):
                raise AssertionError("bounds-only page returned %r" % type(nodes))
            for n in nodes[:3]:
                if not isinstance(n.bounds(), dict):
                    raise AssertionError("bounds-only page bounds invalid: %r"
                                         % (n.bounds(),))
                if "text" in n.info or "id" in n.info:
                    raise AssertionError("bounds-only page keys unexpected: %r"
                                         % (sorted(n.info.keys()),))
        direct = auto.classContains("").snapshot(fields=["bounds"]).find()
        if len(direct) < 6:
            raise AssertionError("bounds-only snapshot nodes=%d" % len(direct))
        first = direct[0]
        b = first.bounds()
        if not isinstance(b, dict) or not all(
                k in b for k in ("left", "top", "right", "bottom")):
            raise AssertionError("bounds-only snapshot bounds invalid: %r" % (b,))
        if "text" in first.info or "id" in first.info:
            raise AssertionError("bounds-only snapshot keys unexpected: %r"
                                 % (sorted(first.info.keys()),))
        return True

    check("snapshot.projected_missing_field", snapshot_projected_missing_field)

    def snapshot_projected_visible_default():
        n = auto.classContains("").snapshot(fields=["text"]).find()
        if len(n) < 1:
            raise AssertionError("text-only snapshot returned no nodes")
        samples = (n[0], n[len(n) // 2], n[-1])
        for idx, node in enumerate(samples):
            extra = set(node.info.keys()) - {"text"}
            if extra:
                raise AssertionError("sample%d unexpected keys: %r"
                                     % (idx, sorted(extra)))
            if "visible_to_user" in node.info:
                raise AssertionError("sample%d unexpectedly has visible_to_user"
                                     % idx)
        if n[0].isVisibleToUser() is not False:
            raise AssertionError("text-only snapshot isVisibleToUser()=%r, expected False"
                                 % (n[0].isVisibleToUser(),))
        full = auto.classContains("").snapshot().find()
        live = auto.classContains("").find()
        full_target = None
        for node in full:
            if node.text() == "AUTO_TARGET":
                full_target = node
                break
        live_target = None
        for node in live:
            if node.text() == "AUTO_TARGET":
                live_target = node
                break
        if full_target is None or live_target is None:
            raise AssertionError("AUTO_TARGET missing full=%r live=%r"
                                 % (full_target is not None,
                                    live_target is not None))
        if "visible_to_user" not in full_target.info:
            raise AssertionError("full snapshot missing visible_to_user: keys=%r"
                                 % (sorted(full_target.info.keys()),))
        if not isinstance(full_target.info.get("visible_to_user"), bool):
            raise AssertionError("full snapshot visible_to_user not bool: %r"
                                 % (full_target.info.get("visible_to_user"),))
        if full_target.isVisibleToUser() is not full_target.info["visible_to_user"]:
            raise AssertionError("full snapshot isVisibleToUser() mismatch: %r vs %r"
                                 % (full_target.isVisibleToUser(),
                                    full_target.info["visible_to_user"]))
        if full_target.isVisibleToUser() != live_target.isVisibleToUser():
            raise AssertionError("visibility differs full=%r live=%r"
                                 % (full_target.isVisibleToUser(),
                                    live_target.isVisibleToUser()))
        with auto.snapshot(fields=["bounds"]) as page:
            bounds_nodes = page.bounds(0, 0, 2000, 3000).find()
            if bounds_nodes:
                for node in bounds_nodes:
                    if "visible_to_user" in node.info:
                        raise AssertionError("bounds-only node has visible_to_user")
                    if node.isVisibleToUser() is not False:
                        raise AssertionError("bounds-only node isVisibleToUser()=%r"
                                             % (node.isVisibleToUser(),))
        return True

    check("snapshot.projected_visible_default", snapshot_projected_visible_default)

    # 输入
    node = auto.editable(True).findOne()
    check("action.set_text", lambda: node.setText("hello-auto"))
    time.sleep(0.4)
    check("action.set_text_verify", lambda: auto.text("hello-auto").exists())

    # 等待
    t0 = time.time()
    missing = auto.text("NOT_EXIST_12345").findOne(timeout=600)
    elapsed = (time.time() - t0) * 1000
    check("wait.timeout_none", lambda: missing is None)
    check("wait.timeout_elapsed", lambda: 450 <= elapsed <= 2500)
    t0 = time.time()
    found = auto.text("AUTO_TARGET").findOne(timeout=800)
    check("wait.found", lambda: found is not None and (time.time() - t0) < 1.0)

    # bounds 下推与 timeout：命中快速返回，不命中在短超时后返回 None
    target_bounds = auto.text("AUTO_TARGET").findOne().bounds()
    hit_region = (target_bounds["left"], target_bounds["top"],
                  target_bounds["right"], target_bounds["bottom"])
    t0 = time.time()
    hit300 = auto.text("AUTO_TARGET").bounds(*hit_region).findOne(timeout=300)
    hit300_elapsed = time.time() - t0
    t0 = time.time()
    hit800 = auto.text("AUTO_TARGET").bounds(*hit_region).findOne(timeout=800)
    hit800_elapsed = time.time() - t0
    check("bounds.timeout_hit",
          lambda: hit300 is not None and hit800 is not None
          and hit300.text() == "AUTO_TARGET")
    check("bounds.timeout_hit_fast",
          lambda: hit300_elapsed < 0.9 and hit800_elapsed < 0.9)
    t0 = time.time()
    miss_node = auto.text("AUTO_TARGET").bounds(0, 0, 1, 1).findOne(timeout=300)
    miss_elapsed = time.time() - t0
    check("bounds.timeout_miss_none", lambda: miss_node is None)
    check("bounds.timeout_miss_elapsed",
          lambda: 0.18 <= miss_elapsed <= 1.5)

    # 坐标手势
    check("gesture.swipe", lambda: auto.swipe(540, 1600, 540, 900, 200) is None or True)
    check("gesture.scroll_down", lambda: auto.scrollDown() is None or True)
    check("gesture.press", lambda: auto.press(540, 1200, 300) is None or True)

    # 屏幕指标缩放
    w, h = auto.getDeviceSize()
    auto.setScreenMetrics(1080, h)
    check("metrics.set", lambda: True)
    auto.setScreenMetrics(w, h)

    # auto.stats() 统计回归
    STATS_KEYS = ("queries", "nodes_visited", "nodes_returned", "cache_size",
                  "cache_evictions", "expired_nodes", "active_waits",
                  "merged_waits", "gesture_fallbacks", "find_calls",
                  "wait_calls", "ipc_calls", "ipc_bytes_received")

    def stats_keys_and_types():
        s = auto.stats()
        if not isinstance(s, dict):
            raise AssertionError("stats() returned %r" % type(s))
        missing = [k for k in STATS_KEYS if k not in s]
        if missing:
            raise AssertionError("stats missing keys: %r" % (missing,))
        for k in STATS_KEYS:
            v = s[k]
            if (isinstance(v, bool) or not isinstance(v, (int, float))
                    or v < 0):
                raise AssertionError("%s invalid value %r (%s)"
                                     % (k, v, type(v).__name__))
        return True

    check("stats.keys_and_types", stats_keys_and_types)

    def stats_counters_advance():
        auto.stats(reset=True)
        node = auto.text("AUTO_TARGET").findOne()
        if node is None:
            raise AssertionError("AUTO_TARGET missing")
        w2, h2 = auto.getDeviceSize()
        if not (w2 > 0 and h2 > 0):
            raise AssertionError("bad device size %r" % ((w2, h2),))
        s1 = auto.stats()
        for key in ("queries", "ipc_calls", "nodes_returned",
                    "nodes_visited", "find_calls"):
            if s1.get(key, 0) < 1:
                raise AssertionError("%s=%r after findOne+getDeviceSize"
                                     % (key, s1.get(key)))
        if s1.get("ipc_bytes_received", 0) <= 0:
            raise AssertionError("ipc_bytes_received=%r"
                                 % s1.get("ipc_bytes_received"))
        s2 = auto.stats()
        if (s2.get("ipc_calls") != s1.get("ipc_calls")
                or s2.get("queries") != s1.get("queries")):
            raise AssertionError("stats() self-counted: %r -> %r" % (s1, s2))
        nodes = auto.text("CLICK_ME").find()
        if not nodes:
            raise AssertionError("CLICK_ME find() returned empty")
        s3 = auto.stats()
        if s3.get("nodes_returned", 0) <= s1.get("nodes_returned", 0):
            raise AssertionError("nodes_returned did not increase: %r -> %r"
                                 % (s1.get("nodes_returned"),
                                    s3.get("nodes_returned")))
        return True

    check("stats.counters_advance", stats_counters_advance)

    def stats_cache_gauge():
        auto.stats(reset=True)
        n = auto.text("AUTO_TARGET").findOne()
        if n is None:
            raise AssertionError("AUTO_TARGET missing")
        s1 = auto.stats()
        if s1.get("cache_size", 0) < 1:
            raise AssertionError("cache_size=%r after findOne"
                                 % s1.get("cache_size"))
        if n.release() is not True:
            raise AssertionError("node.release() returned False")
        s2 = auto.stats()
        if not (s2.get("cache_size", 0) < s1.get("cache_size", 0)):
            raise AssertionError("cache_size did not shrink: %r -> %r"
                                 % (s1.get("cache_size"),
                                    s2.get("cache_size")))
        return True

    check("stats.cache_gauge", stats_cache_gauge)

    def stats_reset_semantics():
        auto.stats(reset=True)
        n = auto.text("AUTO_TARGET").findOne()
        if n is None:
            raise AssertionError("AUTO_TARGET missing")
        before = auto.stats(reset=True)
        if not isinstance(before, dict):
            raise AssertionError("reset snapshot is %r" % type(before))
        for key in ("queries", "ipc_calls", "nodes_visited",
                    "nodes_returned", "find_calls"):
            if before.get(key, 0) <= 0:
                raise AssertionError("reset snapshot %s=%r"
                                     % (key, before.get(key)))
        if before.get("cache_size", 0) < 1:
            raise AssertionError("reset snapshot cache_size=%r"
                                 % before.get("cache_size"))
        after = auto.stats()
        for key in ("queries", "ipc_calls", "nodes_visited",
                    "nodes_returned", "find_calls"):
            if after.get(key) != 0:
                raise AssertionError("after reset %s=%r"
                                     % (key, after.get(key)))
        if after.get("cache_size", 0) < 1:
            raise AssertionError("cache gauge cleared on reset: %r"
                                 % after.get("cache_size"))
        again = auto.stats()
        if again.get("queries") != 0 or again.get("ipc_calls") != 0:
            raise AssertionError("stats() self-counted after reset: %r" % again)
        try:
            n.release()
        except Exception:
            pass
        return True

    check("stats.reset_semantics", stats_reset_semantics)

    def stats_active_waits_zero():
        wait = auto.text("NO_SUCH_STATS_WAIT").findOne(timeout=120)
        if wait is not None:
            raise AssertionError("unexpected node for NO_SUCH_STATS_WAIT")
        s = auto.stats()
        if s.get("active_waits", -1) != 0:
            raise AssertionError("active_waits=%r after wait settled"
                                 % s.get("active_waits"))
        return True

    check("stats.active_waits_zero", stats_active_waits_zero)

    def keep_screen_on_smoke():
        if auto.keepScreenOn(True) is not True:
            raise AssertionError("keepScreenOn(True) did not return True")
        if auto.keepScreenOn(False) is not True:
            raise AssertionError("keepScreenOn(False) did not return True")
        return True

    check("action.keep_screen_on_smoke", keep_screen_on_smoke)
except Exception as e:
    failed.append({"name": "fatal", "err": "%s: %s" % (type(e).__name__, str(e)[:150])})

out["total"] = len(passed) + len(failed)
out["passed_count"] = len(passed)
try:
    open(RESULT, "w").write(json.dumps(out, ensure_ascii=False))
except Exception:
    pass
print(json.dumps({"passed": len(passed), "failed": len(failed)}))
