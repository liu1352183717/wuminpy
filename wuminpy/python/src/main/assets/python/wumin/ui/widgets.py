"""Basic controls for the unified wumin.ui framework (stage 2)."""

import inspect

from wumin.bridge import JavaClass
from wumin.jtypes import jboolean, jfloat, jint

from . import events as _events
from .props import (
    MATCH_PARENT,
    WRAP_CONTENT,
    PropDef,
    color_jint,
    dimension,
    sp_value,
)
from .view import Widget, _ViewFactory, _is_reactive_value

_UNSET = object()
_GradientDrawable = JavaClass("android.graphics.drawable.GradientDrawable")
_ScaleType = None
_LABEL_PROPS = frozenset(("text", "text_color", "width", "height", "margin", "weight", "layout_gravity"))
_BUTTON_PROPS = _LABEL_PROPS | {"background"}
_INPUT_PROPS = _LABEL_PROPS | {"hint"}


def _scale_type_enum(name):
    global _ScaleType
    if _ScaleType is None:
        _ScaleType = JavaClass("android.widget.ImageView$ScaleType")
    return getattr(_ScaleType, name.upper())


def _input_type_value(value):
    if isinstance(value, bool):
        raise ValueError("input_type cannot be bool")
    if isinstance(value, int):
        return jint(value)
    text = str(value).strip().lower()
    table = {
        "text": 0x00000001,
        "text_password": 0x00000081,
        "password": 0x00000081,
        "visible_password": 0x00000091,
        "multiline": 0x00020001,
        "number": 0x00000002,
        "decimal": 0x00002002,
        "signed_decimal": 0x00003002,
        "phone": 0x00000003,
        "email": 0x00000021,
        "url": 0x00000011,
        "none": 0x00000000,
    }
    if text in table:
        return jint(table[text])
    raise ValueError("Unknown input_type: %r" % (value,))


def _normalize_bool_event(raw):
    if isinstance(raw, bool):
        return raw
    if isinstance(raw, (int, float)):
        return bool(raw)
    if isinstance(raw, str):
        low = raw.strip().lower()
        if low in ("1", "true", "yes", "on"):
            return True
        if low in ("0", "false", "no", "off"):
            return False
    return bool(raw)


def _normalize_int_event(raw):
    if isinstance(raw, bool):
        return int(raw)
    if isinstance(raw, int):
        return raw
    try:
        return int(float(str(raw).strip()))
    except Exception:
        return 0


