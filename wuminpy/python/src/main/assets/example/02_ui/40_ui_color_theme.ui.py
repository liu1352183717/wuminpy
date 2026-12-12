"""Theme tokens kept in one place make a UI easy to restyle."""

from wumin.context import show_toast
from wumin_ui import App, Button, Card, Divider, HStack, Spacer, Text, VStack


COLORS = {
    "ink": "#17324D",
    "muted": "#607181",
    "accent": "#176B87",
    "success": "#197A5B",
    "surface": "#F4F8FA",
}

app = App()


@app
def page():
    def swatch(name, color):
        return HStack(
            Text(name).text_color(COLORS["ink"]).weight(1),
            Text(color).text_color(COLORS["muted"]),
        ).padding(12).background_color(color).fill_width()

    return VStack(
        Text("Color theme").text_size(26).text_color(COLORS["ink"]),
        Text("Keep visual decisions readable and reusable." ).text_color(COLORS["muted"]),
        Spacer(height=16),
        Card(children=[
            swatch("Accent", COLORS["accent"]),
            Spacer(height=8),
            swatch("Success", COLORS["success"]),
            Spacer(height=8),
            swatch("Surface", COLORS["surface"]),
            Divider(color="#22000000"),
            Spacer(height=8),
            Button("Use this theme", on_click=lambda _view: show_toast("Theme selected")),
        ]).padding(16).fill_width(),
    ).padding(20).background_color("#FFFFFF").fill()


app.run()
print("UI_EXAMPLE_40_OK", flush=True)
