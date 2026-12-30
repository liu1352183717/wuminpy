"""Unified property definitions and value converters for wumin.ui.

Property names are shared by the Python API, XML loader and (eventually) the
editor completion/formatting tools.  Each property has one canonical name,
type metadata, optional aliases and a mapping to the Android setter used by
the widget.
"""

import dataclasses
import re
from collections.abc import Callable

from wumin.jtypes import jfloat, jint

MATCH_PARENT = -1
MATCH = MATCH_PARENT
FILL_PARENT = MATCH_PARENT
WRAP_CONTENT = -2
WRAP = WRAP_CONTENT

VISIBLE = 0
INVISIBLE = 4
GONE = 8

_NAMED_COLORS = {
    "transparent": 0x00000000,
    "black": 0xFF000000,
    "white": 0xFFFFFFFF,
    "red": 0xFFFF0000,
    "green": 0xFF00FF00,
    "blue": 0xFF0000FF,
    "gray": 0xFF808080,
    "grey": 0xFF808080,
}


def parse_color(value):
    """Parse ``#RGB`` / ``#RRGGBB`` / ``#AARRGGBB``, named colors or int -> ARGB int."""
    if isinstance(value, bool):
        raise ValueError("color cannot be a bool")
    if isinstance(value, int):
        return value & 0xFFFFFFFF
    if isinstance(value, str):
        cached = _COLOR_CACHE.get(value)
        if cached is not None:
            return cached
        stripped = value.strip()
        if stripped.startswith("@") and "/" not in stripped:
            from .theme import get_theme

            return get_theme().resolve_color(stripped)
        text = value.strip().lower()
        result = _NAMED_COLORS.get(text)
        if result is None and text.startswith("#"):
            body = text[1:]
            try:
                if len(body) == 3:
                    result = 0xFF000000 | int("".join(c * 2 for c in body), 16)
                elif len(body) == 4:
                    result = int("".join(c * 2 for c in body), 16)
                elif len(body) == 6:
                    result = 0xFF000000 | int(body, 16)
                elif len(body) == 8:
                    result = int(body, 16)
            except ValueError:
                result = None
        if result is not None:
            if len(_COLOR_CACHE) >= _CACHE_LIMIT:
                _COLOR_CACHE.clear()
            _COLOR_CACHE[value] = result
            return result
        # Named Android color resource (e.g. @color/foo) is resolved by XML loader.
    raise ValueError("Invalid color: %r" % (value,))


def color_int(value):
    argb = parse_color(value)
    return argb - 0x100000000 if argb >= 0x80000000 else argb


def color_jint(value):
    return jint(color_int(value))


_DIM_RE = re.compile(r"^\s*(-?\d+(?:\.\d+)?)\s*(dp|dip|px|sp)?\s*$", re.IGNORECASE)
# 属性批量构建时同一批字符串（"16dp"、"#fff" 等）会被反复解析，缓存解析结果。
_DIM_PARSE_CACHE: dict[tuple, tuple] = {}
_COLOR_CACHE: dict[str, int] = {}
_SIZE_CACHE: dict[str, int] = {}
_CACHE_LIMIT = 512
# 首次调用时缓存 host.dp / host.sp 引用，避免每次换算都走一次延迟 import。
_DP_FN = None
_SP_FN = None


def _parse_dim_string(value, default_unit):
    key = (value, default_unit)
    parsed = _DIM_PARSE_CACHE.get(key)
    if parsed is not None:
        return parsed
    m = _DIM_RE.match(value)
    if not m:
        raise ValueError("Invalid dimension: %r" % (value,))
    parsed = (float(m.group(1)), (m.group(2) or default_unit).lower())
    if len(_DIM_PARSE_CACHE) >= _CACHE_LIMIT:
        _DIM_PARSE_CACHE.clear()
    _DIM_PARSE_CACHE[key] = parsed
    return parsed


