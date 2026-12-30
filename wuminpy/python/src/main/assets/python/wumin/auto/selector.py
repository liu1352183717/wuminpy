import re
import threading
import time

from .client import acquire_isolated_client, client, release_isolated_client


_query_lock = threading.Lock()
_query_count = 0


def _record_query():
    global _query_count
    with _query_lock:
        _query_count += 1


def get_query_count(reset=False):
    """Return cumulative selector executions; reset=True also zeroes it."""
    global _query_count
    with _query_lock:
        value = _query_count
        if reset:
            _query_count = 0
        return value


class ActionResult:
    """Result of a node action (tryClick / tryLongClick)."""

    __slots__ = ("success", "reason", "method", "elapsed_ms")

    def __init__(self, success=False, reason="UNKNOWN", method="none", elapsed_ms=0.0):
        self.success = bool(success)
        self.reason = str(reason)
        self.method = str(method)
        self.elapsed_ms = float(elapsed_ms)

    def __bool__(self):
        return self.success

    def to_dict(self):
        return {
            "success": self.success,
            "reason": self.reason,
            "method": self.method,
            "elapsed_ms": self.elapsed_ms,
        }

    def __repr__(self):
        return "<ActionResult success=%r reason=%r method=%r elapsed_ms=%.2f>" % (
            self.success, self.reason, self.method, self.elapsed_ms)


def _ok(res):
    return isinstance(res, dict) and res.get("status") == "ok"


class NodeUnavailableError(RuntimeError):
    """Raised by strict subtree queries when the cached node is gone."""

    def __init__(self, reason="UNKNOWN"):
        self.reason = str(reason)
        super().__init__(self.reason)

    def __repr__(self):
        return "NodeUnavailableError(%r)" % (self.reason,)


def _server_fail_reason(res):
    """Return the server failure reason for status=='fail' (default ACTION_FAILED)."""
    if not isinstance(res, dict) or res.get("status") != "fail":
        return None
    reason = res.get("reason")
    if isinstance(reason, str) and reason:
        return reason
    return "ACTION_FAILED"


def _action_result(res, started, default_method="accessibility"):
    elapsed_ms = (time.monotonic() - started) * 1000.0
    if not isinstance(res, dict):
        return ActionResult(False, "UNKNOWN", "none", elapsed_ms)
    if res.get("status") == "ok":
        return ActionResult(
            True,
            res.get("reason") or "OK",
            res.get("method") or default_method,
            elapsed_ms,
        )
    reason = res.get("reason")
    if not reason:
        reason = "ACTION_FAILED" if res.get("status") == "fail" else "UNKNOWN"
    return ActionResult(False, reason, res.get("method") or "none", elapsed_ms)


def _center_in_rect(node, rect):
    bounds = node.get("bounds") or {}
    try:
        cx = (int(bounds["left"]) + int(bounds["right"])) // 2
        cy = (int(bounds["top"]) + int(bounds["bottom"])) // 2
    except Exception:
        return False
    return rect[0] <= cx <= rect[2] and rect[1] <= cy <= rect[3]


_STR_FROZEN_FIELDS = {
    "text": "text", "text_contains": "text",
    "text_starts_with": "text", "text_ends_with": "text",
    "desc": "desc", "desc_contains": "desc",
    "class_name": "class", "class_contains": "class",
    "id": "view_id", "package_name": "package",
}
_EXACT_FROZEN_KEYS = ("text", "desc", "class_name", "id", "package_name")
_CONTAINS_FROZEN_KEYS = ("text_contains", "desc_contains", "class_contains")
_BOOL_FROZEN_KEYS = (
    "clickable", "long_clickable", "scrollable", "checkable", "checked",
    "focusable", "focused", "selected", "editable", "enabled", "visible_to_user",
)
_INT_FROZEN_KEYS = ("index", "depth")


def _frozen_bool(value):
    if isinstance(value, bool):
        return value
    if isinstance(value, str):
        if value == "true":
            return True
        if value == "false":
            return False
    raise ValueError("invalid boolean")


