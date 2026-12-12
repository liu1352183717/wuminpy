# -*- coding: utf-8 -*-
"""配方：等文字出现再点（比 sleep 可靠）。"""
import time

import wumin_auto as auto

TARGET = "确定"          # 要等的文字（包含匹配）
TIMEOUT = 8.0            # 最长等待秒数
INTERVAL = 0.2


def wait_text(text, timeout=TIMEOUT, interval=INTERVAL):
    """轮询等待文字出现，返回节点或 None。"""
    end = time.time() + timeout
    while time.time() < end:
        node = auto.textContains(text).findOne()
        if node is not None:
            return node
        time.sleep(interval)
    return None


def main():
    auto.require_service()
    node = wait_text(TARGET)
    if node is None:
        print("等待超时，未找到:", TARGET)
        return False
    print("找到:", node.text(), "bounds=", node.bounds())
    print("已点击:", node.click())
    return True


if __name__ == "__main__":
    main()