def dimension(value, default_unit="dp"):
    """Convert a length to pixels.  Numbers are in *default_unit* (dp)."""
    if isinstance(value, bool):
        raise ValueError("dimension cannot be a bool")
    if isinstance(value, int):
        return _px_from(float(value), default_unit)
    if isinstance(value, float):
        return _px_from(value, default_unit)
    if isinstance(value, str):
        stripped = value.strip()
        if stripped.startswith("@") and "/" not in stripped:
            from .theme import get_theme

            return int(get_theme().resolve_dimension(stripped, default_unit))
        number, unit = _parse_dim_string(value, default_unit)
        return _px_from(number, unit)
    raise ValueError("Invalid dimension: %r" % (value,))


def _px_from(number, unit):
    global _DP_FN, _SP_FN
    if unit == "px":
        return int(round(number))
    if unit == "sp":
        fn = _SP_FN
        if fn is None:
            from .host import sp as fn

            _SP_FN = fn
        return fn(number)
    fn = _DP_FN
    if fn is None:
        from .host import dp as fn

        _DP_FN = fn
    return fn(number)


def sp_value(value):
    """Sp value as float (TextView.setTextSize takes sp floats)."""
    if isinstance(value, (int, float)) and not isinstance(value, bool):
        return float(value)
    if isinstance(value, str):
        stripped = value.strip()
        if stripped.startswith("@") and "/" not in stripped:
            from .theme import get_theme

            return float(get_theme().resolve_sp(stripped))
        number, unit = _parse_dim_string(value, "sp")
        if unit == "sp":
            return float(number)
        if unit:
            from .host import get_host

            px = _px_from(number, unit)
            host = get_host()
            return px / (host.scaled_density or 1.0)
    raise ValueError("Invalid sp value: %r" % (value,))


def size_value(value):
    """Width/height value -> pixels, MATCH_PARENT or WRAP_CONTENT."""
    if isinstance(value, str):
        cached = _SIZE_CACHE.get(value)
        if cached is not None:
            return cached
        low = value.strip().lower()
        result = None
        if low in ("match", "match_parent", "fill", "fill_parent"):
            result = MATCH_PARENT
        elif low in ("wrap", "wrap_content"):
            result = WRAP_CONTENT
        if result is not None:
            if len(_SIZE_CACHE) >= _CACHE_LIMIT:
                _SIZE_CACHE.clear()
            _SIZE_CACHE[value] = result
            return result
    if isinstance(value, (int, float)) and not isinstance(value, bool):
        if float(value) == MATCH_PARENT:
            return MATCH_PARENT
        if float(value) == WRAP_CONTENT:
            return WRAP_CONTENT
    return dimension(value)


def gravity_value(value):
    if isinstance(value, bool):
        raise ValueError("gravity cannot be a bool")
    if isinstance(value, int):
        return jint(value)
    if isinstance(value, str):
        flags = {
            "left": 0x03,
            "right": 0x05,
            "top": 0x30,
            "bottom": 0x50,
            "start": 0x00800003,
            "end": 0x00800005,
            "center": 0x11,
            "center_horizontal": 0x01,
            "center_vertical": 0x10,
            "fill": 0x77,
            "fill_horizontal": 0x07,
            "fill_vertical": 0x70,
            "clip_vertical": 0x80,
            "clip_horizontal": 0x100,
        }
        total = 0
        parts = [p for p in re.split(r"[|,\s]+", value.strip().lower()) if p]
        if not parts:
            raise ValueError("Invalid gravity: %r" % (value,))
        for part in parts:
            if part not in flags:
                raise ValueError("Invalid gravity: %r" % (value,))
            total |= flags[part]
        return jint(total)
    raise ValueError("Invalid gravity: %r" % (value,))


def visibility_value(value):
    return jint(visibility_int(value))


def visibility_int(value):
    """Return the Android constant directly for primitive-array batches."""
    if isinstance(value, bool):
        return VISIBLE if value else GONE
    if isinstance(value, int) and value in (VISIBLE, INVISIBLE, GONE):
        return int(value)
    if isinstance(value, str):
        low = value.strip().lower()
        if low in ("visible", "show", "1", "true"):
            return VISIBLE
        if low in ("invisible", "hidden"):
            return INVISIBLE
        if low in ("gone", "none", "hide", "0", "false"):
            return GONE
    raise ValueError("Invalid visibility: %r" % (value,))