def _frozen_int(value):
    if isinstance(value, bool):
        raise ValueError("invalid int")
    if isinstance(value, int):
        return value
    if isinstance(value, float):
        if not value.is_integer():
            raise ValueError("invalid int")
        return int(value)
    if isinstance(value, str):
        return int(value)
    raise ValueError("invalid int")


def _frozen_regex(value):
    if not isinstance(value, str):
        return None
    try:
        return re.compile(value)
    except Exception:
        return None


def _prepare_frozen_query(query):
    """Compile a selector query for local matching; None means never match."""
    if not isinstance(query, dict) or not query:
        return None
    criteria = {"strings": {}, "regex": {}, "bools": {}, "ints": {},
                "center": None}
    try:
        for key in _STR_FROZEN_FIELDS:
            if key in query:
                value = query[key]
                if not isinstance(value, str):
                    return None
                criteria["strings"][key] = value
        for key in _BOOL_FROZEN_KEYS:
            if key in query:
                criteria["bools"][key] = _frozen_bool(query[key])
        for key in _INT_FROZEN_KEYS:
            if key in query:
                criteria["ints"][key] = _frozen_int(query[key])
        if "text_matches" in query:
            criteria["regex"]["text_matches"] = _frozen_regex(query["text_matches"])
        if "desc_matches" in query:
            criteria["regex"]["desc_matches"] = _frozen_regex(query["desc_matches"])
        if "center_in" in query:
            center = query["center_in"]
            if not isinstance(center, (list, tuple)) or len(center) < 4:
                return None
            criteria["center"] = tuple(_frozen_int(v) for v in center[:4])
    except Exception:
        return None
    return criteria


def _frozen_node_matches(node, criteria):
    if criteria is None or not isinstance(node, dict):
        return False
    for key, expected in criteria["strings"].items():
        raw = node.get(_STR_FROZEN_FIELDS[key])
        if raw is None:
            return False
        actual = str(raw)
        if key in _EXACT_FROZEN_KEYS:
            if actual != expected:
                return False
        elif key in _CONTAINS_FROZEN_KEYS:
            if expected not in actual:
                return False
        elif key == "text_starts_with":
            if not actual.startswith(expected):
                return False
        elif key == "text_ends_with":
            if not actual.endswith(expected):
                return False
        else:
            return False
    for key, pattern in criteria["regex"].items():
        raw = node.get("text" if key == "text_matches" else "desc")
        if raw is None or pattern is None:
            return False
        try:
            if pattern.fullmatch(str(raw)) is None:
                return False
        except Exception:
            return False
    for key, expected in criteria["bools"].items():
        # 字段投影可能省略该字段；缺失字段视为不匹配对应条件。
        if key not in node or node.get(key) is None:
            return False
        if bool(node.get(key)) != expected:
            return False
    for key, expected in criteria["ints"].items():
        if key not in node or node.get(key) is None:
            return False
        try:
            actual = int(node.get(key))
        except Exception:
            return False
        if actual != expected:
            return False
    center = criteria["center"]
    if center is not None and not _center_in_rect(node, center):
        return False
    return True


