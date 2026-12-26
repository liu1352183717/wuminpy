"""11 输入框：单行、密码、多行与实时同步 State。"""
from wumin.ui import App, Card, Column, Input, PasswordInput, State, Text

app = App(title="11 输入框")


@app
def page():
    name = State("")
    secret = State("")
    note = State("")

    return Column(
        Text("输入框", text_size="@title", text_color="@on_surface"),
        Input(lambda: name.get(), hint="你的名字",
              on_text_change=lambda t: name.set(t), width="match_parent"),
        PasswordInput(lambda: secret.get(), hint="密码",
                      on_text_change=lambda t: secret.set(t), width="match_parent"),
        Input(lambda: note.get(), hint="备注（多行）", input_type="multiline",
              on_text_change=lambda t: note.set(t), width="match_parent"),
        Card(
            Column(
                Text(lambda: "名字：%s" % (name.get() or "（空）"), text_color="@on_surface"),
                Text(lambda: "密码长度：%d" % len(secret.get()), text_color="@on_surface_variant"),
                Text(lambda: "备注长度：%d" % len(note.get()), text_color="@on_surface_variant"),
                spacing="4dp",
            ),
            padding="@card_padding", background="@surface_container", radius="@radius",
            width="match_parent",
        ),
        padding="@page_padding",
        spacing="12dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
