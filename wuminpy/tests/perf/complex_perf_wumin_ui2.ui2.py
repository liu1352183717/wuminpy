import time

from wumin_ui2 import App, Button, Card, Checkbox, Column, Input, Progress
from wumin_ui2 import Row, Slider, Spacer, Text


def make_card(index):
    return Card(
        Text("Section %02d" % index, size=18, color="#17324D"),
        Row(
            Text("Name", width=72, height=42),
            Input(
                value="Value %02d" % index,
                hint="Input",
                width=-1,
            ),
            width=-1,
        ),
        Row(
            Checkbox("Enabled", index % 2 == 0),
            Spacer(width=8, height=1),
            Text("Status: ready", width=-1),
            width=-1,
        ),
        Progress(value=(index * 7) % 100, width=-1),
        Slider(value=(index * 11) % 100, min=0, max=100, width=-1),
        Button("Action %02d" % index, width=-1),
        padding=12,
        width=-1,
    )


t0 = time.perf_counter()
root = Column(
    Text("Complex dashboard", size=26, color="#17324D"),
    Text("Native controls and nested layouts", color="#607181"),
    Row(
        Button("Refresh", width=-1),
        Button("Settings", width=-1),
        width=-1,
    ),
    *[make_card(index) for index in range(18)],
    padding=16,
    width=-1,
    height=-1,
)
t1 = time.perf_counter()
app = App(root)
app._render()
t2 = time.perf_counter()
print(
    "COMPLEX_UI2 build_ms=%.1f render_ms=%.1f"
    % ((t1 - t0) * 1000, (t2 - t1) * 1000),
    flush=True,
)
app.run()
