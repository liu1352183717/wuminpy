# -*- coding: utf-8 -*-
"""配方：安全点击——包名白名单 + 危险词黑名单 + 点击前二次确认。"""
import time

import wumin_auto as auto

ALLOW_PACKAGES = {
    "com.wumin.wuminpy",
    "com.android.settings",
}
BLOCK_WORDS = ("支付", "付款", "转账", "确认购买", "立即购买",
               "删除", "卸载", "清空", "注销")


def check(text, package=None):
    """返回 (是否允许, 原因)。"""
    pkg = package if package is not None else auto.currentPackage()
    if pkg and pkg not in ALLOW_PACKAGES:
        return False, "包名不在白名单: %s" % pkg
    for word in BLOCK_WORDS:
        if word in (text or ""):
            return False, "命中危险词: %s" % word
    return True, "ok"


def safe_click(text, delay=0.5):
    ok, reason = check(text)
    if not ok:
        print("拒绝点击 [%s]: %s" % (text, reason))
        return False
    node = auto.textContains(text).findOne()
    if node is None:
        print("未找到:", text)
        return False
    print("点击 [%s] ->" % text, node.click())
    time.sleep(delay)
    return True


def main():
    auto.require_service()
    print("前台包名:", auto.currentPackage())
    for text in ("确定", "删除全部", "支付"):
        print(text, "->", check(text))
    print("提示：真正点击用 safe_click('文字')")


if __name__ == "__main__":
    main()
