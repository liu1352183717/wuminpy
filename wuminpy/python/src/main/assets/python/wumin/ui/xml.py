"""XML layout support for wumin.ui.

Supports a concise widget-style syntax and Android-style attribute names
(``android:layout_width``, ``app:...``, ``tools:...``).  XML is parsed on the
Python thread into regular :class:`~wumin.ui.view.Widget` trees, so every
loaded widget remains a thin native View wrapper.
"""

import re
from xml.parsers import expat

from .props import GONE, INVISIBLE, VISIBLE
from .view import Widget


class XmlError(ValueError):
    """XML parse / inflation error with source file and line information."""

    def __init__(self, message, filename="<xml>", line=None):
        self.filename = filename
        self.line = line
        if line is not None:
            super().__init__("%s:%s: %s" % (filename, line, message))
        else:
            super().__init__("%s: %s" % (filename, message))


class _Node:
    __slots__ = ("tag", "attrs", "children", "line", "text")

    def __init__(self, tag, attrs, line):
        self.tag = tag
        self.attrs = attrs
        self.children = []
        self.line = line
        self.text = ""


def parse_xml(text, filename="<xml>"):
    """Parse XML text into a node tree preserving source line numbers."""
    parser = expat.ParserCreate()
    root = []
    stack = []

    def start(name, attrs):
        node = _Node(name, dict(attrs), parser.CurrentLineNumber)
        if stack:
            stack[-1].children.append(node)
        else:
            root.append(node)
        stack.append(node)

    def end(name):
        if stack:
            stack.pop()

    def chars(data):
        if stack:
            stack[-1].text += data

    parser.StartElementHandler = start
    parser.EndElementHandler = end
    parser.CharacterDataHandler = chars
    try:
        parser.Parse(text, True)
    except expat.ExpatError as exc:
        line = getattr(exc, "lineno", None)
        raise XmlError("XML syntax error: %s" % exc, filename, line) from exc
    if not root:
        raise XmlError("empty XML document", filename, 1)
    return root[0]


_ATTR_ALIASES = {
    "layout_width": "width",
    "layout_height": "height",
    "layout_margin": "margin",
    "layout_marginTop": "margin_top",
    "layout_marginBottom": "margin_bottom",
    "layout_marginLeft": "margin_left",
    "layout_marginRight": "margin_right",
    "layout_marginStart": "margin_start",
    "layout_marginEnd": "margin_end",
    "layout_weight": "weight",
    "layout_gravity": "layout_gravity",
    "text": "text",
    "textSize": "text_size",
    "textColor": "text_color",
    "hint": "hint",
    "orientation": "orientation",
    "gravity": "gravity",
    "padding": "padding",
    "paddingLeft": "padding_left",
    "paddingTop": "padding_top",
    "paddingRight": "padding_right",
    "paddingBottom": "padding_bottom",
    "background": "background",
    "src": "src",
    "scaleType": "scale_type",
    "checked": "checked",
    "progress": "progress",
    "max": "max",
    "visibility": "visibility",
    "enabled": "enabled",
    "clickable": "clickable",
    "alpha": "alpha",
    "singleLine": "single_line",
    "maxLines": "max_lines",
    "inputType": "input_type",
    "contentDescription": "content_description",
    "content_description": "content_description",
    "elevation": "elevation",
    "id": "id",
    "tag": "tag",
    "style": "style",
    "class": "class",
}

_TYPE_REGISTRY = None