class TextView(Widget):
    _java_class_name = "android.widget.TextView"
    _IS_EDITABLE = False
    _OWN_PROPS = {
        "text": PropDef("text", kind="text", setter=None, aliases=("label", "value")),
        "text_size": PropDef("text_size", kind="any", setter=None, aliases=("textSize", "font_size")),
        "text_color": PropDef("text_color", kind="color", setter="setTextColor", aliases=("textColor", "color")),
        "max_lines": PropDef("max_lines", kind="int", setter="setMaxLines", aliases=("maxLines",)),
        "single_line": PropDef("single_line", kind="bool", setter="setSingleLine", aliases=("singleLine",)),
    }

    def __init__(self, *args, **props):
        if args:
            first = args[0]
            if isinstance(first, str) or _is_reactive_value(first):
                props.setdefault("text", first)
            else:
                raise TypeError(
                    "%s positional argument must be text or a reactive value"
                    % self.__class__.__name__
                )
        props.setdefault("text", "")
        if not any(k in props for k in ("text_color", "textColor", "color")):
            props["text_color"] = "@on_surface"
        super().__init__(**props)

    def _initialize_view_main(self):
        # Only exact built-ins. Keep custom construction, setters and all
        # unsupported prop combinations on the normal path.
        props = self._resolved
        cls = type(self)
        if "text" not in props or "text_color" not in props:
            return super()._initialize_view_main()
        if cls is TextView and props.keys() <= _LABEL_PROPS:
            create = _ViewFactory.label
            extra = ()
        elif cls is Button and props.keys() <= _BUTTON_PROPS and "background" in props:
            create = _ViewFactory.button
            extra = (color_jint(props["background"]),)
        elif cls is EditText and props.keys() <= _INPUT_PROPS:
            create = _ViewFactory.input
            hint = props.get("hint")
            if "hint" in props:
                hint = "" if hint is None else str(hint)
            extra = (hint,)
        else:
            return super()._initialize_view_main()
        text = props["text"]
        self._view = create(self._context_main(), "" if text is None else str(text),
                            color_jint(props["text_color"]), *extra)
        for name in ("width", "height", "margin", "weight", "layout_gravity"):
            if name in props:
                self._layout_props[name] = props[name]

    def _apply_prop_main(self, name, value, initial=False):
        view = self._view
        if view is None:
            return
        if name == "text":
            text = "" if value is None else str(value)
            if self._IS_EDITABLE:
                try:
                    current = str(view.getText())
                except Exception:
                    current = None
                if current == text:
                    return
                if initial:
                    view.setText(text)
                else:
                    _events.suppress_text(view, True)
                    try:
                        view.setText(text)
                    finally:
                        _events.suppress_text(view, False)
            else:
                view.setText(text)
                # Some bridges/apps do not propagate TextView.setText()'s
                # internal requestLayout() reliably through this call path;
                # force a re-measure so a longer label is not clipped.
                if not initial:
                    view.requestLayout()
                    view.invalidate()
            return
        if name == "text_size":
            view.setTextSize(jint(2), jfloat(sp_value(value)))
            return
        super()._apply_prop_main(name, value, initial)

    def text(self, value=_UNSET):
        if value is _UNSET:
            if self._view is not None:
                try:
                    return str(self._view.getText())
                except Exception:
                    pass
            return self._resolved.get("text", "")
        self.set_prop("text", value)
        return self

    def text_size(self, sp):
        self.set_prop("text_size", sp)
        return self

    def text_color(self, color):
        self.set_prop("text_color", color)
        return self

    def max_lines(self, lines):
        self.set_prop("max_lines", lines)
        return self

    def single_line(self, flag=True):
        self.set_prop("single_line", flag)
        return self

    def bind(self, state, fmt=str):
        def apply(value):
            self.set_prop("text", fmt(value))

        unsub = state.subscribe(apply)
        self._cleanup.append(unsub)
        apply(state.get() if hasattr(state, "get") else getattr(state, "value", state))
        return self


Text = TextView


class Button(TextView):
    _java_class_name = "android.widget.Button"

    def __init__(self, *args, **props):
        if not any(k in props for k in ("background", "background_color")):
            props["background"] = "@primary"
        if not any(k in props for k in ("text_color", "textColor", "color")):
            props["text_color"] = "@on_primary"
        super().__init__(*args, **props)


class EditText(TextView):
    _java_class_name = "android.widget.EditText"
    _IS_EDITABLE = True
    _OWN_PROPS = {
        **TextView._OWN_PROPS,
        "hint": PropDef("hint", kind="text", setter="setHint", aliases=("placeholder",)),
        "input_type": PropDef("input_type", kind="any", setter="setInputType", aliases=("inputType",)),
        "password": PropDef("password", kind="bool", setter=None),
    }

    def __init__(self, *args, field_key=None, **props):
        self._field_key = field_key
        if args:
            first = args[0]
            if isinstance(first, str) or _is_reactive_value(first):
                props.setdefault("text", first)
            else:
                raise TypeError("EditText positional argument must be text or reactive value")
        props.setdefault("text", "")
        super().__init__(**props)

    def _canonical_prop(self, name):
        if name in ("hint", "placeholder"):
            return "hint"
        if name in ("input_type", "inputType"):
            return "input_type"
        return super()._canonical_prop(name)

    def _apply_prop_main(self, name, value, initial=False):
        view = self._view
        if view is None:
            return
        if name == "input_type":
            view.setInputType(_input_type_value(value))
            return
        if name == "password":
            if value:
                view.setInputType(jint(0x00000081))
            elif hasattr(self, "_input_type") and self._input_type is not None:
                view.setInputType(self._input_type)
            return
        super()._apply_prop_main(name, value, initial)

    def hint(self, text):
        self.set_prop("hint", text)
        return self

    def input_type(self, itype):
        self.set_prop("input_type", itype)
        return self

    def password(self, flag=True):
        self.set_prop("password", flag)
        return self

    def on_text_change(self, callback):
        self.set_prop("on_text_change", callback)
        return self

    def bind_state(self, state):
        self.set_prop("text", state)
        self.set_prop("on_text_change", lambda value, s=state: s.set(value))
        return self


