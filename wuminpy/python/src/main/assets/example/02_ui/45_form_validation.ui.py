"""45 表单校验：多个 Input + State 校验与错误提示。"""
from wumin.ui import App, Button, Card, Column, Input, State, Text

app = App(title="45 表单校验")


@app
def page():
    name = State("")
    email = State("")
    age = State("")
    message = State("请填写下面的表单。")

    def submit():
        errors = []
        if not name.get().strip():
            errors.append("姓名不能为空")
        if "@" not in email.get():
            errors.append("邮箱格式不正确")
        if not age.get().isdigit() or not (1 <= int(age.get()) <= 150):
            errors.append("年龄需为 1-150 的整数")
        if errors:
            message.set("；".join(errors))
            return
        message.set("提交成功：%s <%s>，%s 岁" % (name.get(), email.get(), age.get()))

    return Column(
        Text("表单校验", text_size="@title", text_color="@on_surface"),
        Card(
            Column(
                Input(lambda: name.get(), hint="姓名", on_text_change=lambda t: name.set(t), width="match_parent"),
                Input(lambda: email.get(), hint="邮箱", input_type="email",
                      on_text_change=lambda t: email.set(t), width="match_parent"),
                Input(lambda: age.get(), hint="年龄", input_type="number",
                      on_text_change=lambda t: age.set(t), width="match_parent"),
                spacing="8dp",
            ),
            padding="@card_padding", background="@surface_container", radius="@radius",
            width="match_parent",
        ),
        Button("提交", on_click=submit),
        Text(message, text_color="@on_surface_variant"),
        padding="@page_padding", spacing="12dp", width="match_parent",
        height="match_parent", background="@surface",
    )


app.run()
