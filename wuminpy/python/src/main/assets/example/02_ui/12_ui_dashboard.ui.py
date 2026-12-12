"""Dashboard-style UI using reusable sections."""

from wumin import android
from wumin_ui import App, Button, HStack, Text, VStack


app = App()


def label(text, size=14, color=0xFF3C4043):
    return Text(text).text_size(size).text_color(color)


def section(title, value):
    return HStack(children=[
        label(title, 14, 0xFF5F6368),
        label(value, 14, 0xFF202124),
    ]).padding(8)


@app
def page():
    return VStack(children=[
        Text("WuminPy Dashboard").text_size(24).text_color(0xFF202124),
        section("Package", android.package_name()),
        section("SDK", str(android.sdk_int())),
        section("Overlay", str(android.can_draw_overlays())),
        Button("Open app settings", on_click=lambda _view: android.open_app_settings()).fill_width(),
        Button("Open accessibility", on_click=lambda _view: android.open_accessibility_settings()).fill_width(),
        Button("Toast", on_click=lambda _view: android.toast("Dashboard is alive")).fill_width(),
    ]).padding(24).fill()


app.run()