Input = EditText
PasswordInput = EditText


class FloatingActionButton(Button):
    def __init__(self, text="+", color="#0B5D56", size=56, on_click=None, **props):
        props.setdefault("width", size)
        props.setdefault("height", size)
        props.setdefault("text_color", "#FFFFFF")
        props.setdefault("text_size", 24)
        props.setdefault("gravity", "center")
        props.setdefault("background", color)
        if on_click is not None:
            props.setdefault("on_click", on_click)
        self._fab_size = size
        super().__init__(text, **props)

    def _apply_prop_main(self, name, value, initial=False):
        if name == "background" and self._view is not None:
            drawable = _GradientDrawable()
            drawable.setColor(color_jint(value))
            drawable.setCornerRadius(jfloat(dimension(self._fab_size) / 2.0))
            self._view.setBackground(drawable)
            return
        super()._apply_prop_main(name, value, initial)


class ImageView(Widget):
    _java_class_name = "android.widget.ImageView"
    _OWN_PROPS = {
        "image_resource": PropDef("image_resource", kind="int", setter="setImageResource", aliases=("src", "image")),
        "scale_type": PropDef("scale_type", kind="any", setter="setScaleType", aliases=("scaleType",)),
    }

    def _apply_prop_main(self, name, value, initial=False):
        view = self._view
        if view is None:
            return
        if name == "scale_type":
            if isinstance(value, str):
                view.setScaleType(_scale_type_enum(value))
            else:
                view.setScaleType(value)
            return
        super()._apply_prop_main(name, value, initial)

    def image_resource(self, res_id):
        self.set_prop("image_resource", res_id)
        return self

    def scale_type(self, stype):
        self.set_prop("scale_type", stype)
        return self


Image = ImageView


class CheckBox(TextView):
    _java_class_name = "android.widget.CheckBox"
    _OWN_PROPS = {
        **TextView._OWN_PROPS,
        "checked": PropDef("checked", kind="bool", setter="setChecked"),
    }

    def _normalize_event_value(self, event, raw):
        if event == "change":
            return _normalize_bool_event(raw)
        return super()._normalize_event_value(event, raw)

    def _bind_change_event_main(self, view):
        _events.bind_checked(view, self._key)

    def checked(self, value=_UNSET):
        if value is _UNSET:
            if self._view is not None:
                try:
                    return bool(self._view.isChecked())
                except Exception:
                    pass
            return bool(self._resolved.get("checked", False))
        self.set_prop("checked", value)
        return self

    def bind_checked(self, state):
        self.set_prop("checked", state)
        self.set_prop("on_checked_change", lambda value, s=state: s.set(bool(value)))
        return self

    def on_checked_change(self, callback):
        self.set_prop("on_checked_change", callback)
        return self


Checkbox = CheckBox


class Switch(CheckBox):
    _java_class_name = "android.widget.Switch"


