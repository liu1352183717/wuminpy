"""Main-app style shell with home, explore, inbox, profile and bottom navigation."""

from wumin.context import show_toast
from wumin.bridge import JavaClass
from wumin_ui import (
    App,
    Button,
    Card,
    Divider,
    DrawerLayout,
    FloatingActionButton,
    For,
    FrameLayout,
    HStack,
    Input,
    LazyColumn,
    MATCH_PARENT,
    Progress,
    Scroll,
    Sidebar,
    Spacer,
    State,
    Switch,
    Text,
    VStack,
    derived,
)


app = App()
Gravity = JavaClass("android.view.Gravity")


def initial_content():
    return [
        {
            "id": 1,
            "title": "Build reactive Android screens",
            "summary": "Compose layouts with State, derived values and reusable sections.",
            "category": "Mobile",
            "minutes": 6,
            "saved": False,
        },
        {
            "id": 2,
            "title": "Automate a daily workflow",
            "summary": "Combine accessibility actions with Python conditions and retries.",
            "category": "Tools",
            "minutes": 9,
            "saved": True,
        },
        {
            "id": 3,
            "title": "Package a focused utility",
            "summary": "Ship a standalone APK with only the permissions your app needs.",
            "category": "Mobile",
            "minutes": 12,
            "saved": False,
        },
        {
            "id": 4,
            "title": "Add an AI assistant panel",
            "summary": "Connect tools, memory and a floating command surface.",
            "category": "AI",
            "minutes": 8,
            "saved": False,
        },
    ]


