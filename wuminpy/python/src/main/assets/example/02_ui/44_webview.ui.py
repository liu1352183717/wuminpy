"""44 WebView：加载 data URL 与外部网页。"""
from urllib.parse import quote
from wumin.ui import App, Button, Column, State, Text, WebView

app = App(title="44 WebView")

HTML = "<html><body style='font-family:sans-serif;padding:24px'>" \
       "<h1 style='color:#6750A4'>Hello WebView</h1>" \
       "<p>这是通过 Python 传入的 HTML 内容。</p></body></html>"


@app
def page():
    url = State("data:text/html;charset=utf-8," + quote(HTML))

    return Column(
        Text(lambda: "URL：%s" % url.get()[:24], text_color="@on_surface_variant"),
        Button("加载 Example.com", on_click=lambda: url.set("https://example.com")),
        Button("恢复本地 HTML", on_click=lambda: url.set("data:text/html;charset=utf-8," + quote(HTML))),
        WebView(url=url, height="0dp", weight=1, width="match_parent"),
        padding="@page_padding",
        spacing="8dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