class SeekBar(Widget):
    _java_class_name = "android.widget.SeekBar"
    _OWN_PROPS = {
        "max": PropDef("max", kind="int", setter="setMax"),
        "progress": PropDef("progress", kind="int", setter="setProgress"),
    }

    def _normalize_event_value(self, event, raw):
        if event == "change":
            return _normalize_int_event(raw)
        return super()._normalize_event_value(event, raw)

    def _bind_change_event_main(self, view):
        _events.bind_seekbar(view, self._key)

    def max(self, value=_UNSET):
        if value is _UNSET:
            if self._view is not None:
                try:
                    return int(self._view.getMax())
                except Exception:
                    pass
            return int(self._resolved.get("max", 100))
        self.set_prop("max", value)
        return self

    def progress(self, value=_UNSET):
        if value is _UNSET:
            if self._view is not None:
                try:
                    return int(self._view.getProgress())
                except Exception:
                    pass
            return int(self._resolved.get("progress", 0))
        self.set_prop("progress", value)
        return self

    def bind_progress(self, state):
        self.set_prop("progress", state)
        self.set_prop("on_seek_change", lambda value, s=state: s.set(int(value)))
        return self

    def on_seek_change(self, callback):
        self.set_prop("on_seek_change", callback)
        return self


Slider = SeekBar


class ProgressBar(Widget):
    _java_class_name = "android.widget.ProgressBar"
    _OWN_PROPS = {
        "max": PropDef("max", kind="int", setter="setMax"),
        "progress": PropDef("progress", kind="int", setter="setProgress"),
        "indeterminate": PropDef("indeterminate", kind="bool", setter="setIndeterminate"),
    }

    def __init__(self, *children, **props):
        self._horizontal = bool(props.pop("horizontal", False))
        super().__init__(*children, **props)

    def _create_view_main(self):
        ctx = self._context_main()
        if self._horizontal:
            try:
                return JavaClass("android.widget.ProgressBar")(
                    ctx, None, jint(16842872)
                )
            except Exception:
                pass
        return super()._create_view_main()

    def max(self, value=_UNSET):
        if value is _UNSET:
            if self._view is not None:
                try:
                    return int(self._view.getMax())
                except Exception:
                    pass
            return int(self._resolved.get("max", 100))
        self.set_prop("max", value)
        return self

    def progress(self, value=_UNSET):
        if value is _UNSET:
            if self._view is not None:
                try:
                    return int(self._view.getProgress())
                except Exception:
                    pass
            return int(self._resolved.get("progress", 0))
        self.set_prop("progress", value)
        return self

    def indeterminate(self, flag=True):
        self.set_prop("indeterminate", flag)
        return self

    def bind_progress(self, state):
        self.set_prop("progress", state)
        return self


Progress = ProgressBar
CircularProgress = ProgressBar


class RadioButton(CheckBox):
    _java_class_name = "android.widget.RadioButton"