def _default_types():
    from . import layouts, widgets

    return {
        "Column": layouts.Column,
        "VStack": layouts.VStack,
        "LinearLayout": layouts.LinearLayoutBase,
        "Row": layouts.Row,
        "HStack": layouts.HStack,
        "Stack": layouts.Stack,
        "Box": layouts.Box,
        "Frame": layouts.Frame,
        "FrameLayout": layouts.FrameLayout,
        "RelativeLayout": layouts.RelativeLayout,
        "Scroll": layouts.Scroll,
        "ScrollView": layouts.Scroll,
        "HorizontalScroll": layouts.HorizontalScroll,
        "Card": layouts.Card,
        "Spacer": layouts.Spacer,
        "Divider": layouts.Divider,
        "Text": widgets.Text,
        "TextView": widgets.TextView,
        "Button": widgets.Button,
        "Input": widgets.Input,
        "EditText": widgets.EditText,
        "PasswordInput": widgets.PasswordInput,
        "Image": widgets.Image,
        "ImageView": widgets.ImageView,
        "ImageButton": widgets.ImageButton,
        "CheckBox": widgets.CheckBox,
        "Checkbox": widgets.CheckBox,
        "RatingBar": widgets.RatingBar,
        "NumberPicker": widgets.NumberPicker,
        "RichText": widgets.RichText,
        "SearchBar": widgets.SearchBar,
        "Chip": widgets.Chip,
        "Dropdown": widgets.Dropdown,
        "Spinner": widgets.Spinner,
        "Switch": widgets.Switch,
        "SeekBar": widgets.SeekBar,
        "Slider": widgets.Slider,
        "Progress": widgets.Progress,
        "ProgressBar": widgets.ProgressBar,
        "CircularProgress": widgets.CircularProgress,
        "RadioButton": widgets.RadioButton,
        "RadioGroup": widgets.RadioGroup,
        "WebView": widgets.WebView,
        "FloatingActionButton": widgets.FloatingActionButton,
    }


def _android_types():
    from . import layouts, widgets

    return {
        "android.widget.LinearLayout": layouts.LinearLayoutBase,
        "android.widget.FrameLayout": layouts.FrameLayout,
        "android.widget.RelativeLayout": layouts.RelativeLayout,
        "android.widget.ScrollView": layouts.Scroll,
        "android.widget.HorizontalScrollView": layouts.HorizontalScroll,
        "android.widget.TextView": widgets.TextView,
        "android.widget.Button": widgets.Button,
        "android.widget.EditText": widgets.EditText,
        "android.widget.AutoCompleteTextView": widgets.EditText,
        "android.widget.ImageView": widgets.ImageView,
        "android.widget.ImageButton": widgets.ImageButton,
        "android.widget.CheckBox": widgets.CheckBox,
        "android.widget.RadioButton": widgets.RadioButton,
        "android.widget.RadioGroup": widgets.RadioGroup,
        "android.widget.Switch": widgets.Switch,
        "android.widget.CheckedTextView": widgets.CheckBox,
        "android.widget.SeekBar": widgets.SeekBar,
        "android.widget.ProgressBar": widgets.ProgressBar,
        "android.widget.RatingBar": widgets.RatingBar,
        "android.widget.NumberPicker": widgets.NumberPicker,
        "android.webkit.WebView": widgets.WebView,
        "com.google.android.material.button.MaterialButton": widgets.Button,
        "com.google.android.material.textview.MaterialTextView": widgets.TextView,
        "com.google.android.material.card.MaterialCardView": layouts.Card,
        "com.google.android.material.floatingactionbutton.FloatingActionButton": widgets.FloatingActionButton,
    }


def register_type(tag, cls):
    """Register a custom XML tag (local name or fully qualified)."""
    types = _types()
    types[str(tag)] = cls


def _types():
    global _TYPE_REGISTRY
    if _TYPE_REGISTRY is None:
        _TYPE_REGISTRY = {}
        _TYPE_REGISTRY.update(_default_types())
        _TYPE_REGISTRY.update(_android_types())
    return _TYPE_REGISTRY


def _resolve_attr(name):
    """Strip common prefixes and normalize an attribute name."""
    raw = name
    for prefix in ("android:", "app:", "wumin:", "ui:", "tools:", "ns:"):
        if name.startswith(prefix):
            if prefix == "tools:":
                return None  # design-time attributes are ignored
            name = name[len(prefix):]
            break
    if name.startswith("xmlns"):
        return None
    if name in _ATTR_ALIASES:
        return _ATTR_ALIASES[name]
    # camelCase -> snake_case for our own props
    if re.search(r"[A-Z]", name):
        name = re.sub(r"([a-z0-9])([A-Z])", r"\1_\2", name).lower()
    return name


