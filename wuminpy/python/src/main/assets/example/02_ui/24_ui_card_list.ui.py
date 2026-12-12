"""Card list using Card, Spacer and Divider."""

from wumin_ui import App, Card, Divider, HStack, Scroll, Spacer, Text, VStack


app = App()


@app
def page():
    cards = [
        Card(children=[
            Text("Card 1").text_size(18),
            Text("Description for card 1"),
        ]).padding(16),
        Card(children=[
            Text("Card 2").text_size(18),
            Text("Description for card 2"),
        ]).padding(16),
        Card(children=[
            Text("Card 3").text_size(18),
            Text("Description for card 3"),
        ]).padding(16),
    ]

    content = VStack(children=[
        Text("Card List").text_size(24),
        Spacer(height=8),
        Divider(),
        Spacer(height=8),
        *cards,
    ]).padding(24)

    return Scroll(children=[content]).fill()


app.run()
