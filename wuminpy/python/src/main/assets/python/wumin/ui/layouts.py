"""Layout widgets for the unified wumin.ui framework (stage 2).

These are thin wrappers around real Android ViewGroups.  Layout parameters for
LinearLayout / FrameLayout / RelativeLayout are produced on the main thread in
``_child_lp_main`` so that margins, weight, layout_gravity and relative rules
work exactly like native Android.
"""

from wumin.bridge import JavaClass
from wumin.jtypes import jfloat, jint, jfloat_array, jint_array, jobject_array

from .props import (
    MATCH_PARENT,
    WRAP_CONTENT,
    PropDef,
    color_int,
    color_jint,
    dimension,
    gravity_value,
    margins_tuple,
    sp_value,
)
from . import build_stats as _stats
from .view import Widget, _ViewFactory, _WIDGETS, get_widget_by_key, register_widget_key

_LP_CLASS = {
    "linear": JavaClass("android.widget.LinearLayout$LayoutParams"),
    "frame": JavaClass("android.widget.FrameLayout$LayoutParams"),
    "relative": JavaClass("android.widget.RelativeLayout$LayoutParams"),
    "view": JavaClass("android.view.ViewGroup$LayoutParams"),
}
_GradientDrawable = JavaClass("android.graphics.drawable.GradientDrawable")

# RelativeLayout rule verbs (stable public constants from RelativeLayout).
_RELATIVE_RULES = {
    "align_parent_left": 9,
    "align_parent_right": 11,
    "align_parent_top": 10,
    "align_parent_bottom": 12,
    "align_parent_start": 20,
    "align_parent_end": 21,
    "center_horizontal": 14,
    "center_vertical": 15,
    "center_in_parent": 13,
    "to_left_of": 0,
    "to_right_of": 1,
    "to_start_of": 16,
    "to_end_of": 17,
    "above": 2,
    "below": 3,
    "align_left": 5,
    "align_right": 7,
    "align_top": 6,
    "align_bottom": 8,
    "align_start": 18,
    "align_end": 19,
    "align_baseline": 4,
}


def _index_of(parent, child):
    try:
        return parent._children.index(child)
    except ValueError:
        return 0


def make_lp_for_parent(parent, child):
    """Create the correct LayoutParams instance for ``child`` under ``parent``."""
    kind = getattr(parent, "_lp_kind", "view")
    width, height = child._layout_size()
    cls = _LP_CLASS.get(kind, _LP_CLASS["view"])
    return cls(jint(width), jint(height)), kind


def _resolve_target_id(parent, value):
    if value is None or value is False:
        return None
    if isinstance(value, bool):
        return -1  # RelativeLayout.TRUE
    if isinstance(value, int):
        return value
    if isinstance(value, Widget):
        target = value
    else:
        text = str(value)
        if text.startswith("@id/"):
            text = text[4:]
        target = get_widget_by_key(text)
        if target is None:
            for w in _WIDGETS.values():
                if w is not None and w._key == text and _is_descendant(w, parent):
                    target = w
                    break
    if target is None or target._view is None:
        return None
    view = target._view
    view_id = int(view.getId())
    if view_id == -1:
        view_id = int(_View.generateViewId())
        view.setId(jint(view_id))
    return view_id


def _is_descendant(widget, parent):
    cur = widget._parent
    while cur is not None:
        if cur is parent:
            return True
        cur = cur._parent
    return False


def apply_placement_rules(lp, parent, child):
    """Apply RelativeLayout placement props stored in child._layout_props."""
    applied = False
    for prop_name, verb in _RELATIVE_RULES.items():
        if prop_name not in child._layout_props:
            continue
        raw = child._layout_props[prop_name]
        if raw is None:
            continue
        if verb in (9, 10, 11, 12, 13, 14, 15, 20, 21):
            if raw is True or raw == 1 or str(raw).lower() == "true":
                lp.addRule(jint(verb), jint(-1))
                applied = True
            continue
        target = _resolve_target_id(parent, raw)
        if target is not None:
            lp.addRule(jint(verb), jint(target))
            applied = True
    return applied


