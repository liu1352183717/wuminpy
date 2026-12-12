from wumin_ui2 import (
    AlertDialog,
    App,
    Box,
    Button,
    Column,
    DatePicker,
    Divider,
    Dropdown,
    Image,
    Input,
    LazyList,
    RatingBar,
    Scroll,
    Spacer,
    State,
    Text,
    TimePicker,
)


theme = State("System")
rating = State(3.5)
user_name = State("")
picked_date = State("")
picked_time = State("")
selected_row = State("Tap a list row")
dialog_result = State("No dialog action yet")


def choose_theme(value):
    theme.set(value)


def set_rating(value):
    rating.set(float(value))


def select_row(value):
    selected_row.set(value)


def confirm_dialog(_value):
    dialog_result.set("Confirmed")


def cancel_dialog(_value):
    dialog_result.set("Cancelled")


rows = [f"Virtual row {index:03d}" for index in range(1, 121)]

root = Scroll(
    Column(
        Text("UI2 native controls", size=22, bold=True, color="#17324D"),
        Text("Text styling: bold, italic, centered", bold=True, italic=True,
             gravity="center", color="#167D65", padding=8),
        Box(
            Text("Centered in Box", layout_gravity="center", width="wrap", height="wrap"),
            height=72,
            background="#E7F0EE",
        ),
        Spacer(height=4),
        Text("Text input", size=16, bold=True),
        Input(user_name, hint="Name", max_length=32, ime_action="next",
              on_change=user_name.set),
        Input("", hint="Multiline notes", multiline=True, height=88,
              max_length=240),
        Text("Choose a theme", size=16, bold=True),
        Dropdown(["System", "Light", "Dark"], theme, on_change=choose_theme),
        Text("Current theme"),
        Text(theme, key="theme-label"),
        Text("Rating", size=16, bold=True),
        RatingBar(rating, max=5, step=0.5, on_change=set_rating),
        Text(rating, key="rating-label"),
        Spacer(height=4),
        DatePicker(picked_date, label="Choose date", on_change=picked_date.set),
        TimePicker(picked_time, label="Choose time", on_change=picked_time.set),
        Text("Selected date"),
        Text(picked_date, key="date-label"),
        Text("Selected time"),
        Text(picked_time, key="time-label"),
        Image("@android:drawable/ic_menu_gallery", width=64, height=64,
              scale_type="center_inside", content_description="Gallery icon"),
        AlertDialog(
            "Native dialog",
            "This is an Android AlertDialog.",
            label="Open dialog",
            positive="Confirm",
            negative="Cancel",
            on_confirm=confirm_dialog,
            on_cancel=cancel_dialog,
        ),
        Text(dialog_result, key="dialog-result"),
        Divider(height=1, color="#DADCE0"),
        Text(selected_row, key="selected-row"),
        LazyList(rows, row_height=48, height=240, on_select=select_row),
        padding=16,
        spacing=8,
        background="#F4F6F5",
    )
)

App(root).run()