def margins_tuple(value):
    """Normalize margin/padding shorthand -> (l, t, r, b) in px.

    Accepted: number | "1" / "8,16" / "1 2 3 4" (l t r b) |
    (h, v) | (l, t, r, b) | dict with left/top/right/bottom.
    """
    if value is None:
        return (0, 0, 0, 0)
    if isinstance(value, bool):
        raise ValueError("margin/padding cannot be a bool")
    if isinstance(value, str):
        parts = value.replace(",", " ").split()
        if len(parts) == 1:
            px = dimension(parts[0])
            return (px, px, px, px)
        if len(parts) == 2:
            h = dimension(parts[0])
            v = dimension(parts[1])
            return (h, v, h, v)
        if len(parts) == 4:
            return tuple(dimension(p) for p in parts)
        raise ValueError("Invalid margin/padding: %r" % (value,))
    if isinstance(value, (int, float)):
        px = dimension(value)
        return (px, px, px, px)
    if isinstance(value, dict):
        get = lambda *keys: dimension(next((value[k] for k in keys if k in value), 0))
        return (get("left", "start"), get("top"), get("right", "end"), get("bottom"))
    if isinstance(value, (list, tuple)):
        if len(value) == 1:
            px = dimension(value[0])
            return (px, px, px, px)
        if len(value) == 2:
            h = dimension(value[0])
            v = dimension(value[1])
            return (h, v, h, v)
        if len(value) == 4:
            return tuple(dimension(v) for v in value)
    raise ValueError("Invalid margin/padding: %r" % (value,))


# ---------------------------------------------------------------------------
# Property registry
# ---------------------------------------------------------------------------

def text_value(value):
    return "" if value is None else str(value)


CONVERTERS = {
    "color": lambda value, widget: color_jint(value),
    "sp": lambda value, widget: sp_value(value),
    "dimension": lambda value, widget: jint(dimension(value)),
    "size": lambda value, widget: jint(size_value(value)),
    "gravity": lambda value, widget: gravity_value(value),
    "visibility": lambda value, widget: visibility_value(value),
    "bool": lambda value, widget: bool(value),
    "int": lambda value, widget: jint(int(value)),
    "float": lambda value, widget: jfloat(float(value)),
    "text": lambda value, widget: text_value(value),
    "string": lambda value, widget: None if value is None else str(value),
    "any": lambda value, widget: value,
}


@dataclasses.dataclass(frozen=True)
class PropDef:
    name: str
    kind: str = "any"
    setter: str | None = None
    getter: str | None = None
    aliases: tuple = ()
    default: object = None
    converter: Callable[[object, object], object] | None = None
    xml_names: tuple = ()

    def convert(self, value, widget):
        if self.converter is not None:
            return self.converter(value, widget)
        conv = CONVERTERS.get(self.kind)
        return conv(value, widget) if conv is not None else value


