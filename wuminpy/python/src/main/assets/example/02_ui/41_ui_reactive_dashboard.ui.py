"""A compact dashboard driven by State and Computed values."""

from wumin_ui import App, Button, Card, HStack, State, Text, VStack, derived


app = App()


@app
def page():
    completed = State(3)
    total = State(8)
    remaining = derived(total, completed, lambda all_items, done: max(all_items - done, 0))
    percent = derived(total, completed, lambda all_items, done: int(done * 100 / all_items) if all_items else 0)

    def metric(label, value):
        return Card(children=[
            Text(label).text_color("#607181"),
            Text(value).text_size(28).text_color("#17324D"),
        ]).padding(16).weight(1)

    def add_completed(_view=None):
        completed.update(lambda value: min(value + 1, total.value))

    return VStack(
        Text("Today at a glance").text_size(26).text_color("#17324D"),
        Text("A reactive view updates when state changes."),
        HStack(
            metric("Completed", completed),
            metric("Remaining", remaining),
            metric("Progress", derived(percent, lambda value: "%s%%" % value)),
        ).fill_width(),
        Text(percent, fmt=lambda value: "Overall progress: %s%%" % value).text_color("#176B87"),
        Button("Mark one complete", on_click=add_completed).fill_width(),
    ).padding(20).fill()


app.run()
print("UI_EXAMPLE_41_OK", flush=True)
