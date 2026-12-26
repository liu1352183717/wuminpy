"""38 页面转场：Fade / Slide / SharedElement。"""
from wumin.ui import (
    App, Button, Column, FadeTransition, Page, Router, Scaffold,
    SharedElementTransition, SlideTransition, Text,
)


def home_page(params):
    return Page(
        Scaffold(
            title="转场首页",
            content=Column(
                Text("选择一种转场方式", text_size="@title", text_color="@on_surface"),
                Button(
                    "向右滑入",
                    on_click=lambda: app.router.push("/second", {"mode": "slide"},
                                                   transition=SlideTransition("right")),
                ),
                Button("淡入淡出", on_click=lambda: app.router.push("/second", {"mode": "fade"},
                                                       transition=FadeTransition())),
                Button(
                    "共享元素",
                    key="hero_btn",
                    on_click=lambda: app.router.push(
                        "/second",
                        {"mode": "shared"},
                        transition=SharedElementTransition(source="hero_btn", target="hero_target"),
                    ),
                ),
                padding="@page_padding", spacing="12dp", width="match_parent",
            ),
        ),
        width="match_parent", height="match_parent", background="@surface",
    )


def second_page(params):
    mode = params.get("mode", "unknown")
    return Page(
        Scaffold(
            title="第二页",
            content=Column(
                Text("来源转场：%s" % mode, text_size="@title", text_color="@on_surface"),
                Button("共享元素目标", key="hero_target"),
                Button("返回", on_click=lambda: app.router.back()),
                padding="@page_padding", spacing="12dp", width="match_parent",
            ),
        ),
        width="match_parent", height="match_parent", background="@surface",
    )


router = Router({"/": home_page, "/second": second_page}, initial="/", transition=FadeTransition())
app = App(router, title="38 页面转场")
app.run()
