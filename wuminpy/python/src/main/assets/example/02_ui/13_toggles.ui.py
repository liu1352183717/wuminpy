"""13 开关与选择：Switch / CheckBox / RadioGroup / Chip。"""
from wumin.ui import (
    App, Card, CheckBox, Chip, Column, RadioButton, RadioGroup, Row, State, Switch, Text,
)

app = App(title="13 开关与选择")


@app
def page():
    wifi = State(True)
    notify = State(False)
    mode = State(0)
    tags = [State(False) for _ in range(3)]

    return Column(
        Text("开关与选择", text_size="@title", text_color="@on_surface"),
        Row(
            Switch(checked=wifi, on_checked_change=lambda v: wifi.set(bool(v))),
            Text("WLAN", text_color="@on_surface"),
            spacing="10dp",
        ),
        Row(
            CheckBox(checked=notify, on_checked_change=lambda v: notify.set(bool(v))),
            Text("通知提醒", text_color="@on_surface"),
            spacing="10dp",
        ),
        Text("单选模式", text_size="@subtitle", text_color="@on_surface"),
        RadioGroup(
            RadioButton("省电"),
            RadioButton("均衡"),
            RadioButton("性能"),
            checked_index=mode,
            on_change=lambda i: mode.set(int(i)),
        ),
        Text("多选标签", text_size="@subtitle", text_color="@on_surface"),
        Row(
            Chip("工作", checked=tags[0], on_click=lambda: tags[0].set(not tags[0].get())),
            Chip("生活", checked=tags[1], on_click=lambda: tags[1].set(not tags[1].get())),
            Chip("学习", checked=tags[2], on_click=lambda: tags[2].set(not tags[2].get())),
            spacing="8dp",
        ),
        Card(
            Text(
                lambda: "WLAN=%s  提醒=%s  模式=%d  标签=%s" % (
                    wifi.get(), notify.get(), mode.get(),
                    ",".join(t for t, s in zip(("工作", "生活", "学习"), tags) if s.get()) or "无",
                ),
                text_color="@on_surface_variant",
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