class ResourceResolver:
    """Map object for ``@string/x``, ``@color/x``, ``@dimen/x`` references."""

    def __init__(self, values=None, filename="<resources>", layouts=None):
        self.values = dict(values or {})
        self.layouts = dict(layouts or {})
        self._loaded = False
        self.filename = filename

    def add_layout(self, name, text):
        """Register layout XML for ``<include layout="@layout/name"/>``."""
        key = str(name)
        if key.startswith("@layout/"):
            key = key.split("/", 1)[1]
        self.layouts[key] = text

    def get_layout(self, ref):
        if not isinstance(ref, str):
            return None
        key = ref
        if key.startswith("@layout/"):
            key = key.split("/", 1)[1]
        return self.layouts.get(key)

    def get(self, ref, default=None):
        if not isinstance(ref, str) or not ref.startswith("@"):
            return ref if ref is not None else default
        body = ref[1:]
        if body.startswith("android:color/"):
            name = body.split("/", 1)[1]
            return {
                "white": "#FFFFFF",
                "black": "#000000",
                "transparent": "#00000000",
                "holo_blue_light": "#FF33B5E5",
                "holo_green_light": "#FF99CC00",
                "holo_red_light": "#FFFF4444",
            }.get(name, default if default is not None else ref)
        if body.startswith("android:dimen/"):
            name = body.split("/", 1)[1]
            return {
                "text_medium": "18sp",
                "text_small": "14sp",
                "app_icon_size": "48dp",
            }.get(name, default if default is not None else ref)
        return self.values.get(body, self.values.get(ref, default if default is not None else ref))


def _expand_attrs(node, filename, resources):
    """Normalize XML attrs, resolve resources and styles."""
    attrs = {}
    for raw_name, raw_value in node.attrs.items():
        attr = _resolve_attr(raw_name)
        if attr is None:
            continue
        value = raw_value
        if attr == "style":
            style_ref = resources.get(value) if resources is not None else value
            if isinstance(style_ref, dict):
                for k, v in style_ref.items():
                    sk = _resolve_attr(str(k))
                    if sk is None:
                        continue
                    if isinstance(v, str) and v.startswith("@") and not (
                        v.startswith("@+id/") or v.startswith("@id/")
                    ):
                        resolved = resources.get(v) if resources is not None else None
                        if resolved is None:
                            raise XmlError(
                                "unresolved style resource %r" % v,
                                filename,
                                node.line,
                            )
                        v = resolved
                    attrs[sk] = v
                continue
            if isinstance(style_ref, str) and style_ref.startswith("@"):
                raise XmlError(
                    "unresolved style %r (register it in ResourceResolver)" % value,
                    filename,
                    node.line,
                )
        if isinstance(value, str) and value.startswith("@"):
            if value.startswith("@+id/") or value.startswith("@id/"):
                continue
            resolved = resources.get(value) if resources is not None else None
            if resolved is None:
                raise XmlError(
                    "unresolved resource reference %r" % value, filename, node.line
                )
            # Resolve one level of indirection (e.g. a color alias).
            if (
                isinstance(resolved, str)
                and resolved.startswith("@")
                and not (resolved.startswith("@+id/") or resolved.startswith("@id/"))
                and resources is not None
            ):
                again = resources.get(resolved)
                if again is not None:
                    resolved = again
            value = resolved
        attrs[attr] = value
    return attrs


def _extract_id(node, filename):
    for key in ("id", "android:id"):
        if key in node.attrs:
            raw = node.attrs[key].strip()
            if raw.startswith("@+id/") or raw.startswith("@id/"):
                return raw.split("/", 1)[1]
            return raw
    return None