_TEXT_BATCH_MIN = 8
_TEXT_BATCH_PROPS = frozenset((
    "text", "text_color", "text_size", "width", "height", "padding", "margin",
))


def _append_texts_main(parent, children):
    first = children[0]
    color = first._resolved["text_color"]
    if (isinstance(color, (str, int)) and all(
            child._resolved.keys() == {"text", "text_color"}
            and not child._layout_props and child._resolved["text_color"] == color
            for child in children)):
        values = (child._resolved["text"] for child in children)
        labels = ["" if v is None else str(v) for v in values]
        width, height = first._layout_size()
        views = JavaClass("com.wumin.ui.PythonTextBatch").appendPlain(
            parent._view, jobject_array(labels, "java.lang.String"), color_jint(color),
            jint(width), jint(height), jint(parent._spacing_px),
        )
    else:
        views = _append_styled_texts_main(parent, children)
    _stats.record_batch_call(len(children))
    for child, view in zip(children, views, strict=True):
        _stats.record_widget(type(child).__name__)
        child._view = view
        child._mounted = True
        register_widget_key(child._key, child)


def _append_styled_texts_main(parent, children):
    labels, colors, sizes, widths, heights = [], [], [], [], []
    paddings, margins = [], []
    for child in children:
        props = child._resolved
        value = props["text"]
        labels.append("" if value is None else str(value))
        colors.append(color_int(props["text_color"]))
        sizes.append(sp_value(props["text_size"]) if "text_size" in props else float("nan"))
        width, height = child._layout_size()
        widths.append(width)
        heights.append(height)
        padding = props.get("padding")
        paddings.extend(margins_tuple(padding) if padding is not None else (0, 0, 0, 0))
        margins.extend(child._margins())
    return JavaClass("com.wumin.ui.PythonTextBatch").append(
        parent._view, jobject_array(labels, "java.lang.String"), jint_array(colors),
        jfloat_array(sizes), jint_array(widths), jint_array(heights),
        jint_array(paddings), jint_array(margins), jint(parent._spacing_px),
    )


