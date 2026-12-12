# -*- coding: utf-8 -*-
"""配方：列表批量点开再返回（先把 DRY_RUN 跑一遍看条目对不对）。

很多列表的「行容器」才是 clickable，文字节点的 isClickable 是 False，
所以这里沿 parent 向上找可点击祖先，找不到就按坐标点。
"""
import re
import time

import wumin_auto as auto

DRY_RUN = True
MAX_ITEMS = 5
SKIP_TEXT = ("对话列表", "新对话", "智能体团队", "查看改动", "生成中")
SKIP_PATTERN = re.compile(r"^\d{4}-\d{2}-\d{2}|^\d+(\.\d+)?\s*[KMG]?B$")
MAX_DEPTH = 6


def clickable_for(node):
    """沿父链找可点击容器，找不到返回 None。"""
    cur = node
    for _ in range(MAX_DEPTH):
        try:
            if cur.isClickable():
                return cur
            cur = cur.parent()
        except Exception:
            return None
        if cur is None:
            return None
    return None


def _row_key(node, text):
    """同一行里重复出现的文字（标题/副标题）只算一条。"""
    try:
        top = node.bounds().get("top", 0)
    except Exception:
        top = 0
    return (text, top // 80)


def _list_text_nodes():
    """优先只在滚动容器里取文字，避免把标题栏/底栏算成列表项。"""
    nodes = []
    for scroll in auto.scrollable(True).find():
        try:
            nodes.extend(scroll.find(auto.textContains("")))
        except Exception:
            pass
    return nodes or auto.allNodes()


def list_items():
    """返回 [(文字, 可点容器或 None, 文字节点)]。"""
    items = []
    seen = set()
    for node in _list_text_nodes():
        text = (node.text() or "").strip()
        if not text or text in SKIP_TEXT or SKIP_PATTERN.match(text):
            continue
        if text.startswith("/") or len(text) > 40 or not node.isVisibleToUser():
            continue
        key = _row_key(node, text)
        if key in seen:
            continue
        seen.add(key)
        items.append((text, clickable_for(node), node))
    return items


def click_item(item):
    text, container, node = item
    if container is not None:
        container.click()
        return True
    cx, cy = node.center()
    auto.click(cx, cy)
    return True


def run():
    items = list_items()
    print("候选条目:", len(items))
    for i, (text, container, _) in enumerate(items[:MAX_ITEMS], 1):
        kind = "容器" if container is not None else "坐标"
        print("  %d. [%s] %s" % (i, kind, text))
    if DRY_RUN:
        print("DRY_RUN=True，未执行点击")
        return 0
    done = 0
    for item in items[:MAX_ITEMS]:
        if not click_item(item):
            continue
        done += 1
        time.sleep(1.2)
        auto.back()
        time.sleep(0.8)
        print("已处理:", item[0])
    return done


def main():
    auto.require_service()
    print("处理数量:", run())


if __name__ == "__main__":
    main()