class RadioGroup(Widget):
    _java_class_name = "android.widget.RadioGroup"
    _lp_kind = "linear"
    _allow_children = True
    _default_width = MATCH_PARENT
    _default_height = WRAP_CONTENT
    _OWN_PROPS = {
        "checked_id": PropDef("checked_id", kind="int", setter=None),
        "checked_index": PropDef("checked_index", kind="int", setter=None),
        "orientation": PropDef("orientation", kind="any", setter=None),
    }

    def __init__(self, *children, **props):
        orientation = props.get("orientation", "vertical")
        super().__init__(*children, **props)
        self._orientation_value = 0 if str(orientation).lower() in ("horizontal", "h") else 1

    def _create_view_main(self):
        view = super()._create_view_main()
        view.setOrientation(jint(self._orientation_value))
        return view

    def _attach_child_view_main(self, child_view, child):
        try:
            if int(child_view.getId()) == -1:
                child_view.setId(jint(int(JavaClass("android.view.View").generateViewId())))
        except Exception:
            pass
        index = self._children.index(child) if child in self._children else 0
        lp = self._child_lp_main(child, index)
        self._view.addView(child_view, lp)

    def _apply_prop_main(self, name, value, initial=False):
        if name == "orientation" and self._view is not None:
            self._orientation_value = 0 if str(value).lower() in ("horizontal", "h") else 1
            self._view.setOrientation(jint(self._orientation_value))
            return
        if name == "checked_index":
            self._apply_checked_index_main(int(value))
            return
        if name == "checked_id" and self._view is not None:
            self._view.check(jint(int(value)))
            return
        super()._apply_prop_main(name, value, initial)

    def _after_build_main(self):
        if "checked_index" in self._resolved:
            self._apply_checked_index_main(int(self._resolved["checked_index"]))

    def _apply_checked_index_main(self, index):
        for i, child in enumerate(self._children):
            view = getattr(child, "_view", None)
            if view is None:
                continue
            try:
                view.setChecked(bool(i == index))
            except Exception:
                pass

    def checked_index(self, value=_UNSET):
        if value is _UNSET:
            for i, child in enumerate(self._children):
                view = getattr(child, "_view", None)
                if view is not None:
                    try:
                        if bool(view.isChecked()):
                            return i
                    except Exception:
                        pass
            return int(self._resolved.get("checked_index", -1))
        self.set_prop("checked_index", value)
        return self

    def _bind_change_event_main(self, view):
        _events.bind_radio(view, self._key)

    def _normalize_event_value(self, event, raw):
        if event == "change":
            return _normalize_int_event(raw)
        return super()._normalize_event_value(event, raw)


class WebView(Widget):
    _java_class_name = "android.webkit.WebView"
    _default_width = MATCH_PARENT
    _default_height = MATCH_PARENT
    _OWN_PROPS = {
        "url": PropDef("url", kind="string", setter=None),
    }

    def _apply_prop_main(self, name, value, initial=False):
        if name == "url" and self._view is not None:
            if value:
                self._view.loadUrl(str(value))
            return
        super()._apply_prop_main(name, value, initial)


class ImageButton(Button):
    _java_class_name = "android.widget.ImageButton"


class Spinner(Widget):
    """Dropdown selection backed by ``android.widget.Spinner``.

    ``items`` is a list/tuple of display strings (or values converted with
    ``str``); ``selected_index`` is reactive-bindable and ``on_select`` /
    ``on_change`` receive the selected index.  ``bind_selected(State)`` keeps a
    State in sync in both directions.
    """

    _java_class_name = "android.widget.Spinner"
    _OWN_PROPS = {
        "items": PropDef("items", kind="any", setter=None),
        "selected_index": PropDef("selected_index", kind="int", setter=None, aliases=("selected",)),
    }

    def __init__(self, items=None, **props):
        if items is not None:
            props.setdefault("items", list(items))
        props.setdefault("items", [])
        props.setdefault("selected_index", 0)
        super().__init__(**props)
        self._suppress_select = False

    def _create_view_main(self):
        view = super()._create_view_main()
        self._apply_items_main(self._resolved.get("items", []))
        self._apply_selected_main(self._resolved.get("selected_index", 0))
        return view

    def _apply_items_main(self, items):
        view = self._view
        if view is None:
            return
        values = list(items or [])
        arr = JavaClass("java.util.ArrayList")()
        for item in values:
            arr.add(str(item))
        layout = JavaClass("android.R$layout")
        adapter = JavaClass("android.widget.ArrayAdapter")(
            self._context_main(),
            jint(int(layout.simple_spinner_item)),
            arr,
        )
        adapter.setDropDownViewResource(jint(int(layout.simple_spinner_dropdown_item)))
        self._suppress_select = True
        try:
            view.setAdapter(adapter)
        finally:
            self._suppress_select = False

    def _apply_selected_main(self, index):
        view = self._view
        if view is None:
            return
        try:
            pos = int(index)
        except Exception:
            pos = 0
        count = int(view.getCount()) if hasattr(view, "getCount") else 0
        if count > 0:
            pos = max(0, min(pos, count - 1))
        self._suppress_select = True
        try:
            view.setSelection(jint(pos))
        finally:
            self._suppress_select = False

    def _apply_prop_main(self, name, value, initial=False):
        view = self._view
        if view is None:
            return
        if name == "items":
            self._apply_items_main(value)
            return
        if name == "selected_index":
            self._apply_selected_main(value)
            return
        super()._apply_prop_main(name, value, initial)

    def _normalize_event_value(self, event, raw):
        if event == "change":
            return _normalize_int_event(raw)
        return super()._normalize_event_value(event, raw)

    def _bind_change_event_main(self, view):
        _events.bind_item_selected(view, self._key)

    def items(self, value=_UNSET):
        if value is _UNSET:
            return list(self._resolved.get("items", []))
        self.set_prop("items", value)
        return self

    def selected_index(self, value=_UNSET):
        if value is _UNSET:
            if self._view is not None:
                try:
                    return int(self._view.getSelectedItemPosition())
                except Exception:
                    pass
            return int(self._resolved.get("selected_index", 0))
        self.set_prop("selected_index", value)
        return self

    def bind_selected(self, state):
        self.set_prop("selected_index", state)

        def on_change(value):
            if not self._suppress_select:
                state.set(int(value))

        self.set_prop("on_change", on_change)
        return self

    def on_select(self, callback):
        self.set_prop("on_select", callback)
        return self


