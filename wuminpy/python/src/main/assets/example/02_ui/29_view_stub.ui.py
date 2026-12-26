"""29 ViewStub：延迟构建昂贵内容。"""
from wumin.ui import App, Button, Card, Column, State, Text, ViewStub

app = App(title="29 ViewStub")


@app
def page():
    status = State("尚未加载")

    def make_content():
        return Card(
            Column(
                Text("按需构建的内容区", text_size="@title", text_color="@on_primary"),
                Text("只有调用 inflate() 才会创建子视图。", text_color="@on_primary"),
                Button("内部按钮", on_click=lambda: status.set("内部按钮被点击")),
                spacing="6dp",
            ),
            padding="@card_padding", background="@primary", radius="@radius",
            width="match_parent",
        )

    stub = ViewStub(builder=make_content, width="match_parent", height="wrap_content",
                    margin="0dp 12dp 0dp 0dp")

    def load():
        stub.inflate()
        status.set("ViewStub 已 inflate")

    return Column(
        Text("延迟加载", text_size="@title", text_color="@on_surface"),
        Button("inflate 内容", on_click=load),
        Text(status, text_color="@on_surface_variant"),
        stub,
        padding="@page_padding",
        spacing="12dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