class LinearLayoutBase(Widget):
    _java_class_name = "android.widget.LinearLayout"
    _lp_kind = "linear"
    _allow_children = True
    _default_width = MATCH_PARENT
    _default_height = WRAP_CONTENT
    _ORIENTATION_DEFAULT = "vertical"
    _OWN_PROPS = {
        "orientation": PropDef("orientation", kind="any", setter=None),
        "spacing": PropDef("spacing", kind="dimension", setter=None, aliases=("gap",)),
    }

    def __init__(self, *children, **props):
        orientation = props.get("orientation", self._ORIENTATION_DEFAULT)
        spacing = props.get("spacing", props.get("gap", 0))
        super().__init__(*children, **props)
        self._orientation_value = self._norm_orientation(orientation)
        self._spacing_px = dimension(spacing) if spacing else 0

    @staticmethod
    def _norm_orientation(value):
        if isinstance(value, (int, float)) and not isinstance(value, bool):
            return "horizontal" if int(value) == 0 else "vertical"
        text = str(value).strip().lower()
        if text in ("horizontal", "h", "0", "row"):
            return "horizontal"
        return "vertical"

    def _create_view_main(self):
        if type(self) in (Column, Row, Card):
            return _ViewFactory.linear(self._context_main(),
                                       jint(0 if self._orientation_value == "horizontal" else 1))
        view = super()._create_view_main()
        view.setOrientation(jint(0 if self._orientation_value == "horizontal" else 1))
        return view

    def _build_children_main(self, children):
        if len(children) < _TEXT_BATCH_MIN or not type(self).__dict__.get("_batch_text_runs"):
            if type(self).__dict__.get("_batch_text_runs") and children:
                _stats.record_short_run(len(children))
            return super()._build_children_main(children)
        from .widgets import TextView

        # Preserve custom construction, event listeners and layout rules.
        start = 0
        for index, child in enumerate(children):
            if (type(child) is TextView and not child._events and not child._disposed
                    and child._view is None and child._resolved.keys() <= _TEXT_BATCH_PROPS):
                continue
            if type(child) is TextView:
                if child._events:
                    _stats.record_fallback("events")
                elif child._disposed:
                    _stats.record_fallback("disposed")
                elif child._view is not None:
                    _stats.record_fallback("prebuilt")
                else:
                    extra = child._resolved.keys() - _TEXT_BATCH_PROPS
                    reason = "unsupported_props" if extra else "fallback"
                    _stats.record_fallback(reason)
                    for prop in extra:
                        _stats.record_fallback("unsupported_props", prop)
            self._build_labels_main(children[start:index])
            child._build_tree_main(self)
            self._attach_child_view_main(child._view, child)
            start = index + 1
        self._build_labels_main(children[start:])

    def _build_labels_main(self, children):
        if len(children) < _TEXT_BATCH_MIN:
            if children:
                _stats.record_short_run(len(children))
            return super()._build_children_main(children)
        _append_texts_main(self, children)

    def _apply_prop_main(self, name, value, initial=False):
        if self._view is None:
            return
        if name == "orientation":
            self._orientation_value = self._norm_orientation(value)
            self._view.setOrientation(jint(0 if self._orientation_value == "horizontal" else 1))
            if not initial and self._mounted:
                self._relayout_children_main()
            return
        if name == "spacing":
            self._spacing_px = dimension(value) if value else 0
            if not initial and self._mounted:
                self._relayout_children_main()
            return
        super()._apply_prop_main(name, value, initial)

    def _child_lp_main(self, child, index=0, extra_margins=(0, 0, 0, 0)):
        el, et, er, eb = extra_margins
        if index > 0 and self._spacing_px:
            if self._orientation_value == "vertical":
                et += self._spacing_px
            else:
                el += self._spacing_px
        return super()._child_lp_main(child, index, (el, et, er, eb))

    def _attach_child_view_main(self, child_view, child):
        if (type(self) in (Column, Row, Card) and not self._spacing_px
                and type(child)._margins is Widget._margins
                and child._resolved.keys().isdisjoint(("margin", "weight", "layout_gravity"))
                and child._layout_props.keys().isdisjoint(("margin", "weight", "layout_gravity"))):
            width, height = child._layout_size()
            _ViewFactory.append(self._view, child_view, jint(width), jint(height))
            return
        index = _index_of(self, child)
        lp = self._child_lp_main(child, index)
        self._view.addView(child_view, lp)

    def _relayout_children_main(self):
        for index, child in enumerate(self._children):
            if child._view is None:
                continue
            try:
                child._view.setLayoutParams(self._child_lp_main(child, index))
            except Exception:
                pass


class Column(LinearLayoutBase):
    _batch_text_runs = True
    _ORIENTATION_DEFAULT = "vertical"


class Row(LinearLayoutBase):
    _batch_text_runs = True
    _ORIENTATION_DEFAULT = "horizontal"


VStack = Column
HStack = Row


class FrameLayout(Widget):
    _java_class_name = "android.widget.FrameLayout"
    _lp_kind = "frame"
    _allow_children = True
    _default_width = MATCH_PARENT
    _default_height = WRAP_CONTENT

    def _attach_child_view_main(self, child_view, child):
        index = _index_of(self, child)
        lp = self._child_lp_main(child, index)
        self._view.addView(child_view, lp)


Stack = FrameLayout
Box = FrameLayout
Frame = FrameLayout


class RelativeLayout(Widget):
    _java_class_name = "android.widget.RelativeLayout"
    _lp_kind = "relative"
    _allow_children = True
    _default_width = MATCH_PARENT
    _default_height = WRAP_CONTENT

    def _create_view_main(self):
        return super()._create_view_main()

    def _attach_child_view_main(self, child_view, child):
        index = _index_of(self, child)
        lp = super()._child_lp_main(child, index)
        try:
            apply_placement_rules(lp, self, child)
        except Exception:
            pass
        self._view.addView(child_view, lp)

    def _after_build_main(self):
        self._relayout_children_main()

    def _relayout_children_main(self):
        for index, child in enumerate(self._children):
            if child._view is None:
                continue
            try:
                lp = super()._child_lp_main(child, index)
                apply_placement_rules(lp, self, child)
                child._view.setLayoutParams(lp)
            except Exception:
                pass


