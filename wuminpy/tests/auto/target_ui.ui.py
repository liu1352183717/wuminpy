# -*- coding: utf-8 -*-
"""无障碍测试靶子：固定文字/按钮/输入框，点击写标记文件。"""
from wumin_ui.app import App
from wumin_ui.layouts import VStack
from wumin_ui.widgets import Text, Button, EditText, Switch

MARK = "/sdcard/PYScripts/auto_click_ok.txt"

app = App()


@app
def page():
    def on_click(v):
        open(MARK, "a").write("clicked\n")

    btn = Button("CLICK_ME").on_click(on_click)
    edit = EditText(hint="AUTO_INPUT")
    sw = Switch("开关A", checked=False)
    return VStack(
        Text("AUTO_TARGET").text_size(18),
        Text("副标题行").text_size(13),
        btn,
        edit,
        sw,
        Text("尾部文本"),
    ).fill_width().padding(16)


app.run()
