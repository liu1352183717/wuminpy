"""39 XML 简化布局：参数、资源与 include。"""
from wumin.ui import App, Column, Text, xml as x

app = App(title="39 XML 布局")


@app
def page():
    res = x.ResourceResolver({
        "@string/page_title": "XML 布局示例",
        "@string/desc": "XML 片段由 inflate 解析并转换为原生控件。",
    })
    res.add_layout(
        "header",
        '<Row padding="12dp" spacing="8dp">'
        '<TextView android:text="@string/page_title" android:text_size="20sp"/>'
        '</Row>',
    )
    root = x.inflate(
        '<Column padding="12dp" spacing="8dp">'
        '<include layout="@layout/header"/>'
        '<TextView android:text="@string/desc" android:text_size="14sp"/>'
        '<TextView android:text="XML 里可以直接写控件名称与属性。" android:text_size="14sp"/>'
        '<Button android:text="XML Button"/>'
        '</Column>',
        resources=res,
    )
    return Column(
        Text("XML inflate", text_size="@title", text_color="@on_surface"),
        root,
        padding="0dp",
        spacing="0dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