class Scroll(Widget):
    _java_class_name = "android.widget.ScrollView"
    _lp_kind = "frame"
    _allow_children = True
    _default_width = MATCH_PARENT
    _default_height = MATCH_PARENT

    def __init__(self, *children, **props):
        if len(children) > 1:
            children = (Column(*children, width=MATCH_PARENT, height=WRAP_CONTENT),)
        super().__init__(*children, **props)

    def _attach_child_view_main(self, child_view, child):
        index = _index_of(self, child)
        lp = self._child_lp_main(child, index)
        self._view.addView(child_view, lp)


class HorizontalScroll(Widget):
    _java_class_name = "android.widget.HorizontalScrollView"
    _lp_kind = "frame"
    _allow_children = True
    _default_width = MATCH_PARENT
    _default_height = WRAP_CONTENT

    def __init__(self, *children, **props):
        if len(children) > 1:
            children = (Row(*children, width=WRAP_CONTENT, height=WRAP_CONTENT),)
        super().__init__(*children, **props)

    def _attach_child_view_main(self, child_view, child):
        index = _index_of(self, child)
        lp = self._child_lp_main(child, index)
        self._view.addView(child_view, lp)


class Card(LinearLayoutBase):
    _OWN_PROPS = {
        **LinearLayoutBase._OWN_PROPS,
        "radius": PropDef("radius", kind="dimension", setter=None, aliases=("corner_radius",)),
        "card_color": PropDef("card_color", kind="color", setter=None, aliases=("card_background",)),
        "stroke_color": PropDef("stroke_color", kind="color", setter=None),
        "stroke_width": PropDef("stroke_width", kind="dimension", setter=None),
    }

    def __init__(self, *children, **props):
        props.setdefault("radius", 8)
        props.setdefault("card_color", None)
        props.setdefault("stroke_color", "#14000000")
        props.setdefault("stroke_width", 1)
        super().__init__(*children, **props)

    def _apply_prop_values_main(self):
        if type(self) is not Card:
            return super()._apply_prop_values_main()
        # All initial style values are already resolved. Build one drawable.
        for name, value in list(self._resolved.items()):
            if name not in ("radius", "card_color", "stroke_color", "stroke_width", "background"):
                self._apply_prop_main(name, value, initial=True)
        self._apply_card_background_main()

    def _apply_prop_main(self, name, value, initial=False):
        if self._view is None:
            return
        if name in ("radius", "card_color", "stroke_color", "stroke_width", "background"):
            self._apply_card_background_main()
            return
        super()._apply_prop_main(name, value, initial)

    def _card_value(self, key, default=None):
        if key in self._resolved:
            return self._resolved[key]
        return default

    def _apply_card_background_main(self):
        view = self._view
        if view is None:
            return
        radius = self._card_value("radius", 8)
        color = self._card_value("card_color")
        if color is None:
            color = self._card_value("background", "#FFFFFFFF")
        stroke_color = self._card_value("stroke_color", "#14000000")
        stroke_width = self._card_value("stroke_width", 1)
        drawable = _GradientDrawable()
        drawable.setCornerRadius(jfloat(float(dimension(radius))))
        drawable.setColor(color_jint(color))
        width_px = int(dimension(stroke_width)) if stroke_width else 0
        if width_px > 0:
            drawable.setStroke(jint(width_px), color_jint(stroke_color))
        view.setBackground(drawable)


class Spacer(Widget):
    # A plain android.view.View would report the full AT_MOST size as its
    # measured size (View.getDefaultSize treats AT_MOST like EXACTLY), which
    # makes a weighted Spacer swallow the whole parent height.  An empty
    # FrameLayout correctly measures 0x0 for wrap_content.
    _java_class_name = "android.widget.FrameLayout"
    _default_width = WRAP_CONTENT
    _default_height = WRAP_CONTENT

    def __init__(self, **props):
        super().__init__(**props)


class Divider(Widget):
    _java_class_name = "android.view.View"
    _default_width = MATCH_PARENT
    _default_height = WRAP_CONTENT

    def __init__(self, color="#33000000", height=1, width=MATCH_PARENT, **props):
        props.setdefault("background", color)
        props.setdefault("height", height)
        props.setdefault("width", width)
        super().__init__(**props)
