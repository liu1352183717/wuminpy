"""Layout widgets for the unified wumin.ui framework (stage 2).

These are thin wrappers around real Android ViewGroups.  Layout parameters for
LinearLayout / FrameLayout / RelativeLayout are produced on the main thread in
``_child_lp_main`` so that margins, weight, layout_gravity and relative rules
work exactly like native Android.
"""

from wumin.bridge import JavaClass
from wumin.jtypes import jint, jfloat_array, jint_array, jobject_array

from .props import (
    MATCH_PARENT,
    WRAP_CONTENT,
    PropDef,
    color_jint,
    dimension,
    gravity_value,
    margins_tuple,
    text_value,
)
from . import _creation as factory
from . import build_stats as _stats
from .view import (
    Widget,
    _ViewFactory,
    _WIDGETS,
    get_widget_by_key,
)

_LP_CLASS = {
    "linear": JavaClass("android.widget.LinearLayout$LayoutParams"),
    "frame": JavaClass("android.widget.FrameLayout$LayoutParams"),
    "relative": JavaClass("android.widget.RelativeLayout$LayoutParams"),
    "view": JavaClass("android.view.ViewGroup$LayoutParams"),
}
_TextBatch = JavaClass("com.wumin.ui.PythonTextBatch")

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


def _append_texts_main(parent, children):
    first = children[0]
    color = first._resolved["text_color"]
    if (isinstance(color, (str, int)) and all(
            child._resolved.keys() == factory.TEXT
            and not child._layout_props and child._resolved["text_color"] == color
            for child in children)):
        values = (child._resolved["text"] for child in children)
        labels = [text_value(v) for v in values]
        width, height = first._layout_size()
        views = _TextBatch.appendPlain(
            parent._view, jobject_array(labels, "java.lang.String"), color_jint(color),
            jint(width), jint(height), jint(parent._spacing_px),
        )
    else:
        views = _append_styled_texts_main(parent, children)
    _stats.record_batch_call(len(children))
    _adopt_views(children, views)


def _adopt_views(children, views):
    for child, view in zip(children, views, strict=True):
        _stats.record_widget(type(child).__name__)
        child._view = view
        child._mark_mounted()


_TREE_MAX_ROOTS = 64
_TREE_MAX_NODES = 256


def _try_append_leaves(parent, children):
    """Build small sibling groups in one call, without crossing mount units."""
    # Validate the whole group before converting values: a custom conversion
    # must not run twice when a later sibling forces the normal path.
    kinds = []
    for child in children:
        if not factory.can_append(child, parent):
            return False
        kind = factory.leaf_kind(child, factory.BATCH_PROPS)
        if kind is None:
            return False
        kinds.append(kind)
    if not any(kinds):
        return False  # Keep homogeneous labels on the plain/styled path.
    specs, strings = [], []
    for kind, child in zip(kinds, children):
        text, color, background, hint = factory.leaf_values(kind, child._resolved)
        width, height = child._layout_size()
        specs.extend((kind, width, height, color, background))
        strings.extend((text, hint))
    views = _ViewFactory.appendLeaves(parent._view, jint_array(specs),
                                      jobject_array(strings, "java.lang.String"),
                                      jint(parent._spacing_px))
    _adopt_views(children, views)
    _stats.record_leaf_batch(len(children))
    return True


