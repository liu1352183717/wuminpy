# -*- coding: utf-8 -*-
"""配方：表单按顺序自动填写。"""
import time

import wumin_auto as auto

# 按界面中输入框从上到下的顺序填写
VALUES = ["张三", "13800138000", "北京市朝阳区"]
VERIFY_PACKAGE = ""      # 留空不校验包名，如 "com.example.app"
DRY_RUN = True


def editable_nodes():
    return [n for n in auto.editable(True).find() if n.isVisibleToUser()]


def fill(values, dry_run=DRY_RUN):
    if VERIFY_PACKAGE and auto.currentPackage() != VERIFY_PACKAGE:
        print("前台包名不匹配:", auto.currentPackage())
        return 0
    nodes = editable_nodes()
    print("输入框数量:", len(nodes), "待填:", len(values))
    filled = 0
    for node, value in zip(nodes[:len(values)], values):
        if dry_run:
            print("[DRY] 第%d个 -> %r" % (filled + 1, value))
        else:
            node.click()
            time.sleep(0.2)
            node.setText(value)
            time.sleep(0.2)
        filled += 1
    return filled


def main():
    auto.require_service()
    print("填写数量:", fill(VALUES))
    print("提示：确认无误后把 DRY_RUN 改成 False")


if __name__ == "__main__":
    main()
