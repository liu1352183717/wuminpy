"""Float-host smoke: native confirm()/prompt() dialogs and IME must work in the floating Activity."""

from wumin.ui import App, Button, State, Text, VStack, confirm, prompt

app = App()


@app
def page():
    result = State("waiting")

    def ask_confirm():
        confirm("PROBE_CONFIRM", "float 模式原生弹窗",
                on_confirm=lambda *args: result.set("confirm_ok"))

    def ask_prompt():
        prompt("PROBE_PROMPT", "输入点东西",
               on_confirm=lambda value: result.set("prompt:" + str(value)))

    return VStack(children=[
        Text("FLOAT_DIALOG_PROBE").text_size(20),
        Text(result).text_size(20),
        Button("OPEN_CONFIRM", on_click=lambda _v: ask_confirm()),
        Button("OPEN_PROMPT", on_click=lambda _v: ask_prompt()),
    ]).padding(16).fill()


app.run()
