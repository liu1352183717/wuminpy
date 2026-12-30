"""Exercise real property tables with Android imports stubbed out."""
import contextlib
import dataclasses
import functools
import importlib
import inspect
import io
from pathlib import Path
import sys
import types
import unittest
from unittest.mock import patch


class WidgetPropsTests(unittest.TestCase):
    def setUp(self):
        package = types.ModuleType("_prop_ui")
        package.__path__ = [str(Path(__file__).resolve().parents[2] / "python/src/main/assets/python/wumin/ui")]
        stubs = {
            "_prop_ui": package,
            "_prop_ui.events": types.ModuleType("events"),
            "_prop_ui.host": types.SimpleNamespace(get_host=lambda: None),
            "_prop_ui.build_stats": types.ModuleType("stats"),
            "wumin.bridge": types.SimpleNamespace(JavaClass=lambda name: object),
            "wumin.jtypes": types.SimpleNamespace(
                jfloat=float, jint=int, jlong=int, jboolean=bool,
                jint_array=list, jfloat_array=list, jobject_array=lambda values, cls: list(values)),
        }
        modules = patch.dict(sys.modules, stubs)
        modules.start()
        self.addCleanup(modules.stop)
        self.prop = importlib.import_module("_prop_ui.props").PropDef
        self.view = importlib.import_module("_prop_ui.view")
        self.widget = self.view.Widget

    def test_prop_metadata_keeps_frozen_dataclass_contract(self):
        value = self.prop("x", aliases=("left",), converter=lambda x, owner: x + 1)
        other = dataclasses.replace(value, name="y")
        self.assertEqual(dataclasses.asdict(value)["aliases"], ("left",))
        self.assertEqual(other.convert(2, None), 3)
        self.assertEqual(other.name, "y")
        with self.assertRaises(dataclasses.FrozenInstanceError):
            value.name = "changed"

    def test_plain_event_signatures_do_not_use_reflection(self):
        class Listener:
            def no_value(self):
                return "none"

            def value(self, arg, /):
                return arg

            def variadic(self, *args):
                return args

        listener = Listener()
        call = self.view.invoke_handler
        with patch("inspect.signature", side_effect=AssertionError("unnecessary reflection")) as reflect:
            self.assertEqual(call(lambda: 3, 9), 3)
            self.assertEqual(call(lambda x=2: x, 9), 9)
            self.assertEqual(call(lambda *, x=2: x, 9), 2)
            self.assertEqual(call(listener.no_value, 9), "none")
            self.assertEqual(call(listener.value, 9), 9)
            self.assertEqual(call(listener.variadic, 9), (9,))
            reflect.assert_not_called()

    def test_decorated_and_callable_events_respect_their_signatures(self):
        call = self.view.invoke_handler

        @functools.wraps(lambda: None)
        def wrapped(*args):
            return args

        def custom(*args):
            return args

        class Listener:
            def __call__(self):
                return "object"

        self.assertEqual(call(wrapped, 7), ())
        self.assertEqual(call(custom, 7), (7,))
        custom.__signature__ = inspect.Signature()
        self.assertEqual(call(custom, 7), ())
        self.assertEqual(call(functools.partial(lambda x: x, 3), 7), 3)
        self.assertEqual(call(Listener(), 7), "object")
        self.assertEqual(call(len, [1, 2]), 2)

    def test_error_does_not_retry_callback_or_hide_next_event(self):
        values = []

        def fail(value):
            values.append(value)
            raise TypeError("handler failed")

        log = io.StringIO()
        with patch.dict(sys.modules, {"traceback": None}), contextlib.redirect_stderr(log):
            self.assertIsNone(self.view.invoke_handler(fail, 1))
            self.view.invoke_handler(values.append, 2)
        self.assertEqual(values, [1, 2])
        self.assertIn("TypeError: handler failed", log.getvalue())

    def test_native_property_errors_allow_rich_text_fallback(self):
        widgets = importlib.import_module("_prop_ui.widgets")
        picker = widgets.NumberPicker()
        label = widgets.RichText()
        picker._view = label._view = object()
        log = io.StringIO()
        with contextlib.redirect_stderr(log), patch.object(widgets.TextView, "_apply_prop_main") as fallback:
            picker._apply_prop_main("value", 7)
            label._apply_prop_main("text", "plain")
            self.assertIn("setValue", log.getvalue())
            self.assertIn("fromHtml", log.getvalue())
            fallback.assert_called_once_with("text", "plain", False)

    def test_canonical_defaults_do_not_overwrite_aliases(self):
        widgets = importlib.import_module("_prop_ui.widgets")
        layouts = importlib.import_module("_prop_ui.layouts")
        state = importlib.import_module("_prop_ui.state")
        source = state.State("bound")
        label = widgets.Text(label=source)
        button = widgets.Button(value="go", bg="#123456", color="#ffffff")
        field = widgets.Input(value="alice", placeholder="hint")
        card = layouts.Card(label, button, field, corner_radius="9px", card_background="#445566")
        card._prepare_tree()
        self.assertNotIn("text", label._plain)
        self.assertEqual(label._resolved["text"], "bound")
        self.assertEqual(button._resolved, dict(text="go", background="#123456", text_color="#ffffff"))
        self.assertEqual(field._resolved["text"], "alice")
        self.assertEqual(field._resolved["hint"], "hint")
        self.assertEqual(card._resolved["radius"], "9px")
        self.assertEqual(card._resolved["card_color"], "#445566")

    def test_factory_limits_and_conversion(self):
        f = importlib.import_module("_prop_ui._creation")
        w = importlib.import_module("_prop_ui.widgets")

        class Custom(w.Text):
            pass

        for widget, expected, batch_kind in (
                (w.Text("ok"), f.LABEL, f.LABEL),
                (w.Button("ok"), f.BUTTON, f.BUTTON),
                (w.Input(value="v"), f.INPUT, f.INPUT),
                (w.Text("ok", padding=None), f.LABEL, None),
                (w.Text("ok", weight=1), f.LABEL, None),
                (w.Text("ok", single_line=True), None, None),
                (Custom("ok"), None, None)):
            widget._prepare_tree()
            self.assertEqual(f.leaf_kind(widget, f.SINGLE_PROPS), expected)
            self.assertEqual(f.leaf_kind(widget, f.BATCH_PROPS), batch_kind)
        self.assertEqual(f.label_style(dict(padding=None))[1], (0, 0, 0, 0))
        props = dict(text=None, text_color="#ff000000")
        self.assertEqual(f.leaf_values(f.INPUT, props), ("", -16777216, 0, None))
        props["hint"] = None
        self.assertEqual(f.leaf_values(f.INPUT, props)[3], "")

    def test_failed_batch_validation_never_converts_partial_group(self):
        layouts = importlib.import_module("_prop_ui.layouts")
        widgets = importlib.import_module("_prop_ui.widgets")
        conversions = []

        class Value:
            def __str__(self):
                conversions.append(True)
                return "v"

        row = layouts.Row(widgets.Text(text=Value()), widgets.Input(weight=1))
        root = layouts.Column(row)
        root._prepare_tree()
        self.assertFalse(layouts._try_append_leaves(row, row._children))
        self.assertFalse(layouts._try_append_tree(root, root._children))
        self.assertEqual(conversions, [])

    def test_subclass_and_local_names_win_before_aliases(self):
        class Base(self.widget):
            _OWN_PROPS = {"title": self.prop("title", aliases=("name",))}
        class Child(Base):
            _OWN_PROPS = {
                "label": self.prop("label", aliases=("title", "name"), xml_names=("textLabel",)),
                "name": self.prop("name"),
            }
        self.assertEqual(Child._lookup_prop("title").name, "label")
        self.assertEqual(Child._lookup_prop("textLabel").name, "label")
        self.assertEqual(Child._lookup_prop("name").name, "name")
        self.assertEqual(Child._lookup_prop("bg").name, "background")
        self.assertEqual(Base._lookup_prop("name").name, "title")

    def test_unknown_names_do_not_accumulate_and_native_setters_still_work(self):
        native = importlib.import_module("_prop_ui.native").NativeView
        index = dict(self.widget._PROP_INDEX)
        for n in range(50000):
            self.assertIsNone(self.widget._lookup_prop("field_%d" % n))
        self.assertEqual(self.widget._PROP_INDEX, index)
        self.assertEqual(native._lookup_prop("custom_flag").setter, "setCustomFlag")
        self.assertNotIn("custom_flag", native._PROP_INDEX)
