# UI2 Custom Controls

UI2 scripts describe native views. Python can compose nodes, while Java/Kotlin
controls provide custom drawing and Android-specific behavior.

## Register a native control

Register controls from the host `Application.onCreate()`. The UI2 Activity runs
in its own process, so application initialization must register controls in
each process. Use an application class that is declared in the app manifest.

```java
PythonUI2ControlRegistry.register("sample.meter", new PythonUI2Control() {
    @Override
    public View create(Context context) {
        return new TextView(context);
    }

    @Override
    public void bindEvents(View view, EventEmitter events) {
        view.setOnClickListener(ignored -> events.emit("click", "pressed"));
    }

    @Override
    public void update(View view, JSONObject props, JSONObject previous) {
        TextView text = (TextView) view;
        text.setText(props.optString("label", "Meter"));
        text.setTextSize((float) props.optDouble("size", 18));
    }
});
```

The control name must start with a letter and contain only letters, digits,
periods, underscores, or hyphens. Registration names are unique. `create` runs
when a keyed node first appears. `bindEvents` runs once per created View.
`update` runs on each reconciliation and receives current and previous props.
Return a child `ViewGroup` from `childHost` when the Python node may contain
children. Keep UI work synchronous and lightweight; schedule expensive work
outside the main thread.

For a standalone script APK, include the control class in the template APK and
register it from the template application's `Application.onCreate()`.

## Use from Python

```python
from wumin_ui2 import App, Column, NativeView, State, Text

level = State(42)

def meter_event(event, value):
    print(event, value)

App(Column(
    Text("Custom native control"),
    NativeView(
        "sample.meter",
        key="meter",
        label=level,
        on_event=meter_event,
    ),
)).run()
```

Python-defined composite controls can be ordinary functions that return nodes:

```python
def LabeledValue(label, value, *, key=None):
    return Column(
        Text(label, key=f"{key}-label"),
        Text(value, key=f"{key}-value"),
        key=key,
    )
```

Use stable keys for nodes that should preserve their native View instances
across state updates.

## Two control namespaces

`PythonUI2ControlRegistry` keeps two independent namespaces:

- **Custom controls**: registered by the Python `control` name via `register()`.
  They are resolved only when a node has `"type": "custom"` and a `control` prop.
- **Built-in controls**: registered by UI2 type name (`text`, `button`, `card`, ...)
  or `UiBatchBuilder` type name (`Text`, `Button`, `Linear`, ...) via
  `registerBuiltin()` / `BuiltinUi2Controls.install()`. They share View creation
  between `PythonUI2Renderer` and `UiBatchBuilder`.

The namespaces are separate on purpose: a custom control named `text` cannot
override the built-in `text` control. Built-in registration currently covers
View creation and simple props only; property application and event binding for
UI2 nodes still live in `PythonUI2Renderer`.

## Built-in controls

UI2 includes native `Text`, `Button`, `IconButton`, `Input`, `Switch`,
`Checkbox`, `RadioGroup`/`RadioButton`, `Slider`, `NumberPicker`, `Progress`,
`Dropdown`, `RatingBar`, `DatePicker`, `TimePicker`, `Image`, `WebView`,
`PopupMenu`, and `AlertDialog` controls. Containers include `Column`, `Row`,
`Box`, `Card`, `Grid`, `Scroll`, `HorizontalScroll`, `LazyList`, `Spacer`,
and `Divider`.
Use stable keys for nodes that should preserve their native View instances
across state updates.

`State` values can be passed directly to text, input, checked, selection,
rating, picker, slider, progress, and list properties. Lists and dictionaries
of JSON-compatible values are also supported as props. Slider values are
integers; its `min` and `max` define the inclusive range. Radio values and
Dropdown options must be unique strings. Change callbacks receive strings,
including `"true"` or `"false"` for checked controls. Rating callbacks return
a decimal string. Date and time callbacks use `YYYY-MM-DD` and `HH:mm`.
`AlertDialog` invokes `on_confirm` or `on_cancel` with `"true"` or `"false"`.

`LazyList` currently accepts a sequence of strings and recycles visible rows
with AndroidX RecyclerView. Its `on_select` callback receives the selected
row text. `Image` accepts a local file path, a `file://` or `content://` URI,
`@android:drawable/name`, or `@drawable/name`; remote HTTP loading is not
performed by the built-in control.

`Input` supports `input_type="text"`, `"number"`, `"decimal"`, `"phone"`,
`"email"`, `"password"`, and `"number_password"`, as well as `multiline`,
`max_length`, and IME actions `"done"`, `"go"`, `"next"`, `"search"`, `"send"`,
or `"none"`. `Text` supports `bold`, `italic`, `font_family`, `gravity`,
`max_lines`, and `selectable`. All views support `visible`, `enabled`, `alpha`,
`padding`, `margin`, `margin_left`, `margin_top`, `margin_right`,
`margin_bottom`, `width`, and `height`; `Card` also supports `radius` and
`elevation`. `Grid` uses equal-width columns when a child does not specify a
width. `Progress` supports `style="horizontal"` or `"circular"` and an
`indeterminate` mode. `WebView` supports `source_type="url"` or `"html"`;
JavaScript is disabled by default and can be explicitly enabled with
`java_script=True`.

```python
from wumin_ui2 import App, Column, RadioButton, RadioGroup, State, Text

choice = State("comfortable")

def select(value):
    choice.set(value)

App(Column(
    Text(choice, key="selected-size"),
    RadioGroup(
        choice,
        RadioButton("Compact", "compact"),
        RadioButton("Comfortable", "comfortable"),
        RadioButton("Spacious", "spacious"),
        on_change=select,
    ),
)).run()
```

See `example/02_ui/52_ui2_complete_controls.ui2.py` for the general control
gallery and `example/02_ui/53_ui2_platform_controls.ui2.py` for cards, grids,
horizontal scrolling, number picking, popup menus, icon buttons, progress
styles, and an embedded HTML WebView.
