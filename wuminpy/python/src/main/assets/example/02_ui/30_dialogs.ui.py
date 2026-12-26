"""30 对话框：alert / confirm / prompt / snackbar。"""
from wumin.ui import App, Button, Column, State, Text, confirm, prompt, show_alert, snackbar

app = App(title="30 对话框")


@app
def page():
    result = State("等待操作")

    return Column(
        Text("对话框", text_size="@title", text_color="@on_surface"),
        Text(result, text_color="@on_surface_variant"),
        Button(
            "Alert",
            on_click=lambda: show_alert(
                title="提示", message="这是一个原生 AlertDialog。", positive_text="知道了",
                positive_callback=lambda *_:(result.set("alert 已确认"),),
            ),
        ),
        Button(
            "Confirm",
            on_click=lambda: confirm(
                title="确认删除？", message="该操作不可撤销。", positive_text="删除",
                negative_text="取消",
                on_confirm=lambda *_:(result.set("已确认"),),
                on_cancel=lambda *_:(result.set("已取消"),),
            ),
        ),
        Button(
            "Prompt",
            on_click=lambda: prompt(
                title="输入名字", message="请输入你的昵称", default="Wumin",
                hint="昵称", on_confirm=lambda text:(result.set("输入：%s" % text),),
            ),
        ),
        Button(
            "Snackbar",
            on_click=lambda: snackbar(
                "这是一条 Snackbar", duration="long", action_text="撤销",
                on_action=lambda: result.set("Snackbar 撤销"),
            ),
        ),
        padding="@page_padding",
        spacing="12dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
