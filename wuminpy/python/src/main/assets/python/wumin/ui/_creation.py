"""Shared built-in view factory rules. Validate before converting any values."""

from .props import color_int, dimension, margins_tuple, sp_value, text_value

# Leaf tags are shared by PythonViewFactory.appendLeaves and appendTree.
LABEL, BUTTON, INPUT, SPACER = range(4)
SIZE = frozenset(("width", "height"))
TEXT = frozenset(("text", "text_color"))
LAYOUT = ("width", "height", "margin", "weight", "layout_gravity")
_STYLE = frozenset(("text_size", "padding"))
BATCH_PROPS = (SIZE | TEXT, SIZE | TEXT | {"background"}, SIZE | TEXT | {"hint"}, SIZE)
TEXT_RUN_PROPS = BATCH_PROPS[LABEL] | _STYLE | {"margin"}
_LAYOUT = frozenset(LAYOUT)
PLAIN_LABEL = BATCH_PROPS[LABEL] | _LAYOUT
SINGLE_PROPS = (PLAIN_LABEL | _STYLE | {"background"},
                BATCH_PROPS[BUTTON] | _LAYOUT, BATCH_PROPS[INPUT] | _LAYOUT)

CARD_DEFAULTS = (("radius", 8), ("card_color", None),
                 ("stroke_color", "#14000000"), ("stroke_width", 1))
CARD_STYLE = frozenset(name for name, _ in CARD_DEFAULTS) | {"background"}
TREE_CONTAINER_PROPS = SIZE | {"padding", "spacing", "orientation"}
TREE_CARD_PROPS = TREE_CONTAINER_PROPS | CARD_STYLE
NO_PADDING = (0, 0, 0, 0)
DEFAULT_SIZE = float("nan")


def leaf_kind(widget, allowed):
    # Do not inherit a factory shortcut from a base class. Subclasses can
    # override constructors or setters even if their property names match.
    kind = type(widget).__dict__.get("_factory_kind")
    if kind is None:
        return None
    props = widget._resolved
    if not props.keys() <= allowed[kind]:
        return None
    if kind != SPACER and ("text" not in props or "text_color" not in props):
        return None
    if kind == BUTTON and "background" not in props:
        return None
    return kind


def can_append(widget, parent):
    return (widget._parent is parent and widget._view is None and not widget._disposed
            and not widget._events and not widget._layout_props)


def can_batch_text(widget):
    return (type(widget).__dict__.get("_factory_kind") == LABEL
            and not widget._events and not widget._disposed and widget._view is None
            and widget._resolved.keys() <= TEXT_RUN_PROPS)


def leaf_values(kind, props):
    """Return text, signed foreground/background ARGB and optional input hint."""
    if kind == SPACER:
        return None, 0, 0, None
    text = text_value(props["text"])
    color = color_int(props["text_color"])
    background = color_int(props["background"]) if "background" in props else 0
    hint = text_value(props["hint"]) if kind == INPUT and "hint" in props else None
    return text, color, background, hint


def label_style(props):
    size = sp_value(props["text_size"]) if "text_size" in props else DEFAULT_SIZE
    padding = margins_tuple(props["padding"]) if "padding" in props else NO_PADDING
    return size, padding


def card_style(props):
    fill = props["card_color"]
    if fill is None:
        fill = props.get("background", "#FFFFFFFF")
    stroke = props["stroke_width"]
    width = int(dimension(stroke)) if stroke else 0
    return (int(dimension(props["radius"])), color_int(fill), width,
            color_int(props["stroke_color"]) if width > 0 else 0)
