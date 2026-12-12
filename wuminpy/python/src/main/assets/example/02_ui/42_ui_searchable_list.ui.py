"""Search input plus a reactive filtered list."""

from wumin_ui import App, Card, For, Input, Scroll, State, Text, VStack, derived


app = App()


@app
def page():
    query = State("")
    products = State([
        "Notebook",
        "Wireless keyboard",
        "Desk lamp",
        "USB-C hub",
        "Travel stand",
    ])
    matches = derived(
        products,
        query,
        lambda values, needle: [
            value for value in values if needle.strip().lower() in value.lower()
        ],
    )

    def result(item):
        return Card(children=[
            Text(item).text_size(17),
            Text("Available now").text_color("#197A5B"),
        ]).padding(14).fill_width()

    return VStack(
        Text("Product finder").text_size(26).text_color("#17324D"),
        Input(query, hint="Search products").fill_width(),
        Text(matches, fmt=lambda values: "%s result(s)" % len(values)).text_color("#607181"),
        Scroll(For(matches, result)).fill().weight(1),
    ).padding(20).fill()


app.run()
print("UI_EXAMPLE_42_OK", flush=True)