def _resolve_type(node, filename):
    tag = node.tag
    types = _types()
    if tag in types:
        return types[tag]
    # android:style fully-qualified or simple local name match
    local = tag.rsplit(".", 1)[-1]
    if local in types:
        return types[local]
    # case-insensitive simple lookup (e.g. <column>, <text>)
    for name, cls in types.items():
        if name.lower() == tag.lower():
            return cls
    raise XmlError("unknown widget type %r" % tag, filename, node.line)


def _coerce_value(attr, value):
    if not isinstance(value, str):
        return value
    if attr in ("visibility",):
        low = value.strip().lower()
        if low in ("gone",):
            return GONE
        if low in ("invisible",):
            return INVISIBLE
        if low in ("visible",):
            return VISIBLE
    if attr in ("enabled", "clickable", "checked", "single_line", "selected", "focusable", "password"):
        low = value.strip().lower()
        if low in ("true", "1", "yes", "on"):
            return True
        if low in ("false", "0", "no", "off"):
            return False
    if attr in ("max", "max_lines", "max_length"):
        try:
            return int(value)
        except ValueError:
            return value
    return value


def _resolve_events(attrs, handlers, filename, line):
    resolved = {}
    for name, value in list(attrs.items()):
        if not name.startswith("on_"):
            continue
        handler = None
        if callable(value):
            handler = value
        elif handlers is not None:
            if callable(handlers) and not isinstance(handlers, dict):
                handler = handlers(name, value)
            else:
                handler = handlers.get(value) if isinstance(handlers, dict) else None
        if handler is None:
            raise XmlError(
                "no handler named %r for attribute %r" % (value, name),
                filename,
                line,
            )
        resolved[name] = handler
        attrs[name] = handler
    return resolved


def _build_viewstub(node, filename, handlers, resources, ids, layout_stack):
    """Build a lazy ``<ViewStub>``.

    Supports ``layout="@layout/name"`` (registered via
    :meth:`ResourceResolver.add_layout`), ``layout`` as raw XML text or file
    path, or inline child elements that are built on first ``inflate()``.
    """
    from .controls import ViewStub
    from .layouts import Column

    raw_layout = None
    filtered = {}
    for raw_name, raw_value in node.attrs.items():
        attr = _resolve_attr(raw_name)
        if attr is None:
            continue
        if attr == "layout":
            raw_layout = raw_value
            continue
        filtered[raw_name] = raw_value
    fake = _Node(node.tag, filtered, node.line)
    attrs = _expand_attrs(fake, filename, resources)
    xml_id = _extract_id(node, filename)
    attrs.pop("id", None)
    if xml_id is not None:
        attrs["key"] = xml_id
    _resolve_events(attrs, handlers, filename, node.line)
    for attr in list(attrs):
        attrs[attr] = _coerce_value(attr, attrs[attr])
    text = (node.text or "").strip()
    if text:
        raise XmlError("ViewStub does not accept text content %r" % text[:30], filename, node.line)
    if raw_layout is not None and node.children:
        raise XmlError(
            "ViewStub cannot have both a layout attribute and child content",
            filename,
            node.line,
        )
    builder = None
    if node.children:
        def builder():
            out = []
            for child_node in node.children:
                built = _build_node(
                    child_node, filename, handlers, resources, ids, layout_stack
                )
                if isinstance(built, list):
                    out.extend(built)
                else:
                    out.append(built)
            if len(out) == 1:
                return out[0]
            return Column(*out)
    try:
        widget = ViewStub(
            builder=builder,
            stub_layout=raw_layout,
            stub_handlers=handlers,
            stub_resources=resources,
            **attrs,
        )
    except Exception as exc:
        raise XmlError(
            "failed to build <ViewStub> (%s): %s" % (xml_id or "-", exc),
            filename,
            node.line,
        ) from exc
    if xml_id is not None:
        widget._xml_id = xml_id
        if xml_id in ids:
            raise XmlError("duplicate widget id %r" % xml_id, filename, node.line)
        ids[xml_id] = widget
    return widget