def _try_append_tree(parent, children):
    """Build simple nested layouts as one pre-order Java call."""
    if not 1 <= len(children) <= _TREE_MAX_ROOTS:
        return False
    # Only containers can have nested children. Homogeneous label runs and
    # unsupported leaf groups keep their existing paths without extra scans.
    if not any(type(child) in (Column, Row, Card) for child in children):
        return False
    nodes = []

    def collect(widget, expected_parent, parent_index):
        if len(nodes) >= _TREE_MAX_NODES:
            return False
        if not factory.can_append(widget, expected_parent):
            return False
        props = widget._resolved
        cls = type(widget)
        if cls in (Column, Row, Card):
            allowed = factory.TREE_CARD_PROPS if cls is Card else factory.TREE_CONTAINER_PROPS
            if not props.keys() <= allowed:
                return False
            kind = 4 if cls is Column else 5 if cls is Row else 6
            index = len(nodes)
            nodes.append((widget, kind, parent_index))
            return all(collect(child, widget, index) for child in widget._children)
        kind = factory.leaf_kind(widget, factory.BATCH_PROPS)
        if kind is None:
            return False
        nodes.append((widget, kind, parent_index))
        return True

    if not all(collect(child, parent, -1) for child in children):
        return False
    specs, strings = [], []
    for widget, kind, parent_index in nodes:
        props = widget._resolved
        text = hint = None
        color = background = radius = stroke_width = stroke_color = 0
        pads = factory.NO_PADDING
        spacing = 0
        orientation = 1
        if kind <= factory.SPACER:
            text, color, background, hint = factory.leaf_values(kind, props)
        else:
            padding = props.get("padding")
            if padding is not None:
                pads = margins_tuple(padding)
            # appendTree skips initial setters. Sync the same values used by
            # later child additions and margin updates with the Java layout.
            if "orientation" in props:
                widget._orientation_value = widget._norm_orientation(props["orientation"])
            if "spacing" in props:
                widget._spacing_px = widget._spacing_value(props["spacing"])
            spacing = int(widget._spacing_px)
            orientation = 0 if widget._orientation_value == "horizontal" else 1
            if kind == 6:
                radius, color, stroke_width, stroke_color = factory.card_style(props)
        width, height = widget._layout_size()
        specs.extend((
            kind, parent_index, width, height, color, background,
            radius, stroke_width, stroke_color,
            pads[0], pads[1], pads[2], pads[3], spacing, orientation,
        ))
        strings.extend((text, hint))
    views = _ViewFactory.appendTree(
        parent._view, jint_array(specs), jobject_array(strings, "java.lang.String"),
        jint(int(parent._spacing_px)),
    )
    _adopt_views((node[0] for node in nodes), views)
    _stats.record_nested_batch(len(children), len(nodes))
    return True


def _append_styled_texts_main(parent, children):
    labels, colors, sizes, widths, heights = [], [], [], [], []
    paddings, margins = [], []
    for child in children:
        props = child._resolved
        text, color, _, _ = factory.leaf_values(factory.LABEL, props)
        size, padding = factory.label_style(props)
        labels.append(text)
        colors.append(color)
        sizes.append(size)
        width, height = child._layout_size()
        widths.append(width)
        heights.append(height)
        paddings.extend(padding)
        margins.extend(child._margins())
    return _TextBatch.append(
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
        super().__init__(*children, **props)
        self._orientation_value = self._ORIENTATION_DEFAULT
        self._spacing_px = 0

    @staticmethod
    def _spacing_value(value):
        return dimension(value) if value else 0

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
        if 1 <= len(children) <= 64 and type(self) in (Column, Row, Card):
            if len(children) >= 2 and _try_append_leaves(self, children):
                return
            if _try_append_tree(self, children):
                return
        if len(children) < _TEXT_BATCH_MIN or not type(self).__dict__.get("_batch_text_runs"):
            if type(self).__dict__.get("_batch_text_runs") and children:
                _stats.record_short_run(len(children))
            return super()._build_children_main(children)
        from .widgets import TextView

        # Preserve custom construction, event listeners and layout rules.
        start = 0
        for index, child in enumerate(children):
            if factory.can_batch_text(child):
                continue
            if type(child) is TextView:
                if child._events:
                    _stats.record_fallback("events")
                elif child._disposed:
                    _stats.record_fallback("disposed")
                elif child._view is not None:
                    _stats.record_fallback("prebuilt")
                else:
                    extra = child._resolved.keys() - factory.TEXT_RUN_PROPS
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
            self._spacing_px = self._spacing_value(value)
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

    _INITIAL_DEFAULTS = factory.CARD_DEFAULTS

    def _apply_prop_values_main(self):
        if type(self) is not Card:
            return super()._apply_prop_values_main()
        # All initial style values are already resolved. Build one drawable.
        for name, value in list(self._resolved.items()):
            if name not in factory.CARD_STYLE:
                self._apply_prop_main(name, value, initial=True)
        self._apply_card_background_main()

    def _apply_prop_main(self, name, value, initial=False):
        if self._view is None:
            return
        if name in factory.CARD_STYLE:
            self._apply_card_background_main()
            return
        super()._apply_prop_main(name, value, initial)

    def _apply_card_background_main(self):
        if self._view is None:
            return
        radius, fill, width, stroke = factory.card_style(self._resolved)
        _ViewFactory.cardBackground(self._view, jint(radius), jint(fill), jint(width), jint(stroke))


class Spacer(Widget):
    _factory_kind = factory.SPACER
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
