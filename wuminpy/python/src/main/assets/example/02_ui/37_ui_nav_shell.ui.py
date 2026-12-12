"""Bottom navigation and sidebar application shell."""

from wumin.context import show_toast
from wumin_ui import (
    App,
    BottomNav,
    Button,
    HStack,
    Input,
    Sidebar,
    Spacer,
    State,
    Text,
    VStack,
)


app = App()
tab = State("home")
note = State("")
sidebar_expanded = State(True)


@app
def page():
    def select(value):
        show_toast("Selected: %s" % value)

    sidebar = Sidebar(
        [
            {"label": "Home", "value": "home", "icon": "H"},
            {"label": "Messages", "value": "messages", "icon": "M"},
            {"label": "Settings", "value": "settings", "icon": "S"},
        ],
        selected=tab,
        on_select=select,
        title="WuminPy",
        width=280,
        expanded=sidebar_expanded,
    )

    home_view = VStack(
        Text("Home").text_size(24),
        Input(note, hint="Write a note").fill_width(),
        Text(note, fmt=lambda value: "Note: %s" % value if value else "No note"),
    ).fill_width()
    messages_view = VStack(Text("Messages").text_size(24)).fill_width()
    settings_view = VStack(Text("Settings").text_size(24)).fill_width()

    body = VStack().fill_width()

    def render_tab(current):
        body.clear_children()
        view = (
            home_view if current == "home"
            else messages_view if current == "messages"
            else settings_view
        )
        body.add_child(view)

    tab.subscribe(render_tab, immediate=True)

    content = VStack(
        Spacer(height=160),
        Button(
            "Toggle sidebar",
            on_click=lambda _view: sidebar_expanded.toggle(),
        ).fill_width(),
        body,
    ).fill_width().weight(1).padding(16)

    return VStack(
        HStack(sidebar, content).fill_width().weight(1),
        BottomNav(
            [
                {"label": "Home", "value": "home", "icon": "H"},
                {"label": "Messages", "value": "messages", "icon": "M"},
                {"label": "Settings", "value": "settings", "icon": "S"},
            ],
            selected=tab,
            on_select=select,
            height=68,
        ),
    ).fill()


app.run()