def _build_node(node, filename, handlers, resources, ids, layout_stack=None):
    if layout_stack is None:
        layout_stack = ()
    if node.tag == "ViewStub" or node.tag.lower() == "viewstub":
        return _build_viewstub(node, filename, handlers, resources, ids, layout_stack)
    if node.tag == "merge":
        out = []
        for child_node in node.children:
            child = _build_node(child_node, filename, handlers, resources, ids, layout_stack)
            if isinstance(child, list):
                out.extend(child)
            else:
                out.append(child)
        return out
    if node.tag == "include":
        raw_layout = None
        for key, val in node.attrs.items():
            if _resolve_attr(key) == "layout":
                raw_layout = str(val).strip()
                break
        if not raw_layout:
            raise XmlError("<include> requires a layout attribute", filename, node.line)
        layout_name = raw_layout.split("/", 1)[1] if raw_layout.startswith("@layout/") else raw_layout
        text = resources.get_layout(raw_layout) if resources is not None else None
        if text is None:
            raise XmlError(
                "layout resource %r not registered (use ResourceResolver.add_layout)" % raw_layout,
                filename,
                node.line,
            )
        if layout_name in layout_stack:
            raise XmlError("circular <include> of layout %r" % layout_name, filename, node.line)
        sub_file = "%s#%s" % (filename, layout_name)
        sub_node = parse_xml(text, sub_file)
        built = _build_node(
            sub_node, sub_file, handlers, resources, ids, layout_stack + (layout_name,)
        )
        target = built[0] if isinstance(built, list) and built else built
        if target is not None and not isinstance(target, list):
            # attributes on <include> (id, width/height, margin...) override the included root
            for raw_name, raw_value in node.attrs.items():
                attr = _resolve_attr(raw_name)
                if attr is None or attr in ("layout",):
                    continue
                value = raw_value
                if isinstance(value, str) and value.startswith("@"):
                    resolved = resources.get(value) if resources is not None else None
                    if resolved is not None:
                        value = resolved
                try:
                    value = _coerce_value(attr, value)
                    target.set_prop(attr, value)
                except Exception as exc:
                    raise XmlError(
                        "failed to apply <include> attribute %r: %s" % (raw_name, exc),
                        filename,
                        node.line,
                    ) from exc
        xml_id = _extract_id(node, filename)
        if xml_id and target is not None and not isinstance(target, list):
            target._xml_id = xml_id
            if xml_id in ids:
                raise XmlError("duplicate widget id %r" % xml_id, filename, node.line)
            ids[xml_id] = target
        return built
    cls = _resolve_type(node, filename)
    attrs = _expand_attrs(node, filename, resources)
    xml_id = _extract_id(node, filename)
    attrs.pop("id", None)
    if xml_id is not None:
        attrs["key"] = xml_id
    _resolve_events(attrs, handlers, filename, node.line)
    for attr in list(attrs):
        attrs[attr] = _coerce_value(attr, attrs[attr])

    # Text content: attribute wins, otherwise <Text>content</Text>
    text = (node.text or "").strip()
    if text:
        if "text" not in attrs:
            prop = cls._lookup_prop("text") if hasattr(cls, "_lookup_prop") else None
            if prop is not None:
                attrs["text"] = text
            else:
                # container text is only whitespace-significant content
                raise XmlError(
                    "%s does not accept text content %r"
                    % (node.tag, text[:30]),
                    filename,
                    node.line,
                )
    try:
        widget = cls(**attrs)
    except XmlError:
        raise
    except Exception as exc:
        raise XmlError(
            "failed to build <%s> (%s): %s" % (node.tag, xml_id or "-", exc),
            filename,
            node.line,
        ) from exc
    if xml_id is not None:
        widget._xml_id = xml_id
        if xml_id in ids:
            raise XmlError("duplicate widget id %r" % xml_id, filename, node.line)
        ids[xml_id] = widget
    for child_node in node.children:
        child = _build_node(child_node, filename, handlers, resources, ids, layout_stack)
        children = child if isinstance(child, list) else [child]
        for item in children:
            try:
                widget.add(item)
            except Exception as exc:
                raise XmlError(
                    "<%s> cannot contain <%s>: %s" % (node.tag, child_node.tag, exc),
                    filename,
                    child_node.line,
                ) from exc
    return widget


