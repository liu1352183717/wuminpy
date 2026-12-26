"""10 ImageView：系统图标资源与缩放模式。"""
from wumin.bridge import JavaClass
from wumin.ui import App, Card, Column, Image, Row, Text

CAMERA = int(JavaClass("android.R$drawable").ic_menu_camera)
GALLERY = int(JavaClass("android.R$drawable").ic_menu_gallery)
INFO = int(JavaClass("android.R$drawable").ic_dialog_info)

app = App(title="10 图片")


@app
def page():
    return Column(
        Text("ImageView", text_size="@title", text_color="@on_surface"),
        Row(
            Image(image_resource=CAMERA, scale_type="CENTER_INSIDE", width="56dp", height="56dp"),
            Image(image_resource=GALLERY, scale_type="CENTER_CROP", width="56dp", height="56dp"),
            Image(image_resource=INFO, scale_type="FIT_CENTER", width="56dp", height="56dp"),
            spacing="16dp",
        ),
        Card(
            Column(
                Text("全宽图片", text_color="@on_surface_variant"),
                Image(image_resource=CAMERA, scale_type="FIT_CENTER",
                      width="match_parent", height="130dp"),
                spacing="8dp",
            ),
            padding="@card_padding", background="@surface_container", radius="@radius",
            width="match_parent",
        ),
        padding="@page_padding",
        spacing="14dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
