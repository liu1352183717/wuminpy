from wumin_ui2 import App, Button, Column, State, Text

count = State(0)

root = Column(
    Text("独立原生 UI", size=22, color="#202124", padding=8),
    Text(count, key="count", size=18, color="#167D65", padding=8),
    Button("增加", key="increment", on_click=lambda _value: count.update(lambda n: n + 1)),
    spacing=8,
    padding=16,
    background="#F4F6F5",
)

App(root).run()
