"""01 最小示例：声明式页面、Text 与 Style token。"""
from wumin.ui import App, Column, Spacer, Text

app = App(title="01 Hello World")


@app
def page():
    return Column(
        Spacer(height="24dp"),
        Text("Hello, Wumin UI!", text_size="@headline", text_color="@on_surface"),
        Text("Python 声明式构建原生 Android 界面", text_color="@on_surface_variant"),
        padding="@page_padding",
        spacing="10dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