def inflate(source, *, handlers=None, resources=None, filename=None):
    """Inflate XML text, a local XML file path, or a compiled layout resource id.

    Returns the root :class:`Widget`; resolved ids are stored in ``root._xml_ids``
    and can be fetched with :func:`find_by_id`.
    """
    if isinstance(source, int):
        try:
            from .resources import default_resources

            bundle = default_resources()
            layout_name = bundle.layout_name(source)
        except Exception:
            bundle = None
            layout_name = None
        if layout_name is None:
            return _inflate_compiled(source, filename)
        source = bundle.layouts[layout_name]
        filename = filename or ("res/layout/%s.xml" % layout_name)
        if resources is None:
            resources = bundle.resolver()
    if isinstance(source, bytes):
        source = source.decode("utf-8")
    if not isinstance(source, str):
        raise TypeError("inflate expects XML text, a file path or a layout resource id")
    if resources is None:
        try:
            from .resources import default_resources

            resources = default_resources().resolver()
        except Exception:
            resources = None
    text = source
    name = filename or "<xml>"
    if "<" not in source:
        name = filename or source
        try:
            with open(source, "r", encoding="utf-8") as fh:
                text = fh.read()
        except OSError as exc:
            raise XmlError("cannot read XML file: %s" % exc, name, None) from exc
    node = parse_xml(text, name)
    ids = {}
    from .view import _builder_local

    saved = getattr(_builder_local, "stack", None)
    _builder_local.stack = []
    try:
        root = _build_node(node, name, handlers, resources, ids)
        if isinstance(root, list):
            raise XmlError(
                "root <merge> must be inflated through <include layout=...>",
                name,
                node.line,
            )
    finally:
        if saved is None:
            try:
                del _builder_local.stack
            except AttributeError:
                pass
        else:
            _builder_local.stack = saved
    root._xml_ids = ids
    return root


def _inflate_compiled(res_id, filename=None):
    from wumin.bridge import JavaClass
    from .host import get_host

    class RawView(Widget):
        _java_class_name = "android.view.View"
        # inflate(..., None, False) produces a detached native view before
        # the Python wrapper has ever been mounted.
        _preinflated = True

        def __init__(self, view):
            super().__init__()
            self._view = view

        def _create_view_main(self):
            # LayoutInflater already built the entire native subtree.
            return self._view

    def _inflate_main():
        activity = get_host().activity
        inflater = getattr(JavaClass("android.view.LayoutInflater"), "from")(activity)
        view = inflater.inflate(int(res_id), None, False)
        return RawView(view)

    wrapper = get_host().run_sync(_inflate_main)
    wrapper._xml_ids = {}
    return wrapper


def find_by_id(root, widget_id):
    """Find a widget by XML id within a tree."""
    if root is None:
        return None
    ids = getattr(root, "_xml_ids", None)
    if ids and widget_id in ids:
        return ids[widget_id]
    for widget in root._iter_tree():
        if getattr(widget, "_xml_id", None) == widget_id:
            return widget
    return None


def load_resources_from_xml(text, filename="<resources>"):
    """Load a simple resources file with <string>/<color>/<dimen> children."""
    node = parse_xml(text, filename)
    values = {}
    for child in node.children:
        local = child.tag.rsplit(".", 1)[-1].lower()
        name = child.attrs.get("name")
        if not name:
            continue
        prefix = {
            "string": "string",
            "color": "color",
            "dimen": "dimen",
            "style": "style",
            "integer": "integer",
            "bool": "bool",
        }.get(local, local)
        value = (child.text or "").strip()
        if prefix == "style":
            style = {}
            for item in child.children:
                item_name = item.attrs.get("name")
                if item_name:
                    style[item_name] = (item.text or "").strip()
            values["style/" + name] = style
        else:
            values[prefix + "/" + name] = value
    return ResourceResolver(values, filename)