@app
def page():
    tab = State("home")
    query = State("")
    category = State("All")
    content = State(initial_content())
    show_saved_only = State(False)
    notifications_enabled = State(True)
    compact_mode = State(False)

    filtered_content = derived(
        content,
        query,
        category,
        show_saved_only,
        lambda items, needle, selected, saved_only: [
            item
            for item in items
            if (selected == "All" or item["category"] == selected)
            and (not saved_only or item["saved"])
            and (
                needle.strip().lower() in item["title"].lower()
                or needle.strip().lower() in item["summary"].lower()
            )
        ],
    )
    recommended_content = derived(content, lambda items: items[:2])
    saved_count = derived(content, lambda items: sum(1 for item in items if item["saved"]))
    total_minutes = derived(content, lambda items: sum(item["minutes"] for item in items))
    progress = derived(
        content,
        lambda items: min(100, int(sum(1 for item in items if item["saved"]) * 100 / len(items)))
        if items else 0,
    )

    def toggle_saved(item_id):
        content.update(lambda items: [
            {**item, "saved": not item["saved"]} if item["id"] == item_id else item
            for item in items
        ])

    def content_card(item):
        item_id = item["id"]

        def toggle(_view=None, item_id=item_id):
            toggle_saved(item_id)
            show_toast("Saved" if not item["saved"] else "Removed from saved")

        return Card(children=[
            HStack(
                Text(item["category"]).text_size(12).text_color("#0B5D56"),
                Spacer().weight(1),
                Text("%s min" % item["minutes"]).text_size(12).text_color("#607181"),
            ).fill_width(),
            Text(item["title"]).text_size(18).text_color("#17324D"),
            Text(item["summary"]).text_color("#607181").text_size(14),
            Divider(color="#18000000"),
            HStack(
                Button(
                    "Open",
                    on_click=lambda _view, title=item["title"]: show_toast(title),
                ).weight(1),
                Button("Saved" if item["saved"] else "Save", on_click=toggle).weight(1),
            ).fill_width(),
        ]).padding(10 if compact_mode.value else 16).fill_width()

    def category_chip(label):
        button = Button(label)

        def update_style(current):
            active = current == label
            button.background_color("#0B5D56" if active else "#E9EEF3")
            button.text_color("#FFFFFF" if active else "#34495E")

        category.subscribe(update_style, immediate=True)
        button.on_click(lambda _view, label=label: category.set(label))
        return button

    def quick_action(icon, label, message):
        return Card(children=[
            Text(icon).text_size(22).text_color("#0B5D56").gravity(17),
            Text(label).text_size(13).text_color("#17324D").gravity(17),
        ]).padding(12).weight(1).on_click(
            lambda _view, message=message: show_toast(message)
        )

    def section_header(title, action=None):
        row = HStack(
            Text(title).text_size(20).text_color("#17324D"),
            Spacer().weight(1),
        ).fill_width()
        if action is not None:
            row.add_child(
                Button(
                    action,
                    on_click=lambda _view: show_toast("More content"),
                ).text_size(13)
            )
        return row

    def home_page():
        return Scroll(
            VStack(
                HStack(
                    Button("=", on_click=lambda _view: drawer.open()).size(40, 40),
                    VStack(
                        Text("Good morning").text_color("#607181").text_size(14),
                        Text("Wumin Studio").text_size(27).text_color("#17324D"),
                    ).weight(1),
                    Spacer().weight(1),
                    Card(
                        children=[Text("N").text_size(18).text_color("#FFFFFF").gravity(17)],
                        color="#0B5D56",
                        radius=22,
                    ).size(44, 44).on_click(lambda _view: drawer.open()),
                ).fill_width(),
                Input(query, hint="Search guides, tools and examples").fill_width(),
                Card(children=[
                    Text("Featured workflow").text_color("#D8FFF9").text_size(13),
                    Text("Build a polished app shell in one script").text_size(23).text_color("#FFFFFF"),
                    Text(
                        "Navigation, cards, filters, state and reusable sections working together."
                    ).text_color("#D8FFF9").text_size(14),
                    Spacer(height=8),
                    Button("Start building", on_click=lambda _view: show_toast("Featured opened")),
                ], color="#0B5D56", radius=16).padding(20).fill_width(),
                section_header("Quick actions"),
                HStack(
                    quick_action("U", "New UI", "New UI"),
                    quick_action("R", "Run", "Run script"),
                    quick_action("E", "Examples", "Examples opened"),
                    quick_action("P", "Plugins", "Plugins opened"),
                ).fill_width(),
                section_header("Recommended", "See all"),
                For(
                    recommended_content,
                    content_card,
                    key=lambda item: item["id"],
                ),
                Card(children=[
                    HStack(
                        Text("Weekly progress").text_size(18),
                        Spacer().weight(1),
                        Text(progress, fmt=lambda value: "%s%%" % value).text_color("#0B5D56"),
                    ).fill_width(),
                    Progress(progress=progress).fill_width(),
                    Text(saved_count, fmt=lambda value: "%s items saved" % value).text_color("#607181"),
                ]).padding(16).fill_width(),
            ).padding(20).fill_width(),
        ).fill()

    def explore_page():
        return VStack(
            Text("Explore").text_size(27).text_color("#17324D"),
            Input(query, hint="Search content").fill_width(),
            HStack(
                category_chip("All"),
                category_chip("Mobile"),
                category_chip("AI"),
                category_chip("Tools"),
            ).fill_width(),
            HStack(
                Text("Saved only").text_color("#607181"),
                Spacer().weight(1),
                Switch(checked=show_saved_only),
            ).fill_width(),
            Text(
                filtered_content,
                fmt=lambda items: "%s result(s)" % len(items),
            ).text_color("#607181"),
            LazyColumn(
                filtered_content,
                content_card,
                key=lambda item: item["id"],
            ).fill().weight(1),
        ).padding(20).fill()

    def inbox_page():
        return Scroll(
            VStack(
                Text("Inbox").text_size(27).text_color("#17324D"),
                Card(children=[
                    Text("Release notes").text_size(17),
                    Text("Example 47 is ready for review.").text_color("#607181"),
                    Divider(color="#18000000"),
                    HStack(
                        Text("Unread").text_color("#C2413B").text_size(12),
                        Spacer().weight(1),
                        Text("2m ago").text_color("#607181").text_size(12),
                    ).fill_width(),
                ]).padding(16).fill_width(),
                Card(children=[
                    Text("Saved layout").text_size(17),
                    Text("Your task workspace was updated.").text_color("#607181"),
                    Divider(color="#18000000"),
                    HStack(
                        Text("Update").text_color("#0B5D56").text_size(12),
                        Spacer().weight(1),
                        Text("1h ago").text_color("#607181").text_size(12),
                    ).fill_width(),
                ]).padding(16).fill_width(),
            ).padding(20).fill_width(),
        ).fill()

    def profile_page():
        return Scroll(
            VStack(
                Card(children=[
                    HStack(
                        Card(
                            children=[Text("W").text_size(26).text_color("#FFFFFF").gravity(17)],
                            color="#176B87",
                            radius=32,
                        ).size(64, 64),
                        Spacer(width=14),
                        VStack(
                            Text("Wumin Developer").text_size(20).text_color("#17324D"),
                            Text("Android Python builder").text_color("#607181").text_size(14),
                        ).weight(1),
                    ).fill_width(),
                    Divider(color="#18000000"),
                    HStack(
                        VStack(Text(total_minutes).text_size(23), Text("Minutes").text_color("#607181").text_size(12)).weight(1),
                        VStack(Text(saved_count).text_size(23), Text("Saved").text_color("#607181").text_size(12)).weight(1),
                        VStack(Text("12").text_size(23), Text("Projects").text_color("#607181").text_size(12)).weight(1),
                    ).fill_width(),
                ]).padding(18).fill_width(),
                section_header("Preferences"),
                Card(children=[
                    HStack(
                        Text("Notifications").text_size(16),
                        Spacer().weight(1),
                        Switch(checked=notifications_enabled),
                    ).fill_width(),
                    HStack(
                        Text("Compact cards").text_size(16),
                        Spacer().weight(1),
                        Switch(checked=compact_mode),
                    ).fill_width(),
                ]).padding(16).fill_width(),
                Button("Edit profile", on_click=lambda _view: show_toast("Profile editor")).fill_width(),
            ).padding(20).fill_width(),
        ).fill()

    def bottom_item(icon, label, value, center=False):
        button = VStack(
            Text(icon).text_size(18),
            Text(label).text_size(11),
        ).padding(8)
        if center:
            button.size(58, 58).background_color("#0B5D56")
        else:
            button.size(0, MATCH_PARENT).weight(1)

        def update_style(current):
            active = current == value
            if center:
                button.background_color("#0B5D56" if active else "#176B87")
            else:
                button.background_color("#E2F0EB" if active else "#00000000")
            for child in button._children:
                if hasattr(child, "text_color"):
                    child.text_color("#FFFFFF" if center or active else "#607181")

        tab.subscribe(update_style, immediate=True)
        if center:
            button.on_click(lambda _view: show_toast("Create menu"))
        else:
            button.on_click(lambda _view, value=value: tab.set(value))
        return button

    body = VStack().fill().weight(1)
    page_cache = {}

    def render_tab(current):
        if current not in page_cache:
            page_cache[current] = (
                home_page()
                if current == "home"
                else explore_page()
                if current == "explore"
                else inbox_page()
                if current == "inbox"
                else profile_page()
            )
        body.clear_children()
        body.add_child(page_cache[current])

    tab.subscribe(render_tab, immediate=True)

    bottom_bar = Card(children=[
        HStack(
            bottom_item("H", "Home", "home"),
            bottom_item("E", "Explore", "explore"),
            bottom_item("+", "Create", "create", center=True),
            bottom_item("I", "Inbox", "inbox"),
            bottom_item("P", "Profile", "profile"),
        ).fill_width(),
    ]).padding(8, 6).fill_width()

    shell = VStack(
        body,
        bottom_bar,
    ).fill()

    sidebar = Sidebar(
        [
            {"label": "Home", "value": "home", "icon": "H"},
            {"label": "Explore", "value": "explore", "icon": "E"},
            {"label": "Inbox", "value": "inbox", "icon": "I"},
            {"label": "Profile", "value": "profile", "icon": "P"},
            {"label": "Saved", "value": "profile", "icon": "S"},
        ],
        selected=tab,
        on_select=lambda _value: drawer.close(),
        title="Wumin Studio",
        width=300,
        expanded=True,
    )
    fab = FloatingActionButton(
        "+",
        on_click=lambda _view: show_toast("Quick create"),
        color="#176B87",
        size=60,
    ).text_color("#FFFFFF")
    fab.layout_gravity(Gravity.END | Gravity.BOTTOM)
    fab.margin(0, 0, 20, 96)

    content_shell = FrameLayout(children=[shell, fab]).fill()
    drawer = DrawerLayout(content=content_shell, drawer=sidebar, width=300)
    return drawer.fill()


app.run()
print("UI_EXAMPLE_47_OK", flush=True)
