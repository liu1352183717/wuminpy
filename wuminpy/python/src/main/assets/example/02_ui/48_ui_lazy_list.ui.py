"""Large RecyclerView-backed list for lazy item creation and recycling."""

from wumin.context import show_toast
from wumin_ui import App, Button, LazyTextList, State, Text, VStack


app = App()


@app
def page():
    start = State(0)
    items = start.map(lambda first: list(range(first, first + 500)))

    def load_next(_view=None):
        start.update(lambda value: value + 50)
        show_toast("Loaded 50 more items")

    return VStack(
        Text("Lazy list").text_size(27).text_color("#17324D"),
        Text("Only visible item views are created and recycled.").text_color("#607181"),
        Button("Load 50 more", on_click=load_next).fill_width(),
        LazyTextList(
            items,
            title=lambda item: "#%s  Lazy row %s" % (item + 1, item + 1),
            subtitle=lambda item: "RecyclerView item",
        ).fill().weight(1),
    ).padding(20).fill()


app.run()
print("UI_EXAMPLE_48_OK", flush=True)