# Common structural properties are handled by view.Widget itself; the entries
# here exist so XML/editors can introspect names and types.
BASE_PROPS: dict[str, PropDef] = {
    "width": PropDef("width", kind="size"),
    "height": PropDef("height", kind="size"),
    "min_width": PropDef("min_width", kind="size", setter="setMinimumWidth"),
    "min_height": PropDef("min_height", kind="size", setter="setMinimumHeight"),
    "max_width": PropDef("max_width", kind="int", setter="setMaxWidth"),
    "max_height": PropDef("max_height", kind="int", setter="setMaxHeight"),
    "padding": PropDef("padding", kind="any"),
    "margin": PropDef("margin", kind="any", aliases=("layout_margin",)),
    "background": PropDef("background", kind="color", aliases=("background_color", "bg")),
    "alpha": PropDef("alpha", kind="float", setter="setAlpha"),
    "elevation": PropDef("elevation", kind="dimension", setter="setElevation"),
    "visibility": PropDef("visibility", kind="visibility", aliases=("visible",)),
    "enabled": PropDef("enabled", kind="bool", setter="setEnabled"),
    "gravity": PropDef("gravity", kind="gravity"),
    "layout_gravity": PropDef("layout_gravity", kind="gravity"),
    "weight": PropDef("weight", kind="float"),
    "selected": PropDef("selected", kind="bool", setter="setSelected"),
    "focusable": PropDef("focusable", kind="bool", setter="setFocusable"),
    "clickable": PropDef("clickable", kind="bool", setter="setClickable"),
    "content_description": PropDef("content_description", kind="string", setter="setContentDescription"),
    "rotation": PropDef("rotation", kind="float", setter="setRotation"),
    "rotation_x": PropDef("rotation_x", kind="float", setter="setRotationX"),
    "rotation_y": PropDef("rotation_y", kind="float", setter="setRotationY"),
    "scale_x": PropDef("scale_x", kind="float", setter="setScaleX"),
    "scale_y": PropDef("scale_y", kind="float", setter="setScaleY"),
    "translation_x": PropDef("translation_x", kind="dimension", setter="setTranslationX"),
    "translation_y": PropDef("translation_y", kind="dimension", setter="setTranslationY"),
}

_EVENT_PROPS = {
    "on_click",
    "on_long_click",
    "on_change",
    "on_text_change",
    "on_focus",
    "on_select",
    "on_long_press",
}

_RESERVED_PROPS = _EVENT_PROPS | {"key", "children"}

# widget-specific property tables, keyed by canonical widget type name
WIDGET_PROPS: dict[str, dict[str, PropDef]] = {}


PLACEMENT_PROPS: dict[str, PropDef] = {
    name: PropDef(name, kind="any", setter=None)
    for name in (
        "align_parent_left", "align_parent_right", "align_parent_top", "align_parent_bottom",
        "align_parent_start", "align_parent_end", "center_horizontal", "center_vertical",
        "center_in_parent", "to_left_of", "to_right_of", "to_start_of", "to_end_of",
        "above", "below", "align_left", "align_right", "align_top", "align_bottom",
        "align_start", "align_end", "align_baseline",
    )
}
for _pname, _pdef in PLACEMENT_PROPS.items():
    BASE_PROPS.setdefault(_pname, _pdef)

def _property_index(*tables):
    """Subclass first, explicit names before aliases within each class."""
    index = {}
    for table in tables:
        if not table:
            continue
        for name, spec in table.items():
            index.setdefault(name, spec)
        for spec in table.values():
            for alias in spec.aliases:
                index.setdefault(alias, spec)
            for alias in spec.xml_names:
                index.setdefault(alias, spec)
    return index


def register_widget_props(type_name, mapping):
    """Register property defs for a widget type (name -> PropDef)."""
    table = WIDGET_PROPS.setdefault(type_name, {})
    for key, spec in mapping.items():
        if isinstance(spec, PropDef):
            table[key] = spec
            for alias in spec.aliases:
                table.setdefault(alias, spec)
        else:
            # shorthand: setter method name
            table[key] = PropDef(key, kind="any", setter=spec)
    WIDGET_PROPS[type_name] = _property_index(table)
    return table


def lookup_prop(type_names, name):
    """Look up a property def by widget type names (subclass first) or base."""
    for tname in type_names:
        table = WIDGET_PROPS.get(tname)
        if table and name in table:
            return table[name]
    spec = BASE_PROPS.get(name)
    if spec is not None and name in spec.aliases:
        pass
    if spec is not None:
        return spec
    # alias lookup in base
    for candidate in BASE_PROPS.values():
        if name in candidate.aliases:
            return candidate
    return None


def is_event_prop(name):
    return name in _EVENT_PROPS


def is_reserved_prop(name):
    return name in _RESERVED_PROPS


def parse_margins(value):
    return margins_tuple(value)
