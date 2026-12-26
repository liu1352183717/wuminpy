"""03 悬浮窗计数器：FloatApp + State + app.drag(title)。

普通 .py 直接运行；拖动标题行移动，点 +1/-1/重置 看 State 实时刷新。
"""
import wumin.float as floaty
from wumin.ui import Button, Column, Row, State, Text

count = State(0)

title = Row(
    Text("计数器 · 拖这里", text_size="@title", text_color="@on_surface"),
    padding="12dp",
    background="@surface_container",
    width="match_parent",
)

app = floaty.FloatApp(x=120, y=400)
app.drag(title)


@app
def ui():
    return Column(
        title,
        Text(lambda: "计数：%d" % count.get(), text_size="@headline",
             text_color="@on_surface"),
        Row(
            Button("-1", on_click=lambda: count.set(count.get() - 1)),
            Button("+1", on_click=lambda: count.set(count.get() + 1)),
            Button("重置", on_click=lambda: count.set(0)),
            spacing="8dp",
        ),
        Button("关闭悬浮窗", on_click=floaty.close_all, width="match_parent"),
        padding="16dp",
        spacing="10dp",
        background="@surface",
        width="280dp",
    )


app.run()
