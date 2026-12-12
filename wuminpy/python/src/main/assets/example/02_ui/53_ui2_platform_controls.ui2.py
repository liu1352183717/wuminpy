from wumin_ui2 import (
    App,
    Card,
    Column,
    Grid,
    HorizontalScroll,
    IconButton,
    NumberPicker,
    PopupMenu,
    Progress,
    Row,
    Spacer,
    State,
    Text,
    WebView,
)


count = State(3)
menu_result = State("No menu selection")
icon_result = State("Icon button idle")


def set_count(value):
    count.set(int(value))


def set_menu(value):
    menu_result.set(value)


def icon_clicked(_value):
    icon_result.set("Icon button clicked")


cards = [
    Card(
        Text("Native card", bold=True, color="#17324D"),
        Text("Rounded background, elevation and normal child layout."),
        padding=12,
        margin=4,
    ),
    Card(
        Text("Grid cell", bold=True, color="#167D65"),
        Text("Equal-width Grid children use native layout."),
        padding=12,
        margin=4,
    ),
    Card(
        Text("Horizontal scroll", bold=True, color="#7B4F00"),
        Text("This card lives inside the horizontal ScrollView."),
        padding=12,
        width=260,
    ),
]


html = """
<!doctype html>
<html>
  <body style="font-family:sans-serif;padding:12px;background:#f4f6f5">
    <h3>Native WebView</h3>
    <p>This page is loaded from a UI2 Python string.</p>
  </body>
</html>
"""


root = Column(
    Text("UI2 platform controls", size=22, bold=True, color="#17324D"),
    Text("A second full-surface batch of native layouts and controls."),
    Card(
        Text("NumberPicker value"),
        Text(count, key="count-label", size=24, bold=True, color="#167D65"),
        NumberPicker(count, min=1, max=10, on_change=set_count, height=120),
        padding=12,
        background="#E7F0EE",
        radius=12,
        elevation=3,
    ),
    Grid(
        *cards[:2],
        columns=2,
        spacing=8,
    ),
    HorizontalScroll(
        Row(
            *cards[2:],
            width=680,
            spacing=8,
        ),
        height=128,
    ),
    Column(
        Row(
            Text("Menus and actions", bold=True, width=140),
            PopupMenu("Open menu", ["First action", "Second action", "Delete"],
                      on_select=set_menu, width=132),
            IconButton("@android:drawable/ic_menu_share",
                       content_description="Share",
                       on_click=icon_clicked,
                       width=52,
                       height=52),
            spacing=8,
        ),
        Text(menu_result, key="menu-result"),
        Text(icon_result, key="icon-result"),
        spacing=4,
        padding=8,
    ),
    Row(
        Text("Progress"),
        Progress(style="circular", indeterminate=True, width=48, height=48),
        Progress(68, max=100, height=12),
        spacing=12,
        padding=8,
    ),
    Text("Embedded HTML"),
    WebView(html, source_type="html", height=190, dom_storage=False),
    Spacer(height=12),
    padding=16,
    spacing=12,
    background="#F4F6F5",
)

App(root).run()
