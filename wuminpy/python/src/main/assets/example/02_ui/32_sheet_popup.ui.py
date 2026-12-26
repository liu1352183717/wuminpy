"""32 BottomSheet 与 PopupMenu。"""
from wumin.ui import (
    App, Button, Column, Row, State, Text, bottom_sheet, popup_menu,
)

app = App(title="32 底部菜单与弹出菜单")


@app
def page():
    picked = State("未选择")

    def show_sheet():
        bottom_sheet(
            title="选择操作",
            message="请选择一项",
            items=["复制", "分享", "删除"],
            on_item=lambda values: picked.set("sheet：%s (%d)" % (values[1], values[0])),
        )

    anchor_holder = {}

    def make_anchor():
        def show_popup():
            popup_menu(
                anchor_holder["button"],
                ["重命名", "移动", "属性"],
                on_select=lambda index, item: picked.set("popup：%s (%d)" % (item, index)),
            )
        return Button("弹出 PopupMenu", on_click=show_popup)

    anchor_holder["button"] = make_anchor()

    return Column(
        Text("底部菜单与弹出菜单", text_size="@title", text_color="@on_surface"),
        Button("打开 BottomSheet", on_click=show_sheet),
        anchor_holder["button"],
        Text(picked, text_color="@on_surface_variant"),
        padding="@page_padding",
        spacing="12dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
