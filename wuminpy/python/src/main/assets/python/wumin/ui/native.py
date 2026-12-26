"""Dynamic native Android View wrappers and custom-control registration.

Example::

    from wumin.ui import NativeView, register

    calendar = NativeView("android.widget.CalendarView", width="match",
                          height="wrap", on_date_change=lambda ms: ...)

    class MyView(NativeView):
        _java_class_name = "com.example.MyView"

    register("MyView", MyView)
"""

from .props import PropDef
from .view import Widget

_REGISTRY = {}


def register(name, cls=None, *, alias=None):
    """Register a widget class by name for XML and factory lookup."""
    if cls is None:
        def _wrap(target):
            return register(name, target, alias=alias)
        return _wrap

    _REGISTRY[str(name)] = cls
    aliases = alias or ()
    for item in aliases:
        _REGISTRY[str(item)] = cls
    try:
        from .xml import register_type
        register_type(name, cls)
        for item in aliases:
            register_type(item, cls)
    except Exception:
        pass
    return cls


def resolve(name):
    """Return a registered widget class or None."""
    return _REGISTRY.get(str(name))


def _camel(name):
    return "".join(part[:1].upper() + part[1:] for part in str(name).split("_") if part)


class NativeView(Widget):
    """Wrap an arbitrary native Android View class (or an existing View instance)."""

    native_class = None

    def __init__(self, native_class=None, *, view=None, **props):
        injected = view
        if native_class is None:
            native_class = type(self).native_class
        if native_class is None and injected is None:
            raise TypeError("NativeView requires native_class or view=")
        object.__setattr__(self, "_injected_view", injected)
        if native_class is not None:
            object.__setattr__(self, "_java_class_name", str(native_class))
            object.__setattr__(self, "_native_class", str(native_class))
        else:
            object.__setattr__(self, "_native_class", None)
        super().__init__(**props)

    def _create_view_main(self):
        if self._injected_view is not None:
            return self._injected_view
        from wumin.bridge import JavaClass
        return JavaClass(self._java_class_name)(self._context_main())

    @classmethod
    def _lookup_prop(cls, name):
        spec = Widget._lookup_prop.__func__(cls, name)
        if spec is not None:
            return spec
        if str(name).startswith("_"):
            return None
        setter = "set" + _camel(name)
        return PropDef(str(name), kind="any", setter=setter)
