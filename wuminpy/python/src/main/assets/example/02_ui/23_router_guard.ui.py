"""23 路由守卫：未登录时拦截跳转。"""
from wumin.ui import App, Button, Column, Page, Scaffold, State, Switch, Row, Text, toast

app = App(title="23 路由守卫")

logged = State(False)


@app.route("/")
def home_page(params):
    return Page(
        Scaffold(
            title="守卫演示",
            content=Column(
                Row(
                    Switch(checked=logged, on_checked_change=lambda v: logged.set(bool(v))),
                    Text("已登录", text_color="@on_surface"),
                    spacing="10dp",
                ),
                Button("进入管理页", on_click=lambda: app.router.push("/admin")),
                Text("关闭“已登录”后点击管理页，会被守卫送到 /login。",
                     text_color="@on_surface_variant"),
                padding="@page_padding", spacing="12dp", width="match_parent",
            ),
        ),
        width="match_parent", height="match_parent", background="@surface",
    )


@app.route("/login")
def login_page(params):
    return Page(
        Scaffold(
            title="登录拦截",
            content=Column(
                Text("需要先登录才能访问管理页。", text_color="@on_surface"),
                Button(
                    "模拟登录成功",
                    on_click=lambda: (logged.set(True), app.router.push("/admin")),
                ),
                Button("返回首页", on_click=lambda: app.router.pop_to("/")),
                padding="@page_padding", spacing="12dp", width="match_parent",
            ),
        ),
        width="match_parent", height="match_parent", background="@surface",
    )


@app.route("/admin")
def admin_page(params):
    return Page(
        Scaffold(
            title="管理页",
            content=Column(
                Text("仅登录后可访问", text_size="@title", text_color="@primary"),
                Button("返回首页", on_click=lambda: app.router.pop_to("/")),
                padding="@page_padding", spacing="12dp", width="match_parent",
            ),
        ),
        width="match_parent", height="match_parent", background="@surface",
    )


app.add_guard(lambda path, params: "/login" if not logged.get() and path == "/admin" else True)
app.run()