Dropdown = Spinner


class Chip(TextView):
    """Pill-styled label/action with theme-aware rounded background."""

    _OWN_PROPS = {
        **TextView._OWN_PROPS,
        "checked": PropDef("checked", kind="bool", setter=None),
        "radius": PropDef("radius", kind="dimension", setter=None),
    }

    def __init__(self, *args, **props):
        if not any(k in props for k in ("text_color", "textColor", "color")):
            props["text_color"] = "@on_secondary_container"
        props.setdefault("padding", "12dp 6dp")
        props.setdefault("radius", 16)
        props.setdefault("checked", False)
        super().__init__(*args, **props)

    def _apply_prop_main(self, name, value, initial=False):
        if self._view is None:
            return
        if name in ("checked", "radius", "background", "background_color", "text_color"):
            self._apply_chip_style_main()
            return
        super()._apply_prop_main(name, value, initial)

    def _apply_chip_style_main(self):
        view = self._view
        if view is None:
            return
        checked = bool(self._resolved.get("checked", False))
        raw_bg = self._plain.get("background", self._plain.get("background_color"))
        if raw_bg is None:
            raw_bg = "@primary" if checked else "@secondary_container"
        raw_fg = self._plain.get("text_color", self._plain.get("textColor", self._plain.get("color")))
        if raw_fg is None:
            raw_fg = "@on_primary" if checked else "@on_secondary_container"
        drawable = _GradientDrawable()
        drawable.setShape(jint(0))
        radius = self._resolved.get("radius", 16)
        try:
            drawable.setCornerRadius(jfloat(float(dimension(radius))))
        except Exception:
            pass
        drawable.setColor(color_jint(raw_bg))
        try:
            view.setBackground(drawable)
        except Exception:
            pass
        try:
            view.setTextColor(color_jint(raw_fg))
        except Exception:
            pass

    def checked(self, value=_UNSET):
        if value is _UNSET:
            return bool(self._resolved.get("checked", False))
        self.set_prop("checked", bool(value))
        return self


