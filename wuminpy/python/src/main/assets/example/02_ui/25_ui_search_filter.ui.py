"""Search input filtering a state-backed list."""

from wumin_ui import App, Input, State, Text, VStack


app = App()
ALL_ITEMS = ["Android", "Python", "Java", "Kotlin", "WuminPy", "UI"]


@app
def page():
    query = State("")
    result = Text("\n".join(ALL_ITEMS)).fill_width()
    search = Input(hint="Search").fill_width()

    def render(value):
        keyword = value.strip().lower()
        result.text(
            "\n".join(item for item in ALL_ITEMS if keyword in item.lower())
            or "No matches"
        )

    query.bind(render)
    search.on_text_change(lambda value: query.set(value))

    return VStack(children=[
        Text("Search Filter").text_size(24),
        search,
        result,
    ]).padding(24).fill()


app.run()
