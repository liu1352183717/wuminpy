"""Scroll container example."""

from wumin_ui import App, Button, Scroll, Text, VStack


app = App()


@app
def page():
    rows = [Text("Line %s" % index).text_size(16).fill_width() for index in range(1, 41)]
    rows.append(Button("Bottom", on_click=lambda _view: print("bottom", flush=True)))

    return Scroll(children=[
        VStack(children=rows).padding(16)
    ]).fill()


app.run()