class RatingBar(Widget):
    """Star rating control."""

    _java_class_name = "android.widget.RatingBar"
    _OWN_PROPS = {
        "rating": PropDef("rating", kind="float", setter=None),
        "num_stars": PropDef("num_stars", kind="int", setter=None, aliases=("numStars",)),
        "step_size": PropDef("step_size", kind="float", setter=None, aliases=("stepSize",)),
        "is_indicator": PropDef("is_indicator", kind="bool", setter=None),
    }

    def _normalize_event_value(self, event, raw):
        if event == "change":
            try:
                return float(raw)
            except Exception:
                return 0.0
        return super()._normalize_event_value(event, raw)

    def _bind_change_event_main(self, view):
        _events.bind_ratingbar(view, self._key)

    def _apply_prop_main(self, name, value, initial=False):
        view = self._view
        if view is None:
            return
        if name == "rating":
            view.setRating(jfloat(float(value)))
            return
        if name == "num_stars":
            view.setNumStars(jint(int(value)))
            return
        if name == "step_size":
            view.setStepSize(jfloat(float(value)))
            return
        if name == "is_indicator":
            view.setIsIndicator(bool(value))
            return
        super()._apply_prop_main(name, value, initial)

    def rating(self, value=_UNSET):
        if value is _UNSET:
            if self._view is not None:
                try:
                    return float(self._view.getRating())
                except Exception:
                    pass
            return float(self.get_prop("rating", 0.0) or 0.0)
        self.set_prop("rating", value)
        return self

    def on_rating_change(self, callback):
        self.set_prop("on_change", callback)
        return self


class NumberPicker(Widget):
    """Native wheel picker for bounded integers."""

    _java_class_name = "android.widget.NumberPicker"
    _OWN_PROPS = {
        "value": PropDef("value", kind="int", setter=None),
        "min_value": PropDef("min_value", kind="int", setter=None, aliases=("minValue",)),
        "max_value": PropDef("max_value", kind="int", setter=None, aliases=("maxValue",)),
        "wrap_selector": PropDef("wrap_selector", kind="bool", setter=None),
        "descendant_focusability": PropDef(
            "descendant_focusability", kind="int", setter=None
        ),
    }

    def _normalize_event_value(self, event, raw):
        if event == "change":
            return _normalize_int_event(raw)
        return super()._normalize_event_value(event, raw)

    def _bind_change_event_main(self, view):
        _events.bind_numberpicker(view, self._key)

    def _apply_bounds(self, view):
        lo = self._resolved.get("min_value")
        hi = self._resolved.get("max_value")
        try:
            if lo is not None:
                view.setMinValue(jint(int(lo)))
            if hi is not None:
                view.setMaxValue(jint(int(hi)))
        except Exception:
            pass

    def _apply_prop_main(self, name, value, initial=False):
        view = self._view
        if view is None:
            return
        if name in ("min_value", "max_value"):
            self._apply_bounds(view)
            return
        if name == "value":
            if initial:
                self._apply_bounds(view)
            try:
                view.setValue(jint(int(value)))
            except Exception:
                traceback.print_exc()
            return
        if name == "wrap_selector":
            try:
                view.setWrapSelectorWheel(jboolean(bool(value)))
            except Exception:
                pass
            return
        if name == "descendant_focusability":
            try:
                view.setDescendantFocusability(jint(int(value)))
            except Exception:
                pass
            return
        super()._apply_prop_main(name, value, initial)

    def value(self, value=_UNSET):
        if value is _UNSET:
            if self._view is not None:
                try:
                    return int(self._view.getValue())
                except Exception:
                    pass
            return int(self.get_prop("value", 0) or 0)
        self.set_prop("value", value)
        return self

    def on_value_change(self, callback):
        self.set_prop("on_change", callback)
        return self


class RichText(TextView):
    """TextView that renders a small subset of Android Html markup."""

    def _apply_prop_main(self, name, value, initial=False):
        if name == "text" and self._view is not None:
            text = "" if value is None else str(value)
            try:
                spanned = JavaClass("android.text.Html").fromHtml(text)
                self._view.setText(spanned)
                self._view.requestLayout()
                self._view.invalidate()
                return
            except Exception:
                traceback.print_exc()
        super()._apply_prop_main(name, value, initial)


class SearchBar(EditText):
    """EditText styled as a lightweight search input."""

    def __init__(self, *args, **props):
        props.setdefault("hint", "Search")
        props.setdefault("single_line", True)
        super().__init__(*args, **props)
