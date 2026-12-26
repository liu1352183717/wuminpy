"""25 Scaffold + BottomNav + FAB。"""
from wumin.ui import App, BottomNav, Column, Page, Scaffold, State, Text, fab, toast

app = App(title="25 底部导航")

tab = State(0)


@app.route("/")
def root_page(params):
    def on_tab(index):
        tab.set(index)
        if index == 2:
            toast("打开个人中心")

    def on_fab():
        toast("FAB 点击（当前第 %d 页）" % (tab.get() + 1))

    return Page(
        Scaffold(
            title="底部导航",
            content=Column(
                Text(lambda: "页面 %d：%s" % (tab.get() + 1, ("首页", "发现", "我的")[tab.get()]),
                     text_size="@headline", text_color="@on_surface"),
                Text("BottomNav 切换页面，FAB 触发动作。", text_color="@on_surface_variant"),
                padding="@page_padding", spacing="10dp", width="match_parent",
            ),
            bottom_bar=BottomNav(["首页", "发现", "我的"], selected=tab, on_change=on_tab),
            fab=fab("+", on_click=on_fab),
            width="match_parent", height="match_parent",
        ),
        width="match_parent", height="match_parent", background="@surface",
    )


app.run()
