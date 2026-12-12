from wumin_ui2 import App, Column, RadioButton, RadioGroup, State, Text


layout = State("comfortable")


def select_layout(value):
    layout.set(value)


root = Column(
    Text("Choose a layout", size=22, color="#202124", padding=8),
    Text(layout, key="selected-layout", size=18, color="#167D65", padding=8),
    RadioGroup(
        layout,
        RadioButton("Compact", "compact", padding=8),
        RadioButton("Comfortable", "comfortable", padding=8),
        RadioButton("Spacious", "spacious", padding=8),
        on_change=select_layout,
        padding=8,
    ),
    RadioGroup(
        layout,
        RadioButton("Compact", "compact", padding=8),
        RadioButton("Comfortable", "comfortable", padding=8),
        RadioButton("Spacious", "spacious", padding=8),
        orientation="horizontal",
        on_change=select_layout,
        padding=8,
    ),
    spacing=8,
    padding=16,
    background="#F4F6F5",
)

App(root).run()
