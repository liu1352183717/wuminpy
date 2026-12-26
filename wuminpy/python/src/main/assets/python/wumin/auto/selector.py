from .client import client


class UiObject:
    """A node from the Android accessibility tree."""

    def __init__(self, node_id, info=None):
        self.id = node_id
        self.info = info or {}

    def click(self, delay_after=0):
        """点击节点。节点本身不可点击时，退化为点它的中心坐标。

        很多页面的文字是 TextView，本身不可点击（点击由父容器处理），
        只发 ACTION_CLICK 会静默失败，这里补一条手势兜底。
        """
        res = client.send_cmd({"action": "click_by_id", "node_id": self.id})
        ok = res.get("status") == "ok"
        if not ok and not self.isClickable():
            center = self.center()
            if center:
                from .core import click as click_at
                click_at(center[0], center[1])
                ok = True
        client.delay(delay_after)
        return ok

    def center(self):
        """节点中心坐标，取不到返回 None。"""
        b = self.info.get("bounds") or {}
        try:
            return ((int(b["left"]) + int(b["right"])) // 2,
                    (int(b["top"]) + int(b["bottom"])) // 2)
        except Exception:
            return None

    def longClick(self, delay_after=0):
        res = client.send_cmd({"action": "long_click_by_id", "node_id": self.id})
        ok = res.get("status") == "ok"
        if not ok:
            center = self.center()
            if center:
                from .core import longClick as long_click_at
                long_click_at(center[0], center[1])
                ok = True
        client.delay(delay_after)
        return ok

    def scrollForward(self):
        res = client.send_cmd({"action": "scroll_forward", "node_id": self.id})
        return res.get("status") == "ok"

    def scrollBackward(self):
        res = client.send_cmd({"action": "scroll_backward", "node_id": self.id})
        return res.get("status") == "ok"

    def setText(self, text):
        res = client.send_cmd({"action": "set_text", "node_id": self.id, "text": str(text)})
        return res.get("status") == "ok"

    def paste(self):
        res = client.send_cmd({"action": "paste", "node_id": self.id})
        return res.get("status") == "ok"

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
    def isVisibleToUser(self): return self.info.get("visible_to_user", True)

    def child(self, i):
        nodes = self.children()
        return nodes[i] if 0 <= i < len(nodes) else None

    def find(self, selector):
        """在当前节点子树里查找（AutoJS 的 node.find(selector)）。"""
        res = client.send_cmd({"action": "find_children_nodes", "node_id": self.id,
                               "query": selector._query, "limit": 0})
        return [UiObject(n["id"], n) for n in res.get("nodes", [])]

    def findOne(self, selector):
        res = client.send_cmd({"action": "find_children_nodes", "node_id": self.id,
                               "query": selector._query, "limit": 1})
        nodes = res.get("nodes", [])
        return UiObject(nodes[0]["id"], nodes[0]) if nodes else None

    def copy(self): return client.send_cmd({"action": "copy", "node_id": self.id}).get("status") == "ok"
    def cut(self): return client.send_cmd({"action": "cut", "node_id": self.id}).get("status") == "ok"
    def selectAll(self): return client.send_cmd({"action": "select_all", "node_id": self.id}).get("status") == "ok"
    def setSelection(self, start, end):
        return client.send_cmd({"action": "set_selection", "node_id": self.id,
                                "start": int(start), "end": int(end)}).get("status") == "ok"

    def parent(self):
        res = client.send_cmd({"action": "get_parent", "node_id": self.id})
        node = res.get("node")
        return UiObject(node["id"], node) if node else None

    def children(self):
        res = client.send_cmd({"action": "get_children", "node_id": self.id})
        return [UiObject(n["id"], n) for n in res.get("nodes", [])]

    def __repr__(self):
        return "<UiObject id=%r text=%r desc=%r>" % (self.id, self.text(), self.desc())


class UiSelector:
    """Chainable accessibility query builder."""

    def __init__(self):
        self._query = {}

    def text(self, val): self._query["text"] = val; return self
    def textContains(self, val): self._query["text_contains"] = val; return self
    def textMatches(self, val): self._query["text_matches"] = val; return self
    def textStartsWith(self, val): self._query["text_matches"] = "^" + val; return self
    def textEndsWith(self, val): self._query["text_matches"] = val + "$"; return self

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
        """节点中心落在该矩形内（区域筛选，Python 侧过滤）。"""
        self._bounds = (int(left), int(top), int(right), int(bottom))
        return self

    def filter(self, predicate):
        """自定义过滤函数，作用于每个匹配节点。"""
        self._filter = predicate
        return self

    def findOnce(self):
        return self.findOne()

    def findOne(self, timeout=0):
        if timeout > 0:
            res = client.send_cmd({"action": "wait_for_query", "query": self._query, "timeout": timeout})
            node = res.get("node") if res.get("status") == "ok" else None
            return UiObject(node["id"], node) if node else None

        res = client.send_cmd({"action": "find_nodes", "query": self._query, "limit": 0})
        nodes = self._post_filter(res.get("nodes", []))
        return UiObject(nodes[0]["id"], nodes[0]) if nodes else None

    def find(self):
        res = client.send_cmd({"action": "find_nodes", "query": self._query, "limit": 0})
        return [UiObject(n["id"], n) for n in self._post_filter(res.get("nodes", []))]

    def _post_filter(self, nodes):
        b = getattr(self, "_bounds", None)
        f = getattr(self, "_filter", None)
        out = []
        for n in nodes:
            if b is not None:
                bounds = n.get("bounds") or {}
                try:
                    cx = (int(bounds["left"]) + int(bounds["right"])) // 2
                    cy = (int(bounds["top"]) + int(bounds["bottom"])) // 2
                except Exception:
                    continue
                if not (b[0] <= cx <= b[2] and b[1] <= cy <= b[3]):
                    continue
            if f is not None:
                try:
                    if not f(UiObject(n["id"], n)):
                        continue
                except Exception:
                    continue
            out.append(n)
        return out

    def exists(self):
        return self.findOne() is not None

    def waitFor(self, timeout=5000):
        return self.findOne(timeout=timeout)

    def untilFind(self, timeout=5000):
        if self.findOne(timeout=timeout) is None:
            return []
        return self.find()
