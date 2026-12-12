from wumin_ui2 import App, Checkbox, Column, Divider, Progress, Slider, State, Switch, Text


level = State(35)
enabled = State(True)


def set_level(value):
    level.set(int(value))


def set_enabled(value):
    enabled.set(value == "true")


root = Column(
    Text("UI2 原生控件", size=22, color="#202124", padding=8),
    Checkbox("启用功能", enabled, on_change=set_enabled, padding=8),
    Switch(enabled, on_change=set_enabled, padding=8),
    Divider(height=1, color="#DADCE0"),
    Text(level, key="level", size=18, color="#167D65", padding=8),
    Slider(level, min=0, max=100, on_change=set_level, padding=8),
    Progress(level, max=100, height=8, padding=8),
    spacing=8,
    padding=16,
    background="#F4F6F5",
)

App(root).run()