class UiObject:
    """A node from the Android accessibility tree."""

    def __init__(self, node_id, info=None):
        self.id = node_id
        self.info = info or {}
        self._snapshot = node_id is None
        self._released = False

    def snapshot(self):
        """Return a property snapshot copy without a native node handle."""
        info = dict(self.info)
        info.pop("id", None)
        return UiObject(None, info)

    def _require_native(self):
        if self._snapshot:
            raise ValueError(
                "snapshot node has no native handle; use auto.<selector>() instead")

    def _native_ready(self):
        return (not self._snapshot) and (not self._released) and bool(self.id)

    def tryClick(self, fallback=False):
        started = time.monotonic()
        if self._snapshot:
            return ActionResult(
                False, "SNAPSHOT_ONLY", "none", (time.monotonic() - started) * 1000.0)
        if self._released or not self.id:
            return ActionResult(
                False, "NODE_EXPIRED", "none", (time.monotonic() - started) * 1000.0)
        try:
            res = client.send_cmd(
                {"action": "click_by_id", "node_id": self.id, "fallback": bool(fallback)})
        except Exception:
            return ActionResult(
                False, "UNKNOWN", "none", (time.monotonic() - started) * 1000.0)
        return _action_result(res, started, "accessibility")

    def click(self, delay_after=0, fallback=False):
        """安全点击：默认不再无条件坐标兜底，返回是否成功。"""
        result = self.tryClick(fallback=fallback)
        client.delay(delay_after)
        return result.success

    def tryLongClick(self, fallback=False):
        started = time.monotonic()
        if self._snapshot:
            return ActionResult(
                False, "SNAPSHOT_ONLY", "none", (time.monotonic() - started) * 1000.0)
        if self._released or not self.id:
            return ActionResult(
                False, "NODE_EXPIRED", "none", (time.monotonic() - started) * 1000.0)
        try:
            res = client.send_cmd(
                {"action": "long_click_by_id", "node_id": self.id,
                 "fallback": bool(fallback)})
        except Exception:
            return ActionResult(
                False, "UNKNOWN", "none", (time.monotonic() - started) * 1000.0)
        return _action_result(res, started, "accessibility")

    def longClick(self, delay_after=0, fallback=False):
        result = self.tryLongClick(fallback=fallback)
        client.delay(delay_after)
        return result.success

    def clickCenter(self, delay_after=0):
        """按节点 info 中真实屏幕 bounds 的中心点击（不经过坐标缩放）。"""
        if self._released or (not self._snapshot and not self.id):
            return False
        center = self.center()
        if center is None:
            return False
        from .core import clickScreen
        return clickScreen(center[0], center[1], delay_after)

    def longClickCenter(self, delay_after=0, duration=1000):
        if self._released or (not self._snapshot and not self.id):
            return False
        center = self.center()
        if center is None:
            return False
        from .core import longClickScreen
        return longClickScreen(center[0], center[1], duration, delay_after)

    def center(self):
        """节点中心坐标，取不到返回 None。"""
        b = self.info.get("bounds") or {}
        try:
            return ((int(b["left"]) + int(b["right"])) // 2,
                    (int(b["top"]) + int(b["bottom"])) // 2)
        except Exception:
            return None

    def isValid(self):
        """节点是否仍有有效原生句柄（快照/已释放/无 id 直接 False）。"""
        if self._snapshot or self._released or not self.id:
            return False
        try:
            res = client.send_cmd({"action": "is_node_valid", "node_id": self.id})
        except Exception:
            return False
        if not isinstance(res, dict):
            return False
        if res.get("valid") is True and res.get("status") == "ok":
            return True
        return False

    def refresh(self):
        """向服务端刷新缓存节点信息，成功更新属性并保留 id。"""
        if self._snapshot or self._released or not self.id:
            return False
        try:
            res = client.send_cmd({"action": "refresh_node", "node_id": self.id})
        except Exception:
            return False
        if not _ok(res):
            return False
        node = res.get("node")
        if not isinstance(node, dict):
            return False
        info = dict(node)
        info["id"] = self.id
        # refresh_node 只返回节点属性，不带原查询中的树位置；保留旧 depth/index 比归零更准确。
        info["depth"] = self.info.get("depth", info.get("depth", 0))
        info["index"] = self.info.get("index", info.get("index", 0))
        self.info = info
        return True

    def release(self):
        """释放服务端缓存节点；本地立即标记失效，之后不再发动作 IPC。"""
        if self._snapshot or not self.id:
            return True
        if self._released:
            return True
        try:
            res = client.send_cmd({"action": "release_node", "node_id": self.id})
            ok = _ok(res)
        except Exception:
            ok = False
        finally:
            self._released = True
        return ok

    def scrollForward(self):
        if not self._native_ready():
            return False
        res = client.send_cmd({"action": "scroll_forward", "node_id": self.id})
        return _ok(res)

    def scrollBackward(self):
        if not self._native_ready():
            return False
        res = client.send_cmd({"action": "scroll_backward", "node_id": self.id})
        return _ok(res)

    def setText(self, text):
        if not self._native_ready():
            return False
        res = client.send_cmd({"action": "set_text", "node_id": self.id, "text": str(text)})
        return _ok(res)

    def paste(self):
        if not self._native_ready():
            return False
        res = client.send_cmd({"action": "paste", "node_id": self.id})
        return _ok(res)

    def text(self): return self.info.get("text", "")
    def desc(self): return self.info.get("desc", "")
    def bounds(self): return self.info.get("bounds", {})
    def package(self): return self.info.get("package", "")
    def className(self): return self.info.get("class", "")
    def viewId(self): return self.info.get("view_id", "")
    def isClickable(self): return self.info.get("clickable", False)
    def isLongClickable(self): return self.info.get("long_clickable", False)
    def isScrollable(self): return self.info.get("scrollable", False)
    def isCheckable(self): return self.info.get("checkable", False)
    def isChecked(self): return self.info.get("checked", False)
    def isEditable(self): return self.info.get("editable", False)
    def isFocused(self): return self.info.get("focused", False)
    def isFocusable(self): return self.info.get("focusable", False)
    def isEnabled(self): return self.info.get("enabled", False)
    def isSelected(self): return self.info.get("selected", False)
    def depth(self): return self.info.get("depth", 0)
    def childCount(self): return self.info.get("child_count", 0)
    def index(self): return self.info.get("index", 0)
    def isVisibleToUser(self):
        if "visible_to_user" in self.info:
            return bool(self.info.get("visible_to_user"))
        # 投影快照可能未包含该字段，不能默认可见；非快照保持旧默认 True 兼容。
        return False if self._snapshot else True

    def child(self, i):
        nodes = self.children()
        return nodes[i] if 0 <= i < len(nodes) else None

    def find(self, selector, strict=False):
        """在当前节点子树里查找（AutoJS 的 node.find(selector)）。"""
        self._require_native()
        if self._released or not self.id:
            if strict:
                raise NodeUnavailableError("NODE_EXPIRED")
            return []
        return selector._execute(root_id=self.id, limit=0, timeout=0, strict=strict)

    def findOne(self, selector, timeout=0, strict=False):
        self._require_native()
        if self._released or not self.id:
            if strict:
                raise NodeUnavailableError("NODE_EXPIRED")
            return None
        result = selector._execute(
            root_id=self.id, limit=1, timeout=timeout or 0, strict=strict)
        return result[0] if result else None

    def copy(self):
        if not self._native_ready():
            return False
        return _ok(client.send_cmd({"action": "copy", "node_id": self.id}))

    def cut(self):
        if not self._native_ready():
            return False
        return _ok(client.send_cmd({"action": "cut", "node_id": self.id}))

    def selectAll(self):
        if not self._native_ready():
            return False
        return _ok(client.send_cmd({"action": "select_all", "node_id": self.id}))

    def setSelection(self, start, end):
        if not self._native_ready():
            return False
        return _ok(client.send_cmd({"action": "set_selection", "node_id": self.id,
                                    "start": int(start), "end": int(end)}))

    def parent(self, strict=False):
        self._require_native()
        if self._released or not self.id:
            if strict:
                raise NodeUnavailableError("NODE_EXPIRED")
            return None
        res = client.send_cmd({"action": "get_parent", "node_id": self.id})
        reason = _server_fail_reason(res)
        if reason is not None:
            if strict:
                raise NodeUnavailableError(reason)
            return None
        node = res.get("node") if isinstance(res, dict) else None
        return UiObject(node.get("id"), node) if isinstance(node, dict) else None

    def children(self, strict=False):
        self._require_native()
        if self._released or not self.id:
            if strict:
                raise NodeUnavailableError("NODE_EXPIRED")
            return []
        res = client.send_cmd({"action": "get_children", "node_id": self.id})
        reason = _server_fail_reason(res)
        if reason is not None:
            if strict:
                raise NodeUnavailableError(reason)
            return []
        nodes = res.get("nodes") if isinstance(res, dict) else None
        return [UiObject(n.get("id"), n) for n in (nodes or []) if isinstance(n, dict)]

    def __repr__(self):
        return "<UiObject id=%r text=%r desc=%r>" % (self.id, self.text(), self.desc())


class UiSelector:
    """Chainable accessibility query builder."""

    def __init__(self):
        self._query = {}
        self._snapshot = False
        self._snapshot_fields = None
        self._frozen = None

    def _bind_frozen(self, nodes):
        """Bind this selector to a frozen snapshot node list (no IPC)."""
        self._frozen = tuple(nodes)
        self._snapshot = True
        return self

    def text(self, val): self._query["text"] = val; return self
    def textContains(self, val): self._query["text_contains"] = val; return self
    def textMatches(self, val): self._query["text_matches"] = val; return self
    def textStartsWith(self, val): self._query["text_starts_with"] = val; return self
    def textEndsWith(self, val): self._query["text_ends_with"] = val; return self

    def desc(self, val): self._query["desc"] = val; return self
    def descContains(self, val): self._query["desc_contains"] = val; return self
    def descMatches(self, val): self._query["desc_matches"] = val; return self

    def id(self, val): self._query["id"] = val; return self
    def className(self, val): self._query["class_name"] = val; return self
    def classContains(self, val): self._query["class_contains"] = val; return self
    def packageName(self, val): self._query["package_name"] = val; return self

    def clickable(self, val=True): self._query["clickable"] = val; return self
    def longClickable(self, val=True): self._query["long_clickable"] = val; return self
    def scrollable(self, val=True): self._query["scrollable"] = val; return self
    def checkable(self, val=True): self._query["checkable"] = val; return self
    def checked(self, val=True): self._query["checked"] = val; return self
    def focusable(self, val=True): self._query["focusable"] = val; return self
    def focused(self, val=True): self._query["focused"] = val; return self
    def editable(self, val=True): self._query["editable"] = val; return self
    def enabled(self, val=True): self._query["enabled"] = val; return self
    def selected(self, val=True): self._query["selected"] = val; return self

    def depth(self, val): self._query["depth"] = int(val); return self
    def index(self, val): self._query["index"] = int(val); return self
    def visibleToUser(self, val=True): self._query["visible_to_user"] = bool(val); return self

    def bounds(self, left, top, right, bottom):
        """节点中心落在该矩形内（query 下发 center_in，旧服务端无能力时 Python 兜底）。"""
        self._bounds = (int(left), int(top), int(right), int(bottom))
        self._query["center_in"] = list(self._bounds)
        return self

    def filter(self, predicate):
        """自定义过滤函数，作用于每个匹配节点；异常视为不匹配。"""
        self._filter = predicate
        return self

    def snapshot(self, flag=True, fields=None):
        """查询返回属性快照对象（id=None）；fields 仅在 snapshot=True 时作服务端字段投影。"""
        self._snapshot = bool(flag)
        if fields is not None:
            self._snapshot_fields = [fields] if isinstance(fields, str) else list(fields)
        else:
            self._snapshot_fields = None
        return self

    def _supports(self, feature, timeout=None):
        try:
            fn = getattr(client, "supports", None)
            if fn is None:
                return False
            if timeout is None:
                return bool(fn(feature))
            try:
                return bool(fn(feature, timeout=timeout))
            except TypeError:
                return bool(fn(feature))
        except Exception:
            return False

    def _wrap(self, node, snapshot):
        if snapshot:
            info = dict(node)
            info.pop("id", None)
            fields = getattr(self, "_snapshot_fields", None)
            if fields:
                # 新服务端已按 fields 投影；旧服务端忽略 fields 时在客户端补投影。
                allowed = set(fields)
                info = {k: v for k, v in info.items() if k in allowed}
            return UiObject(None, info)
        return UiObject(node.get("id"), node)

    def _filter_nodes(self, nodes, limit, filter_fn, bounds_rect, snapshot,
                      deadline=None):
        out = []
        for node in nodes or []:
            if deadline is not None and deadline - time.monotonic() <= 0:
                return []
            if not isinstance(node, dict):
                continue
            if bounds_rect is not None and not _center_in_rect(node, bounds_rect):
                continue
            obj = self._wrap(node, snapshot)
            if filter_fn is not None:
                try:
                    if not filter_fn(obj):
                        continue
                except Exception:
                    continue
                # filter 回调无法被强制中断；返回后立即复核预算。
                if deadline is not None and deadline - time.monotonic() <= 0:
                    return []
            out.append(obj)
            if limit > 0 and len(out) >= limit:
                break
        return out

    def _find_cmd(self, root_id, query, limit, snapshot):
        if root_id:
            cmd = {"action": "find_children_nodes", "node_id": root_id,
                   "query": query, "limit": limit}
        else:
            cmd = {"action": "find_nodes", "query": query, "limit": limit}
        if snapshot:
            cmd["snapshot"] = True
            fields = getattr(self, "_snapshot_fields", None)
            if fields is not None:
                cmd["fields"] = list(fields)
        return cmd

    def _wait_for_query_nodes(self, query, deadline):
        """服务端等待首个匹配节点；返回列表，None 表示应降级为轮询。"""
        while True:
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                return []
            wait_ms = max(1, int(remaining * 1000))
            conn = acquire_isolated_client()
            healthy = False
            res = None
            try:
                try:
                    res = conn.send_cmd(
                        {"action": "wait_for_query", "query": query, "timeout": wait_ms},
                        # 客户端 socket 超时略大于服务端等待预算，确保服务端先写出
                        # timeout 响应并结算任务（否则 active_waits 可能与客户端返回竞态）。
                        timeout=remaining + 0.2)
                    healthy = True
                except TimeoutError:
                    healthy = False
                    res = None
                except (ConnectionError, OSError):
                    healthy = False
                    return None
            finally:
                release_isolated_client(conn, healthy)
            if res is not None:
                if not isinstance(res, dict):
                    return None
                if res.get("status") == "ok":
                    node = res.get("node")
                    if isinstance(node, dict):
                        return [self._wrap(node, False)]
                    return []
                if res.get("status") == "timeout":
                    remaining = deadline - time.monotonic()
                    if remaining <= 0:
                        return []
                    time.sleep(min(0.02, remaining))
                    continue
                # 旧服务端不认识 wait_for_query 等：交给轮询兼容。
                return None
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                return []
            time.sleep(min(0.02, remaining))

    def _poll_nodes(self, root_id, query, poll_limit, limit, filter_fn,
                    bounds_rect, snapshot, deadline, strict=False):
        conn = None
        healthy = True
        try:
            conn = acquire_isolated_client()
            while True:
                remaining = deadline - time.monotonic()
                if remaining <= 0:
                    return []
                cmd = self._find_cmd(root_id, query, poll_limit, snapshot)
                healthy = False
                try:
                    res = conn.send_cmd(cmd, timeout=remaining)
                    healthy = True
                except (TimeoutError, ConnectionError, OSError):
                    healthy = False
                    release_isolated_client(conn, False)
                    conn = None
                    remaining = deadline - time.monotonic()
                    if remaining <= 0:
                        return []
                    time.sleep(min(0.02, remaining))
                    conn = acquire_isolated_client()
                    continue
                reason = _server_fail_reason(res)
                if reason is not None:
                    if strict:
                        raise NodeUnavailableError(reason)
                    return []
                nodes = res.get("nodes") if isinstance(res, dict) else None
                if nodes:
                    matches = self._filter_nodes(
                        nodes, limit, filter_fn, bounds_rect, snapshot, deadline=deadline)
                    if matches:
                        # filter 回调不可中断；若返回时预算已耗尽，按超时处理而不返回结果。
                        if deadline - time.monotonic() <= 0:
                            return []
                        return matches
                # filter 回调无法被强制中断；只能在其返回后按剩余预算决定是否继续。
                remaining = deadline - time.monotonic()
                if remaining <= 0:
                    return []
                time.sleep(min(0.08, remaining))
        finally:
            if conn is not None:
                release_isolated_client(conn, healthy)

    def _paged_filtered(self, root_id, query, limit, filter_fn, bounds_rect,
                        snapshot, deadline, strict=False):
        """带 Python filter 的候选分页查询（服务端支持 pagination 时使用）。"""
        conn = None
        healthy = True
        try:
            conn = acquire_isolated_client()
            page_size = 64
            offset = 0
            while True:
                sock_timeout = None
                if deadline is not None:
                    remaining = deadline - time.monotonic()
                    if remaining <= 0:
                        return []
                    sock_timeout = remaining
                cmd = self._find_cmd(root_id, query, page_size, snapshot)
                cmd["offset"] = offset
                healthy = False
                try:
                    res = conn.send_cmd(cmd, timeout=sock_timeout)
                    healthy = True
                except (TimeoutError, ConnectionError, OSError):
                    healthy = False
                    release_isolated_client(conn, False)
                    conn = None
                    if deadline is None:
                        raise
                    remaining = deadline - time.monotonic()
                    if remaining <= 0:
                        return []
                    time.sleep(min(0.02, remaining))
                    conn = acquire_isolated_client()
                    continue
                reason = _server_fail_reason(res)
                if reason is not None:
                    if strict:
                        raise NodeUnavailableError(reason)
                    return []
                nodes = res.get("nodes") if isinstance(res, dict) else None
                if not isinstance(nodes, list):
                    nodes = []
                matches = self._filter_nodes(
                    nodes, limit, filter_fn, bounds_rect, snapshot, deadline=deadline)
                if deadline is not None and deadline - time.monotonic() <= 0:
                    return []
                if matches:
                    return matches
                if len(nodes) < page_size:
                    # 短页表示本轮候选结束：超时轮询稍后从 offset=0 重来。
                    if deadline is None:
                        return []
                    remaining = deadline - time.monotonic()
                    if remaining <= 0:
                        return []
                    time.sleep(min(0.08, remaining))
                    offset = 0
                    page_size = 64
                    continue
                offset += len(nodes)
                page_size = min(page_size * 2, 1024)
        finally:
            if conn is not None:
                release_isolated_client(conn, healthy)

    def _execute_frozen(self, frozen, limit):
        criteria = _prepare_frozen_query(self._query)
        if criteria is None:
            return []
        filter_fn = getattr(self, "_filter", None)
        bounds = getattr(self, "_bounds", None)
        out = []
        for node in frozen:
            if not isinstance(node, dict):
                continue
            if not _frozen_node_matches(node, criteria):
                continue
            if bounds is not None and not _center_in_rect(node, bounds):
                continue
            obj = self._wrap(node, True)
            if filter_fn is not None:
                try:
                    if not filter_fn(obj):
                        continue
                except Exception:
                    continue
            out.append(obj)
            if limit > 0 and len(out) >= limit:
                break
        return out

    def _execute(self, root_id=None, limit=0, timeout=0, strict=False):
        """统一查询执行器：query 下发、快照、能力兜底、后置过滤与超时预算。"""
        _record_query()
        frozen = getattr(self, "_frozen", None)
        if frozen is not None:
            # 冻结快照页：纯 Python 本地匹配，立即返回，不等待也不发 IPC。
            return self._execute_frozen(frozen, limit)
        deadline = None
        if timeout and timeout > 0:
            deadline = time.monotonic() + timeout / 1000.0
        filter_fn = getattr(self, "_filter", None)
        bounds = getattr(self, "_bounds", None)
        snapshot = bool(getattr(self, "_snapshot", False))
        # 仅在需要决定 bounds 是否可下推时探测能力，避免无 bounds 查询多一次 IPC。
        center_in = False
        if bounds is not None:
            probe_timeout = 1.5
            if deadline is not None:
                remaining = deadline - time.monotonic()
                if remaining <= 0:
                    return []
                probe_timeout = min(1.5, max(0.05, remaining))
            center_in = self._supports("center_in", timeout=probe_timeout)
            if deadline is not None and deadline - time.monotonic() <= 0:
                return []
        bounds_rect = bounds if (bounds is not None and not center_in) else None
        has_python_post = filter_fn is not None or bounds_rect is not None
        pagination = False
        if filter_fn is not None and limit > 0:
            if deadline is not None:
                remaining = deadline - time.monotonic()
                if remaining <= 0:
                    return []
                probe_timeout = min(1.5, max(0.05, remaining))
                pagination = self._supports("pagination", timeout=probe_timeout)
                if deadline - time.monotonic() <= 0:
                    return []
            else:
                pagination = self._supports("pagination")
        query = dict(self._query)

        if pagination and filter_fn is not None and limit > 0:
            return self._paged_filtered(
                root_id, query, limit, filter_fn, bounds_rect, snapshot, deadline,
                strict=strict)

        if deadline is not None:
            # 有 _filter / Python bounds 兜底 / snapshot / 子树查询时走轮询；
            # 否则优先服务端 wait_for_query（含 bounds 已可下推的情形）。
            use_wait = (filter_fn is None and not snapshot and not root_id
                        and (bounds is None or center_in))
            if use_wait:
                result = self._wait_for_query_nodes(query, deadline)
                if result is not None:
                    return result
                # wait_for_query 不可用/报错：在剩余预算内降级轮询。
            poll_limit = limit if (not has_python_post and limit > 0) else 0
            return self._poll_nodes(root_id, query, poll_limit, limit, filter_fn,
                                    bounds_rect, snapshot, deadline, strict=strict)

        has_filter_or_bounds = has_python_post
        server_limit = limit if (not has_filter_or_bounds and limit > 0) else 0
        cmd = self._find_cmd(root_id, query, server_limit, snapshot)
        res = client.send_cmd(cmd)
        reason = _server_fail_reason(res)
        if reason is not None:
            if strict:
                raise NodeUnavailableError(reason)
            return []
        nodes = res.get("nodes") if isinstance(res, dict) else None
        if not has_filter_or_bounds:
            nodes = nodes or []
            if limit > 0:
                nodes = nodes[:limit]
            if snapshot:
                return [self._wrap(n, True) for n in nodes if isinstance(n, dict)]
            return [UiObject(n.get("id"), n) for n in nodes if isinstance(n, dict)]
        return self._filter_nodes(nodes or [], limit, filter_fn, bounds_rect, snapshot)

    def findOnce(self):
        return self.findOne()

    def findOne(self, timeout=0):
        result = self._execute(limit=1, timeout=timeout if timeout and timeout > 0 else 0)
        return result[0] if result else None

    def find(self):
        return self._execute(limit=0, timeout=0)

    def exists(self):
        return self.findOne() is not None

    def waitFor(self, timeout=5000):
        return self.findOne(timeout=timeout)

    def untilFind(self, timeout=5000):
        if self.findOne(timeout=timeout) is None:
            return []
        return self.find()


class SnapshotPage:
    """Context manager: capture the full page snapshot once and query it locally."""

    def __init__(self, fields=None):
        if fields is not None:
            self._fields = [fields] if isinstance(fields, str) else list(fields)
        else:
            self._fields = None
        self._nodes = None

    def __enter__(self):
        nodes = UiSelector().classContains("").snapshot(
            True, fields=self._fields).find()
        self._nodes = tuple(dict(o.info) for o in nodes if isinstance(o, UiObject))
        return self

    def __exit__(self, exc_type, exc, tb):
        self._nodes = None
        return False

    def __getattr__(self, name):
        if name.startswith("_"):
            raise AttributeError(name)
        nodes = object.__getattribute__(self, "_nodes")
        if nodes is None:
            raise RuntimeError("snapshot page is closed")
        return getattr(UiSelector()._bind_frozen(nodes), name)
