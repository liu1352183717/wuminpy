import time

from wumin_ui import App, Button, Card, Checkbox, HStack, Input, Progress, Slider
from wumin_ui import Spacer, Text, VStack


def make_card(index):
    return Card(
        children=[
            Text("Section %02d" % index).text_size(18).text_color("#17324D"),
            HStack(
                Text("Name").size(72, 42),
                Input(text="Value %02d" % index, hint="Input").fill_width(),
            ).fill_width(),
            HStack(
                Checkbox(text="Enabled", checked=index % 2 == 0),
                Spacer(width=8, height=1),
                Text("Status: ready").fill_width(),
            ).fill_width(),
            Progress(progress=(index * 7) % 100).fill_width(),
            Slider(max=100, progress=(index * 11) % 100).fill_width(),
            Button("Action %02d" % index).fill_width(),
        ],
    ).padding(12).fill_width()


def page():
    sections = [make_card(index) for index in range(18)]
    return VStack(
        Text("Complex dashboard").text_size(26).text_color("#17324D"),
        Text("Native controls and nested layouts").text_color("#607181"),
        HStack(
            Button("Refresh").fill_width(),
            Button("Settings").fill_width(),
        ).fill_width(),
        *sections,
    ).padding(16).fill()


t0 = time.perf_counter()
app = App()
t1 = time.perf_counter()
root = page()
t2 = time.perf_counter()
app.run(lambda: root)
t3 = time.perf_counter()
print(
    "COMPLEX_WUMIN app_ms=%.1f build_ms=%.1f run_ms=%.1f"
    % ((t1 - t0) * 1000, (t2 - t1) * 1000, (t3 - t2) * 1000),
    flush=True,
)
