# -*- coding: utf-8 -*-
"""无障碍测试靶子：固定文字/按钮/输入框，点击写标记文件。"""
from wumin.ui.app import App
from wumin.ui.layouts import VStack
from wumin.ui.widgets import Text, Button, EditText, Switch

MARK = "/sdcard/PYScripts/auto_click_ok.txt"
JSON_TEXT = 'JSON"引号\\反斜杠\n换行\t制表😀'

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
        # 含正则特殊字符的字面量文本：验证 startsWith/endsWith 不再按正则解释
        Text("REGEX.A+B[测试]").text_size(13),
        # 含 JSON 特殊字符的字面量文本：验证精确匹配与 raw JSON 序列化转义往返
        Text(JSON_TEXT).text_size(13),
    ).fill_width().padding(16)


app.run()
