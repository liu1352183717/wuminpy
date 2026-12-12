"""Complex task workspace with navigation, derived data, CRUD and settings."""

from wumin.context import show_toast
from wumin_ui import (
    App,
    BottomNav,
    Button,
    Card,
    Checkbox,
    Divider,
    For,
    HStack,
    If,
    Input,
    Progress,
    Scroll,
    Spacer,
    State,
    Switch,
    Text,
    VStack,
    derived,
)


app = App()

PRIORITY_COLORS = {
    "High": "#C2413B",
    "Medium": "#B76E00",
    "Low": "#197A5B",
}


def initial_tasks():
    return [
        {"id": 1, "title": "Ship onboarding flow", "owner": "Mina", "priority": "High", "done": False},
        {"id": 2, "title": "Review API contract", "owner": "Leo", "priority": "High", "done": True},
        {"id": 3, "title": "Polish empty states", "owner": "Ava", "priority": "Medium", "done": False},
        {"id": 4, "title": "Write release notes", "owner": "Noah", "priority": "Low", "done": False},
    ]


@app
def page():
    tab = State("overview")
    tasks = State(initial_tasks())
    query = State("")
    status_filter = State("all")
    draft = State("")
    show_completed = State(True)
    compact = State(False)

    visible_tasks = derived(
        tasks,
        query,
        status_filter,
        show_completed,
        compact,
        lambda items, needle, status, include_done, _compact: [
            task
            for task in items
            if (include_done or not task["done"])
            and (status == "all" or (status == "done") == task["done"])
            and needle.strip().lower() in task["title"].lower()
        ],
    )
    recent_tasks = derived(
        tasks,
        compact,
        lambda items, _compact: items[:3],
    )
    total = derived(tasks, len)
    completed = derived(tasks, lambda items: sum(1 for task in items if task["done"]))
    open_count = derived(tasks, lambda items: sum(1 for task in items if not task["done"]))
    completion = derived(
        tasks,
        lambda items: int(sum(1 for task in items if task["done"]) * 100 / len(items))
        if items else 0,
    )

    def add_task(_view=None):
        title = draft.value.strip()
        if not title:
            show_toast("Enter a task title")
            return
        next_id = max((task["id"] for task in tasks.value), default=0) + 1
        tasks.update(lambda items: items + [{
            "id": next_id,
            "title": title,
            "owner": "You",
            "priority": "Medium",
            "done": False,
        }])
        draft.set("")
        show_toast("Task added")

    def toggle_task(task_id):
        tasks.update(lambda items: [
            {**task, "done": not task["done"]} if task["id"] == task_id else task
            for task in items
        ])

    def delete_task(task_id):
        tasks.update(lambda items: [task for task in items if task["id"] != task_id])
        show_toast("Task removed")

    def reset_tasks(_view=None):
        tasks.set(initial_tasks())
        query.set("")
        status_filter.set("all")
        show_toast("Demo data restored")

    def stat_card(label, value, color):
        return Card(children=[
            Text(label).text_color("#607181").text_size(13),
            Text(value).text_size(28).text_color(color),
        ]).padding(14).weight(1)

    def filter_button(label, value):
        button = Button(label)

        def update_style(current):
            active = current == value
            button.text(label)
            button.background_color("#0B5D56" if active else "#E9EEF3")
            button.text_color("#FFFFFF" if active else "#34495E")

        status_filter.subscribe(update_style, immediate=True)
        button.on_click(lambda _view, value=value: status_filter.set(value))
        return button

    def task_card(task):
        task_id = task["id"]
        done = task["done"]

        def toggle(_view=None, task_id=task_id):
            toggle_task(task_id)

        def remove(_view=None, task_id=task_id):
            delete_task(task_id)

        return Card(children=[
            HStack(
                Text("Done" if done else "Open").text_color(
                    "#197A5B" if done else "#B76E00"
                ).text_size(12),
                Spacer().weight(1),
                Text(task["priority"]).text_color(
                    PRIORITY_COLORS.get(task["priority"], "#607181")
                ).text_size(12),
            ).fill_width(),
            Text(task["title"]).text_size(17).text_color("#17324D"),
            Text("Owner: %s" % task["owner"]).text_color("#607181").text_size(13),
            Divider(color="#16000000"),
            HStack(
                Button("Reopen" if done else "Complete", on_click=toggle).weight(1),
                Button("Delete", on_click=remove).weight(1),
            ).fill_width(),
        ]).padding(10 if compact.value else 16).fill_width()

    def overview_page():
        return Scroll(
            VStack(
                Text("Task workspace").text_size(28).text_color("#17324D"),
                Text("A complex screen built from small reactive sections.").text_color("#607181"),
                HStack(
                    stat_card("Total", total, "#17324D"),
                    stat_card("Open", open_count, "#B76E00"),
                    stat_card("Done", completed, "#197A5B"),
                ).fill_width(),
                Card(children=[
                    HStack(
                        Text("Delivery progress").text_size(18),
                        Spacer().weight(1),
                        Text(completion, fmt=lambda value: "%s%%" % value).text_color("#0B5D56"),
                    ).fill_width(),
                    Progress(progress=completion).fill_width(),
                ]).padding(16).fill_width(),
                Text("Recent tasks").text_size(20).text_color("#17324D"),
                For(recent_tasks, task_card, key=lambda task: task["id"]),
            ).padding(20).fill_width(),
        ).fill()

    def tasks_page():
        return VStack(
            Text("Task board").text_size(26).text_color("#17324D"),
            HStack(
                Input(draft, hint="New task title").weight(1),
                Button("Add", on_click=add_task),
            ).fill_width(),
            Input(query, hint="Search tasks").fill_width(),
            HStack(
                filter_button("All", "all"),
                filter_button("Open", "open"),
                filter_button("Done", "done"),
            ).fill_width(),
            Text(
                visible_tasks,
                fmt=lambda items: "%s matching task(s)" % len(items),
            ).text_color("#607181"),
            Scroll(
                VStack(
                    If(
                        derived(visible_tasks, lambda items: not items),
                        Text("No tasks match the current filters.").text_color("#607181"),
                        None,
                    ).fill_width(),
                    For(visible_tasks, task_card, key=lambda task: task["id"]),
                ).fill_width(),
            ).fill().weight(1),
        ).padding(20).fill()

    def settings_page():
        return Scroll(
            VStack(
                Text("Workspace settings").text_size(26).text_color("#17324D"),
                Card(children=[
                    Text("List behavior").text_size(18),
                    Checkbox("Show completed tasks", checked=show_completed),
                    Switch("Compact task cards", checked=compact),
                ]).padding(16).fill_width(),
                Card(children=[
                    Text("Current summary").text_size(18),
                    Text(total, fmt=lambda value: "Total tasks: %s" % value),
                    Text(completed, fmt=lambda value: "Completed: %s" % value),
                    Text(completion, fmt=lambda value: "Progress: %s%%" % value),
                ]).padding(16).fill_width(),
                Button("Restore demo data", on_click=reset_tasks).fill_width(),
            ).padding(20).fill_width(),
        ).fill()

    body = VStack().fill().weight(1)
    page_cache = {}

    def render_tab(current):
        if current not in page_cache:
            page_cache[current] = (
                overview_page()
                if current == "overview"
                else tasks_page()
                if current == "tasks"
                else settings_page()
            )
        body.clear_children()
        body.add_child(page_cache[current])

    tab.subscribe(render_tab, immediate=True)

    return VStack(
        body,
        BottomNav(
            [
                {"label": "Overview", "value": "overview", "icon": "O"},
                {"label": "Tasks", "value": "tasks", "icon": "T"},
                {"label": "Settings", "value": "settings", "icon": "S"},
            ],
            selected=tab,
            height=66,
        ),
    ).fill()


app.run()
print("UI_EXAMPLE_46_OK", flush=True)
