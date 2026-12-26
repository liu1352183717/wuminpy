"""52 文件管理：wumin.util.files 读写与目录列表。"""
from wumin.ui import App, Button, Card, Column, For, Input, Row, State, Text, toast
from wumin.util import files

app = App(title="52 文件管理")
STORE = files.path("wumin_ui_examples", "notes.txt")


@app
def page():
    note = State(files.read_text(STORE, ""))
    names = State(sorted(files.basename(it) for it in files.list_dir(files.files_dir())))
    status = State("应用私有目录：%s" % files.files_dir())

    def save():
        files.write_text(STORE, note.get())
        names.set(sorted(files.basename(it) for it in files.list_dir(files.files_dir())))
        status.set("已保存：notes.txt")
        toast("保存成功")

    def refresh():
        names.set(sorted(files.basename(it) for it in files.list_dir(files.files_dir())))
        status.set("共 %d 项" % len(names.get()))

    return Column(
        Text("文件管理", text_size="@title", text_color="@on_surface"),
        Input(lambda: note.get(), hint="写点内容保存到 notes.txt",
              input_type="multiline", on_text_change=lambda t: note.set(t), width="match_parent"),
        Row(Button("保存", on_click=save), Button("刷新列表", on_click=refresh),
            spacing="8dp", width="match_parent"),
        Text(status, text_color="@on_surface_variant"),
        Card(
            For(
                names,
                lambda name: Text(name, text_color="@on_surface"),
                empty=Text("（空目录）", text_color="@on_surface_variant"),
                spacing="6dp", width="match_parent",
            ),
            padding="@card_padding", background="@surface_container", radius="@radius",
            width="match_parent",
        ),
        padding="@page_padding", spacing="12dp", width="match_parent",
        height="match_parent", background="@surface",
    )


app.run()
