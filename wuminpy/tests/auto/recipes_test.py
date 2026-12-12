# -*- coding: utf-8 -*-
"""自动化配方合集冒烟测试：逐个导入并跑安全路径。"""
import importlib.util
import io
import json
import os
import sys
import time
import traceback

BASE = "/sdcard/PYScripts/示例/08_recipes"
res = {}


def load(name):
    path = os.path.join(BASE, name)
    spec = importlib.util.spec_from_file_location("recipe_" + name.replace(".", "_"), path)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def run(name, func):
    try:
        res[name] = {"ok": True, "value": func()}
    except Exception as exc:  # noqa: BLE001
        res[name] = {"ok": False, "error": repr(exc), "tb": traceback.format_exc()[-800:]}


def t10():
    import wumin_auto as auto
    mod = load("10_wait_then_click.py")
    node = mod.wait_text("智能体团队", timeout=3)
    return {"found": node is not None}


def t11():
    mod = load("11_form_autofill.py")
    mod.VALUES = ["A", "B", "C"]
    return {"filled": mod.fill(mod.VALUES, dry_run=True),
            "editables": len(mod.editable_nodes())}


def t12():
    mod = load("12_safe_click.py")
    return {
        "allow_dsh": mod.check("确定", package="com.wumin.wuminpy")[0],
        "block_pkg": mod.check("确定", package="com.tencent.mm")[0],
        "block_word": mod.check("删除全部", package="com.wumin.wuminpy")[0],
    }


def t13():
    mod = load("13_list_batch_click.py")
    items = mod.list_items()
    return {"candidates": len(items),
            "titles": [t[:12] for t, _, _ in items[:5]]}


def t14():
    mod = load("14_ocr_scan.py")
    buf = io.StringIO()
    old = sys.stdout
    sys.stdout = buf
    try:
        result = mod.scan()
    finally:
        sys.stdout = old
    return {"ocr_items": result.get("count"),
            "sample": buf.getvalue().splitlines()[:3]}


def t15():
    mod = load("15_floaty_console.py")
    import wumin_ui.floaty as floaty
    mod.start()
    time.sleep(1.5)
    mod.stop()
    win = floaty.panel(mod.build, title="任务控制台", x=60, y=300)
    time.sleep(0.8)
    pos = win.position()
    win.close()
    return {"count": mod.state["count"], "pos": pos}


def t16():
    mod = load("16_notification_pipeline.py")
    texts = mod.read_shade()
    return {"shade_texts": len(texts), "hits": len(mod.filter_texts(texts))}


for name, fn in [("10_wait", t10), ("11_form", t11), ("12_safe_click", t12),
                 ("13_batch", t13), ("14_ocr", t14), ("15_floaty", t15),
                 ("16_notification", t16)]:
    run(name, fn)

open("/sdcard/PYScripts/recipes_test.json", "w").write(
    json.dumps(res, ensure_ascii=False, indent=1))
