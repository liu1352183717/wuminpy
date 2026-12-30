"""Lightweight native-view wrappers for wumin.ui.

A ``Widget`` is a thin Python handle for exactly one Android ``View``.
Building a tree is deferred and executed as one main-thread batch; after that
all mutations are queued to the main thread and applied directly to the
native view.  There is no persistent virtual tree or JSON render tree.
"""

import itertools
import threading
from types import FunctionType, MethodType

from wumin.bridge import JavaClass
from wumin.jtypes import jfloat, jint, jlong

from . import _errors
from . import events as _events
from .host import get_host
from .props import (
    BASE_PROPS,
    _property_index,
    GONE,
    MATCH,
    MATCH_PARENT,
    VISIBLE,
    WRAP_CONTENT,
    color_jint,
    dimension,
    gravity_value,
    margins_tuple,
    parse_color,
    size_value,
    visibility_value,
)
from .props import PLACEMENT_PROPS
from .state import Computed, State
from . import build_stats as _stats

_FrameLayout_LP = JavaClass("android.widget.FrameLayout$LayoutParams")
_ViewFactory = JavaClass("com.wumin.ui.PythonViewFactory")

_ANIM_METHODS = {
    "alpha": "alpha",
    "rotation": "rotation",
    "rotation_x": "rotationX",
    "rotation_y": "rotationY",
    "scale_x": "scaleX",
    "scale_y": "scaleY",
    "translation_x": "translationX",
    "translation_y": "translationY",
    "translation_z": "translationZ",
}

_KEY_LOCK = threading.Lock()
_KEY_COUNTER = itertools.count(1)
_EVENT_ID_COUNTER = itertools.count(1)
_WIDGETS = {}
_WIDGET_KEY_STACKS = {}
_EVENT_TARGETS = {}
_builder_local = threading.local()
_current_animation = None


def _builder_stack():
    stack = getattr(_builder_local, "stack", None)
    if stack is None:
        stack = []
        _builder_local.stack = stack
    return stack

_EVENT_ALIASES = {
    "on_click": "click",
    "on_long_click": "long_click",
    "on_long_press": "long_click",
    "on_change": "change",
    "on_text_change": "text",
    "on_focus": "focus",
    "on_select": "change",
    "on_checked_change": "change",
    "on_seek_change": "change",
    "on_progress_change": "change",
    "on_refresh": "refresh",
}

_LAYOUT_PROPS = frozenset({"width", "height", "margin", "weight", "layout_gravity"}) | frozenset(PLACEMENT_PROPS)


def _next_key():
    with _KEY_LOCK:
        return "w%d" % next(_KEY_COUNTER)


def _next_event_id():
    with _KEY_LOCK:
        return next(_EVENT_ID_COUNTER)


def register_widget_key(key, widget):
    """Register a widget under its user key; later widgets win and restore on dispose."""
    stack = _WIDGET_KEY_STACKS.setdefault(key, [])
    if widget in stack:
        stack.remove(widget)
    stack.append(widget)
    _WIDGETS[key] = widget


def unregister_widget_key(key, widget):
    stack = _WIDGET_KEY_STACKS.get(key)
    if not stack:
        return
    try:
        stack.remove(widget)
    except ValueError:
        return
    if stack:
        _WIDGETS[key] = stack[-1]
    else:
        _WIDGET_KEY_STACKS.pop(key, None)
        _WIDGETS.pop(key, None)


def get_widget_by_key(key):
    return _WIDGETS.get(key)


def register_widget_event_target(widget):
    """Register a mounted widget for internal event delivery (never by user key)."""
    _EVENT_TARGETS[widget._event_id] = widget


def get_widget_by_event_id(event_id):
    return _EVENT_TARGETS.get(event_id)


def unregister_widget_event_target(widget):
    if _EVENT_TARGETS.get(widget._event_id) is widget:
        _EVENT_TARGETS.pop(widget._event_id, None)


def _is_reactive_value(value):
    if isinstance(value, (State, Computed)):
        return True
    if isinstance(value, type):
        return False
    if callable(value) and not hasattr(value, "_java_class"):
        return True
    return False


def _accepts_event(handler):
    # Plain Python callbacks have a stable positional count in the code
    # object. Re-read it on dispatch so replacing a handler needs no cache.
    bound = type(handler) is MethodType
    fn = handler.__func__ if bound else handler
    if (type(fn) is FunctionType and not hasattr(fn, "__wrapped__")
            and not hasattr(fn, "__signature__") and not hasattr(fn, "__text_signature__")):
        code = fn.__code__
        return code.co_argcount > int(bound) or bool(code.co_flags & 0x04)  # CO_VARARGS

    # Respect decorated signatures, partials, builtins and callable objects.
    import inspect
    try:
        sig = inspect.signature(handler)
    except (TypeError, ValueError):
        return True
    return any(p.kind in (p.POSITIONAL_ONLY, p.POSITIONAL_OR_KEYWORD, p.VAR_POSITIONAL)
               for p in sig.parameters.values())


def invoke_handler(handler, value=None, label="callback"):
    """Invoke a user event handler with 0 args or 1 value arg by its arity."""
    if handler is None:
        return None
    try:
        return handler(value) if _accepts_event(handler) else handler()
    except Exception:
        _errors.print_error()
        return None


class _EventHandlerDescriptor:
    def __init__(self, event):
        self.event = event

    def __get__(self, obj, objtype=None):
        if obj is None:
            return self
        return _BoundEvent(obj, self.event)

    def __set__(self, obj, fn):
        obj._set_event_handler(self.event, fn)


class _BoundEvent:
    """Callable view of an event handler: ``w.on_click = fn`` or ``w.on_click(fn)``."""

    def __init__(self, obj, event):
        self._obj = obj
        self._event = event

    def __call__(self, fn):
        self._obj._set_event_handler(self._event, fn)
        return self._obj

    def __eq__(self, other):
        return self._obj._events.get(self._event) == other

    def __bool__(self):
        return self._obj._events.get(self._event) is not None

    def __repr__(self):
        return "<event %s of %s>" % (self._event, self._obj._key)


class _BuilderGroup:
    """Collect a mounted container's with-block until constructors finish."""

    __slots__ = ("target", "_children")
    _parent = None

    def __init__(self, target):
        self.target = target
        self._children = []

    def _add_initial_child(self, child):
        self._children.append(child)
        child._claim_parent(self)

    def finish(self, commit):
        for child in self._children:
            child._release_parent(self)
            child._auto_attached = None
        if commit:
            self.target.add_all(self._children)


class _MountBatch:
    """Reserve validated roots through preparation, native build and binding.

    The container owns native rollback. Only after it has detached failed
    roots can this guard release subscriptions, keys and temporary views.
    No user callbacks or Java calls run under the reservation lock.
    """

    __slots__ = ("roots", "notifications", "cleanup")
    _lock = threading.Lock()

    def __init__(self, roots, *, cleanup=True):
        self.roots = roots
        self.notifications = []
        self.cleanup = cleanup

    def __enter__(self):
        with self._lock:
            for root in self.roots:
                if not root._is_fresh_root():
                    raise ValueError("widget %s must be a fresh root before mounting" % root._key)
            for root in self.roots:
                root._pending_attached = True
        return self

    def prepare(self):
        for root in self.roots:
            root._prepare_tree()

    def bind(self):
        for root in self.roots:
            if not root._disposed:
                root._bind_reactive_tree(self.notifications)

    def __exit__(self, exc_type, exc, tb):
        try:
            if exc_type is not None and self.cleanup:
                for root in reversed(self.roots):
                    if root._parent is None:
                        try:
                            root._dispose_subtree()
                        except BaseException:
                            _errors.print_error()
        finally:
            for root in self.roots:
                root._pending_attached = False
        if exc_type is None:
            for root, components in self.notifications:
                root._dispatch_mounted(components)


class Widget:
    """Base wrapper for one native Android View."""

    _java_class_name = "android.view.View"
    _default_width = WRAP_CONTENT
    _default_height = WRAP_CONTENT
    _allow_children = False
    # property definitions owned by this class: name -> props.PropDef
    _OWN_PROPS = {}
    _INITIAL_DEFAULTS = ()
    _PROP_INDEX = _property_index(BASE_PROPS)

    def __init_subclass__(cls, **kwargs):
        super().__init_subclass__(**kwargs)
        tables = (base.__dict__.get("_OWN_PROPS") for base in cls.__mro__)
        cls._PROP_INDEX = _property_index(*tables, BASE_PROPS)

    # event descriptors (supports ``widget.on_click = fn``)
    on_click = _EventHandlerDescriptor("click")
    on_long_click = _EventHandlerDescriptor("long_click")
    on_change = _EventHandlerDescriptor("change")
    on_text_change = _EventHandlerDescriptor("text")
    on_focus = _EventHandlerDescriptor("focus")

    def __init__(self, *children, **props):
        key = props.pop("key", None)
        legacy_children = props.pop("children", None)
        if legacy_children is not None:
            children = tuple(legacy_children) + tuple(children)
        self._key = str(key) if key is not None else _next_key()
        self._event_id = _next_event_id()
        self._type_name = type(self).__name__
        self._children = []
        self._parent = None
        self._view = None
        self._mounted = False
        self._disposed = False
        self._plain = {}
        self._reactive = {}
        self._resolved = {}
        self._unsubs = {}
        self._computed = []
        self._events = {}
        self._bound_events = set()
        self._has_animator = False
        self._layout_props = {}
        self._cleanup = []
        self._pending_attached = False
        self._auto_attached = None
        self._mount_job = None
        self._theme_unsub = None
        from .scope import create_scope

        self._widget_scope = create_scope("widget:" + self._type_name)

        for name, value in props.items():
            self._assign_initial(name, value)
        # Only fill missing canonical names. Aliases and reactive bindings
        # supplied by the caller take precedence over factory defaults.
        for name, value in self._INITIAL_DEFAULTS:
            if name not in self._plain and name not in self._reactive:
                self._plain[name] = value
        for child in children:
            self._add_initial_child(child)
        # Fluent ``with Container():`` builder style: when a container context
        # is active, newly created widgets are appended to it automatically.
        stack = _builder_stack()
        if stack and stack[-1] is not self:
            parent = stack[-1]
            parent._add_initial_child(self)
            self._auto_attached = parent

    # ---- with-context builder ----

    def __enter__(self):
        stack = _builder_stack()
        if not self._allow_children:
            raise TypeError("%s does not accept children" % self._type_name)
        if self._disposed:
            raise ValueError("%s is disposed" % self._type_name)
        stack.append(_BuilderGroup(self) if self._mounted else self)
        return self

    def __exit__(self, exc_type, exc, tb):
        stack = _builder_stack()
        if stack and stack[-1] is self:
            stack.pop()
        elif stack and isinstance(stack[-1], _BuilderGroup) and stack[-1].target is self:
            stack.pop().finish(exc_type is None)
        return False

    # ---- attribute-style property access ----

    def __getattr__(self, name):
        if name.startswith("_"):
            raise AttributeError(name)
        spec = type(self)._lookup_prop(name)
        if spec is not None:
            return self.get_prop(spec.name)
        raise AttributeError("%s has no attribute %r" % (type(self).__name__, name))

    def __setattr__(self, name, value):
        if name.startswith("_"):
            object.__setattr__(self, name, value)
            return
        try:
            spec = type(self)._lookup_prop(name)
        except Exception:
            spec = None
        if spec is not None:
            self.set_prop(spec.name, value)
            return
        object.__setattr__(self, name, value)

    # ---- property/props preparation ----

    @classmethod
    def _lookup_prop(cls, name):
        return cls._PROP_INDEX.get(name)

    def _canonical_prop(self, name):
        spec = self._lookup_prop(name)
        if spec is not None:
            return spec.name
        return name

    def _assign_initial(self, name, value):
        event = _EVENT_ALIASES.get(name)
        if event is not None:
            self._events[event] = value
            return
        canonical = self._canonical_prop(name)
        if canonical in _LAYOUT_PROPS or canonical in BASE_PROPS or self._lookup_prop(canonical) is not None:
            pass
        else:
            # keep unknown props to raise a precise build-time error later;
            # validate on the script thread immediately instead.
            raise ValueError(
                "%s has no property %r (available: %s)"
                % (self._type_name, name, ", ".join(sorted(self._property_names())))
            )
        if _is_reactive_value(value):
            self._reactive[canonical] = value
        else:
            self._plain[canonical] = value

    def _property_names(self):
        names = set(BASE_PROPS)
        for klass in type(self).__mro__:
            own = klass.__dict__.get("_OWN_PROPS")
            if own:
                for spec in own.values():
                    names.add(spec.name)
        return names

    _preinflated = False

    def _is_unmounted(self):
        return (not self._mounted and not self._disposed and not self._pending_attached
                and self._mount_job is None and (self._view is None or self._preinflated))

    def _is_fresh_root(self):
        return self._parent is None and self._is_unmounted()

    def _can_adopt(self, child):
        if not child._is_fresh_root():
            return False
        node = self
        while node is not None:
            if node is child:
                return False
            node = node._parent
        return True

    def _claim_parent(self, parent):
        """Link a validated child without allowing an implicit reparent."""
        if self._parent is not None and self._parent is not parent:
            raise ValueError("widget %s already has a parent" % self._key)
        self._parent = parent

    def _release_parent(self, parent):
        if self._parent is not parent:
            raise ValueError("cannot detach widget %s from another parent" % self._key)
        self._parent = None

    def _add_initial_child(self, child, *, first=False):
        if child is None:
            return
        if not isinstance(child, Widget):
            raise TypeError(
                "%s children must be widgets, got %r" % (self._type_name, type(child).__name__)
            )
        if not self._allow_children:
            raise TypeError("%s does not accept children" % self._type_name)
        if child is self:
            raise ValueError("widget cannot be its own child")
        if self._disposed or not child._is_unmounted():
            raise ValueError("cannot attach disposed or mounted widget %s" % child._key)
        if child._parent is not None:
            # A widget constructed inside an active ``with`` container was
            # auto-appended to that container; when it is passed explicitly
            # as a child of a newly built parent (e.g. ``Row(Button())``),
            # move it to the explicit parent instead of failing.
            stack = _builder_stack()
            owner = child._parent
            if (
                child._auto_attached is owner
                and stack
                and stack[-1] is owner
                and owner is not self
            ):
                try:
                    owner._children.remove(child)
                except ValueError:
                    pass
                child._release_parent(owner)
                child._auto_attached = None
            else:
                raise ValueError("widget %s already has a parent" % child._key)
        child._auto_attached = None
        if first:
            self._children.insert(0, child)
        else:
            self._children.append(child)
        child._claim_parent(self)

    def _iter_tree(self):
        yield self
        for child in self._children:
            yield from child._iter_tree()

    # ---- reactive preparation ----

    def _prepare_tree(self):
        for widget in self._iter_tree():
            widget._prepare_reactive()

    def _prepare_reactive(self):
        for prop, source in list(self._reactive.items()):
            if isinstance(source, (State, Computed)):
                comp = source
            else:
                comp = Computed(source)
                self._computed.append(comp)
                self._reactive[prop] = comp
                source = comp
            self._resolved[prop] = comp.get()
        for prop, value in self._plain.items():
            self._resolved[prop] = value

    def _bind_reactive_tree(self, notifications=None):
        components = []
        for widget in self._iter_tree():
            if widget._disposed:
                continue
            widget._bind_reactive()
            if widget._mounted and type(widget)._notify_mounted is not None:
                components.append(widget)
        if components:
            if notifications is not None:
                notifications.append((self, components))
            else:
                self._dispatch_mounted(components)

    def _dispatch_mounted(self, components):
        host = get_host()
        if host.is_main_thread():
            host.post_callback(self._notify_mount_tree, components)
        else:
            self._notify_mount_tree(components)

    _notify_mounted = None

    def _notify_mount_tree(self, components=None):
        # Children finish before parents. Snapshot before invoking user code,
        # which may add or remove more children.
        if components is None:
            components = [w for w in self._iter_tree() if type(w)._notify_mounted is not None]
        for widget in reversed(components):
            widget._notify_mounted()

    def _bind_reactive(self):
        if self._theme_unsub is None and self._uses_theme_token():
            self._ensure_theme_watch()
        for prop, source in list(self._reactive.items()):
            if prop in self._unsubs:
                continue

            self._unsubs[prop] = self._subscribe_prop(prop, source)
            try:
                current = source.get()
            except Exception:
                _errors.print_error()
                continue
            if current != self._resolved.get(prop):
                self._queue_prop_update(prop, current)

    def _subscribe_prop(self, prop, source):
        def callback(_value=None):
            if not self._disposed and self._reactive.get(prop) is source:
                self._queue_prop_update(prop, source.get())

        unsubscribe = source.subscribe(callback)
        unlink = self._widget_scope.add_close(unsubscribe)

        def detach():
            unlink()
            unsubscribe()

        return detach

    # ---- theme token tracking ----

    @staticmethod
    def _is_theme_token(value):
        return isinstance(value, str) and value.startswith("@") and "/" not in value

    def _raw_prop_value(self, prop):
        if prop in self._reactive:
            source = self._reactive[prop]
            try:
                if isinstance(source, (State, Computed)):
                    return source.get()
                if callable(source) and not hasattr(source, "_java_class"):
                    return source()
            except Exception:
                return None
            return source
        return self._plain.get(prop)

    def _uses_theme_token(self):
        for prop in list(self._plain) + list(self._reactive):
            if self._is_theme_token(self._raw_prop_value(prop)):
                return True
        return False

    def _ensure_theme_watch(self):
        if self._theme_unsub is not None:
            return
        from .theme import subscribe_theme

        self._theme_unsub = subscribe_theme(self._on_theme_changed)

    def _on_theme_changed(self):
        if self._disposed:
            return
        for prop in list(self._plain) + list(self._reactive):
            raw = self._raw_prop_value(prop)
            if self._is_theme_token(raw):
                try:
                    self._queue_prop_update(prop, raw)
                except Exception:
                    _errors.print_error()

    # ---- main-thread construction ----

    def _context_main(self):
        return get_host().activity

    def _make_view_main(self):
        cls = JavaClass(self._java_class_name)
        return cls(self._context_main())

    def _create_view_main(self):
        return self._make_view_main()

    def _initialize_view_main(self):
        self._view = self._create_view_main()
        self._apply_prop_values_main()

    def _build_tree_main(self, parent=None):
        if self._disposed:
            return
        self._claim_parent(parent)
        self._initialize_view_main()
        _stats.record_widget(type(self).__name__)
        for event, handler in list(self._events.items()):
            if handler is not None:
                self._bind_event_main(event)
        self._build_children_main(self._children)
        self._after_build_main()
        self._mark_mounted()

    def _mark_mounted(self):
        """Publish the native view, key and event target as one mount step."""
        if self._mounted or self._disposed or self._view is None:
            raise ValueError("invalid mount state for widget %s" % self._key)
        self._mounted = True
        register_widget_key(self._key, self)
        register_widget_event_target(self)

    def _build_children_main(self, children):
        for child in children:
            child._build_tree_main(self)
            self._attach_child_view_main(child._view, child)

    def _apply_prop_values_main(self):
        for name, value in list(self._resolved.items()):
            self._apply_prop_main(name, value, initial=True)

    def _after_build_main(self):
        pass

    def _attach_child_view_main(self, child_view, child):
        raise TypeError("%s does not accept children" % self._type_name)

    def _apply_prop_main(self, name, value, initial=False):
        view = self._view
        if view is None:
            return
        if name in _LAYOUT_PROPS:
            self._layout_props[name] = value
            if not initial and self._parent is not None and self._parent._view is not None:
                self._refresh_layout_params_main()
            return
        if name == "padding":
            left, top, right, bottom = margins_tuple(value)
            view.setPadding(jint(left), jint(top), jint(right), jint(bottom))
            return
        if name == "background":
            view.setBackgroundColor(color_jint(value))
            return
        if name == "alpha":
            view.setAlpha(jfloat(float(value)))
            return
        if name == "visibility":
            view.setVisibility(visibility_value(value))
            return
        if name == "enabled":
            view.setEnabled(bool(value))
            return
        if name == "selected":
            view.setSelected(bool(value))
            return
        if name == "focusable":
            view.setFocusable(bool(value))
            return
        if name == "clickable":
            view.setClickable(bool(value))
            return
        if name == "content_description":
            view.setContentDescription("" if value is None else str(value))
            return
        if name == "elevation":
            view.setElevation(jfloat(float(dimension(value))))
            return
        if name == "gravity":
            view.setGravity(gravity_value(value))
            return
        if name == "rotation":
            view.setRotation(jfloat(float(value)))
            return
        if name == "rotation_x":
            view.setRotationX(jfloat(float(value)))
            return
        if name == "rotation_y":
            view.setRotationY(jfloat(float(value)))
            return
        if name == "scale_x":
            view.setScaleX(jfloat(float(value)))
            return
        if name == "scale_y":
            view.setScaleY(jfloat(float(value)))
            return
        if name == "translation_x":
            view.setTranslationX(jfloat(float(dimension(value))))
            return
        if name == "translation_y":
            view.setTranslationY(jfloat(float(dimension(value))))
            return
        if name == "min_width":
            view.setMinimumWidth(jint(int(dimension(value))))
            return
        if name == "min_height":
            view.setMinimumHeight(jint(int(dimension(value))))
            return
        if name == "max_width":
            view.setMaxWidth(jint(int(dimension(value))))
            return
        if name == "max_height":
            view.setMaxHeight(jint(int(dimension(value))))
            return
        spec = self._lookup_prop(name)
        if spec is None or spec.setter is None:
            raise ValueError("%s property %r has no native setter" % (self._type_name, name))
        arg = spec.convert(value, self)
        getattr(view, spec.setter)(arg)

    def _refresh_layout_params_main(self):
        parent = self._parent
        if parent is None or self._view is None or parent._view is None:
            return
        try:
            index = parent._children.index(self)
        except ValueError:
            index = 0
        lp = parent._child_lp_main(self, index)
        self._view.setLayoutParams(lp)

    # ---- layout params ----

    def _layout_size(self):
        width = self._layout_props.get("width", self._resolved.get("width", self._default_width))
        height = self._layout_props.get("height", self._resolved.get("height", self._default_height))
        return (
            MATCH_PARENT if width is None else size_value(width),
            MATCH_PARENT if height is None else size_value(height),
        )

    def _margins(self):
        margin = self._layout_props.get("margin", self._resolved.get("margin"))
        if margin is None:
            return (0, 0, 0, 0)
        return margins_tuple(margin)

    def _child_lp_main(self, child, index=0, extra_margins=(0, 0, 0, 0)):
        from .layouts import make_lp_for_parent

        lp, kind = make_lp_for_parent(self, child)
        l, t, r, b = child._margins()
        el, et, er, eb = extra_margins
        if l + el or t + et or r + er or b + eb:
            lp.setMargins(jint(l + el), jint(t + et), jint(r + er), jint(b + eb))
        if kind == "linear":
            weight = child._layout_props.get("weight", child._resolved.get("weight"))
            if weight is not None:
                # Field writes use the JVM field descriptor, not overload hints.
                lp.weight = float(weight)
        lg = child._layout_props.get("layout_gravity", child._resolved.get("layout_gravity"))
        if lg is not None and kind in ("linear", "frame"):
            lp.gravity = gravity_value(lg).value
        return lp

    def _make_root_lp_main(self):
        width, height = self._layout_size()
        width = MATCH_PARENT if "width" not in self._resolved else size_value(self._resolved["width"])
        height = MATCH_PARENT if "height" not in self._resolved else size_value(self._resolved["height"])
        lp = _FrameLayout_LP(jint(width), jint(height))
        lg = self._resolved.get("layout_gravity")
        if lg is not None:
            lp.gravity = gravity_value(lg).value
        return lp

    # ---- events ----

    def _bind_event_main(self, event):
        if event in self._bound_events:
            return
        view = self._view
        if event == "click":
            self._set_clickable_if_needed_main()
            _events.bind_click(view, self._event_id)
        elif event == "long_click":
            _events.bind_long_click(view, self._event_id)
        elif event == "focus":
            _events.bind_focus(view, self._event_id)
        elif event == "change":
            self._bind_change_event_main(view)
        elif event == "text":
            self._bind_text_event_main(view)
        else:
            raise ValueError("%s does not support event %r" % (self._type_name, event))
        self._bound_events.add(event)

    def _set_clickable_if_needed_main(self):
        try:
            self._view.setClickable(True)
        except Exception:
            pass

    def _bind_change_event_main(self, view):
        raise ValueError("%s does not support on_change" % self._type_name)

    def _bind_text_event_main(self, view):
        self._text_watcher = _events.bind_text_watcher(view, self)
        _events.suppress_text(view, False)

    def _set_event_handler(self, event, handler):
        if self._disposed:
            return
        self._events[event] = handler
        if self._mounted and handler is not None and event not in self._bound_events and self._view is not None:
            host = get_host()
            host.run_sync(lambda: self._bind_event_main(event))

    def _on(self, event, handler):
        self._set_event_handler(event, handler)
        return self

    # Only roots of reusable rows have a token. Include outer rows too, so
    # recycling an enclosing template invalidates events from nested lists.
    _row_token = None
    _binding_row = False

    def _binding_stamp(self, *, include_pending=False):
        node = self
        stamp = None
        while node is not None:
            token = node._row_token
            if token is False:
                return False
            if token is not None:
                if not include_pending and node._binding_row:
                    return False
                stamp = (token, stamp)
            node = node._parent
        return stamp

    def _dispatch_event(self, event, raw, stamp=None):
        if self._disposed or not self._mounted:
            return
        if event in ("click", "long_click") and self._resolved.get("enabled") is False:
            return
        handler = self._events.get(event)
        if stamp is not None and self._binding_stamp() != stamp:
            return
        from .scope import pop_scope, push_scope

        scope = self.scope
        pushed = scope is not None and not scope.disposed
        if pushed:
            push_scope(scope)
        try:
            value = self._normalize_event_value(event, raw)
            self._handle_internal_event(event, value)
            if handler is not None and (stamp is None or self._binding_stamp() == stamp):
                invoke_handler(handler, value, label="%s.%s" % (self._type_name, event))
        finally:
            if pushed:
                pop_scope(scope)

    def _normalize_event_value(self, event, raw):
        return raw

    def _handle_internal_event(self, event, value):
        pass

    # ---- dynamic updates ----

    def _queue_prop_update(self, prop, value):
        self._resolved[prop] = value
        if self._mounted and not self._disposed and self._theme_unsub is None and self._is_theme_token(value):
            self._ensure_theme_watch()
        if self._disposed or not self._mounted or self._view is None:
            return
        global _current_animation
        try:
            if _current_animation is None:
                from .anim import current_animation as _current_animation
            anim = _current_animation()
            if anim is not None:
                anim.record(self, prop, value)
                return
        except Exception:
            pass
        get_host().post_prop(self, prop, value)

    def _supersede_animation_main(self, name):
        # Android cancels an earlier animator only when it loses its last
        # property. A cancelled animator never calls its withEndAction.
        actions = self.__dict__.get("_animation_actions")
        if not actions:
            return
        for ref, remaining in list(actions.items()):
            if name in remaining:
                remaining.remove(name)
                if not remaining:
                    import javabridge
                    del actions[ref]
                    javabridge.release_object(ref)

    def animate(self, duration=300, delay=0, on_end=None, repeat=0, reverse=False, **props):
        """Animate native view properties on the main thread."""
        host = get_host()
        stamp = self._binding_stamp(include_pending=True)

        def _apply():
            view = self._view
            if (view is None or self._disposed or stamp is False
                    or self._binding_stamp(include_pending=True) != stamp):
                return
            animator = view.animate()
            self._has_animator = True
            animator.setDuration(jlong(int(duration)))
            animator.setStartDelay(jlong(int(delay)))
            if repeat:
                animator.setRepeatCount(jint(int(repeat)))
            if reverse:
                animator.setRepeatMode(jint(2))  # ViewPropertyAnimator.REVERSE
            for name, value in props.items():
                if isinstance(value, (State, Computed)):
                    value = value.get()
                elif callable(value) and not hasattr(value, "_java_class"):
                    value = value()
                method = _ANIM_METHODS.get(name)
                if method is not None:
                    if name.startswith("translation_"):
                        arg = jfloat(float(dimension(value)))
                    else:
                        arg = jfloat(float(value))
                    getattr(animator, method)(arg)
                    self._supersede_animation_main(name)
                else:
                    try:
                        self._apply_prop_main(name, value, initial=False)
                    except Exception:
                        _errors.print_error()
            if on_end is None:
                animator.start()
                return

            from wumin.proxy import JavaProxyMeta
            import javabridge
            widget = self

            def deliver():
                if not widget._disposed and widget._binding_stamp() == stamp:
                    invoke_handler(on_end, None, "animate.on_end")

            class _EndAction(JavaClass("java.lang.Runnable"), metaclass=JavaProxyMeta):
                def run(self):
                    ref = self.__proxy__.ref
                    if ref in widget._animation_actions:
                        del widget._animation_actions[ref]
                        javabridge.release_object(ref)
                        host.post_callback(deliver)

            action = _EndAction()
            ref = action.__proxy__.ref
            self.__dict__.setdefault("_animation_actions", {})[ref] = props.keys() & _ANIM_METHODS.keys()
            try:
                animator.withEndAction(action)
                animator.start()
            except BaseException:
                if ref in self._animation_actions:
                    del self._animation_actions[ref]
                    javabridge.release_object(ref)
                raise

        host.run_sync(_apply)
        return self

    def _cancel_animation_main(self, view):
        try:
            view.animate().cancel()
        finally:
            # Android skips withEndAction on cancellation. The bridge owns
            # a strong reference to each Runnable until explicitly released.
            import javabridge
            actions = self.__dict__.get("_animation_actions")
            while actions:
                javabridge.release_object(actions.popitem()[0])

    def cancel_animation(self):
        """Cancel any running ViewPropertyAnimator on this view."""
        view = self._view
        if view is not None:
            get_host().run_sync(lambda: self._cancel_animation_main(view))
        return self

    def set_prop(self, name, value):
        if self._disposed:
            return self
        event = _EVENT_ALIASES.get(name)
        if event is not None:
            self._set_event_handler(event, value)
            return self
        canonical = self._canonical_prop(name)
        # Stage a new computation and subscription before releasing the old
        # ones. A failing expression must leave the live property unchanged.
        comp = detach = None
        if _is_reactive_value(value):
            comp = value if isinstance(value, (State, Computed)) else Computed(value)
            ready = False
            try:
                if self._mounted and not self._disposed:
                    detach = self._subscribe_prop(canonical, comp)
                resolved = comp.get()
                if self._disposed:
                    return self
                ready = True
            finally:
                if not ready:
                    if detach is not None:
                        detach()
                    if comp is not value:
                        comp.dispose()

        old_unsub = self._unsubs.pop(canonical, None)
        if old_unsub is not None:
            try:
                old_unsub()
            except Exception:
                pass
        old_source = self._reactive.pop(canonical, None)
        if isinstance(old_source, Computed) and old_source in self._computed and old_source is not value:
            self._computed.remove(old_source)
            old_source.dispose()
        if comp is not None:
            self._plain.pop(canonical, None)
            if comp is not value:
                self._computed.append(comp)
            self._reactive[canonical] = comp
            if detach is not None:
                self._unsubs[canonical] = detach
            self._queue_prop_update(canonical, resolved)
        else:
            self._plain[canonical] = value
            if self._is_theme_token(value):
                self._ensure_theme_watch()
            self._queue_prop_update(canonical, value)
        return self

    def get_prop(self, name, default=None):
        canonical = self._canonical_prop(name)
        if canonical in self._resolved:
            return self._resolved[canonical]
        if canonical in self._layout_props:
            return self._layout_props[canonical]
        if canonical in self._plain:
            return self._plain[canonical]
        return default

    def describe(self):
        """Return a plain-Python snapshot of this widget and its subtree."""
        return {
            "type": type(self).__name__,
            "key": self._key,
            "xml_id": getattr(self, "_xml_id", None),
            "mounted": bool(getattr(self, "_mounted", False)),
            "disposed": bool(getattr(self, "_disposed", False)),
            "props": dict(self._resolved),
            "children": [child.describe() for child in self._children],
        }

    def describe_tree(self):
        return self.describe()

    # ---- chainable convenience ----

    def set(self, name, value):
        return self.set_prop(name, value)

    def on_cleanup(self, fn):
        """Register *fn* to run when this widget is disposed."""
        if not callable(fn):
            raise TypeError("on_cleanup expects a callable")
        if self._disposed:
            fn()
        else:
            self._cleanup.append(fn)
        return fn

    @property
    def scope(self):
        """Lifecycle scope tied to this widget."""
        return self._widget_scope

    def launch(self, awaitable_or_fn, *args, **kwargs):
        return self.scope.launch(awaitable_or_fn, *args, **kwargs)

    def delay(self, seconds, fn, *args):
        return self.scope.delay(seconds, fn, *args)

    def interval(self, seconds, fn, *args, immediate=False):
        return self.scope.interval(seconds, fn, *args, immediate=immediate)

    def watch(self, source, callback, immediate=True):
        return self.scope.watch(source, callback, immediate=immediate)

    def padding(self, value):
        return self.set_prop("padding", value)

    def margin(self, value):
        return self.set_prop("margin", value)

    def size(self, width, height=None):
        if height is None:
            height = width
        return self.set_prop("width", width).set_prop("height", height)

    def fill_width(self):
        return self.set_prop("width", MATCH_PARENT)

    def fill_height(self):
        return self.set_prop("height", MATCH_PARENT)

    def fill(self):
        return self.fill_width().fill_height()

    def weight(self, value=1.0):
        return self.set_prop("weight", value)

    def background(self, value):
        return self.set_prop("background", value)

    def background_color(self, value):
        return self.set_prop("background", value)

    def alpha(self, value):
        return self.set_prop("alpha", value)

    def visible(self, flag=True):
        return self.set_prop("visibility", VISIBLE if flag else GONE)

    def visibility(self, value):
        return self.set_prop("visibility", value)

    def enabled(self, flag=True):
        return self.set_prop("enabled", flag)

    def gravity(self, value):
        return self.set_prop("gravity", value)

    def layout_gravity(self, value):
        return self.set_prop("layout_gravity", value)

    # Legacy chainable setter aliases (``Text("hi").text_size(18)``); both
    # constructor props and ``set_prop`` remain the primary API.
    def text(self, *args):
        if len(args) == 1:
            return self.set_prop("text", args[0])
        if not args:
            return self.get_prop("text")
        raise TypeError("text() takes at most 1 argument")

    def text_size(self, value):
        return self.set_prop("text_size", value)

    def text_color(self, value):
        return self.set_prop("text_color", value)

    def hint(self, value):
        return self.set_prop("hint", value)

    def checked(self, value=True):
        return self.set_prop("checked", value)

    def progress(self, value):
        return self.set_prop("progress", value)

    def max(self, value):
        return self.set_prop("max", value)

    def spacing(self, value):
        return self.set_prop("spacing", value)

    def orientation(self, value):
        return self.set_prop("orientation", value)

    def src(self, value):
        return self.set_prop("src", value)

    def content_description(self, value):
        return self.set_prop("content_description", value)

    # ---- tree mounting / removal ----

    @property
    def view(self):
        if self._view is None and not self._disposed:
            self._mount_tree()
        return self._view

    def _mount_tree(self):
        if self._mounted or self._disposed:
            return self
        host = get_host()
        with _MountBatch((self,)) as batch:
            batch.prepare()
            host.run_sync(lambda: self._build_tree_main(None))
            batch.bind()
        return self

    def mount_progressive(self, *, budget_ms=8.0, on_done=None, on_error=None, adaptive=False):
        """Mount this tree in cancellable main-thread slices (~budget_ms each)."""
        if self._mounted or self._disposed:
            return self
        from .mount import start_progressive_mount

        return start_progressive_mount(
            self, budget_ms=budget_ms, on_done=on_done, on_error=on_error, adaptive=adaptive
        )

    def add(self, *children):
        return self.add_all(children)

    def add_child(self, child):
        return self.add_all([child])

    def add_all(self, children):
        if self._disposed:
            raise ValueError("%s is disposed" % self._type_name)
        # An iterator can reparent an earlier yield or dispose this container.
        # Finish running user code before checking any ownership.
        new_children = [child for child in children if child is not None]
        if self._disposed:
            raise ValueError("%s is disposed" % self._type_name)
        seen = set()
        for child in new_children:
            if not isinstance(child, Widget):
                raise TypeError("children must be widgets, got %r" % (type(child).__name__,))
            if id(child) in seen:
                raise ValueError("duplicate child widget in add_all")
            seen.add(id(child))
            if not self._can_adopt(child):
                raise ValueError("widget %s must be a fresh root and cannot create a cycle" % child._key)
            if not self._allow_children:
                raise TypeError("%s does not accept children" % self._type_name)
        if not new_children:
            return self
        with _MountBatch(new_children) as batch:
            if not self._mounted:
                for child in new_children:
                    child._claim_parent(self)
                self._children.extend(new_children)
                return self
            host = get_host()
            batch.prepare()
            try:
                host.run_sync(lambda: self._attach_dynamic_main(new_children))
                batch.bind()
            except BaseException:
                if any(child._parent is self for child in new_children):
                    try:
                        host.run_sync(lambda: self._detach_batch_main(new_children))
                    except BaseException:
                        _errors.print_error()
                        for child in new_children:
                            if child._parent is self:
                                self._children.remove(child)
                                child._release_parent(self)
                raise
        return self

    def _attach_dynamic_main(self, new_children):
        if self._disposed or any(child._disposed for child in new_children):
            raise ValueError("cannot attach a disposed widget")
        for child in new_children:
            child._claim_parent(self)
            self._children.append(child)
        try:
            self._build_children_main(new_children)
        except BaseException:
            # Do not leave a partial batch on screen until the next main task.
            self._detach_batch_main(new_children)
            raise

    def _detach_batch_main(self, children):
        for child in reversed(children):
            if child._parent is not self:
                continue
            if self._view is not None and child._view is not None:
                try:
                    self._view.removeView(child._view)
                except Exception:
                    _errors.print_error()
            self._children.remove(child)
            child._release_parent(self)

    def clear(self):
        children = list(self._children)
        self._children = []
        if not children:
            return self
        if self._mounted:
            host = get_host()

            def detach_main():
                try:
                    self._view.removeAllViews()
                except Exception:
                    _errors.print_error()

            host.run_sync(detach_main)
        for child in children:
            child._release_parent(self)
            child._dispose_subtree()
        return self


    def remove(self, child):
        if child not in self._children:
            return self
        self._children.remove(child)
        if self._mounted:
            host = get_host()

            def remove_main():
                try:
                    self._view.removeView(child._view)
                except Exception:
                    _errors.print_error()

            host.run_sync(remove_main)
        child._release_parent(self)
        child._dispose_subtree()
        return self

    def _dispose_subtree(self):
        if self._disposed:
            return
        # Close the widget before any hook can reenter it through State, a
        # component unmount, a page callback or a child's cleanup.
        self._disposed = True
        self._dispose_contents()

    def _dispose_contents(self):
        job = getattr(self, "_mount_job", None)
        if job is not None:
            try:
                job.cancel()
            except Exception:
                _errors.print_error()
            self._mount_job = None
        if self._view is not None and self._has_animator:
            try:
                view = self._view
                host = get_host()
                host.post(lambda: self._cancel_animation_main(view))
            except Exception:
                pass
        for child in list(self._children):
            try:
                child._dispose_subtree()
            except BaseException:
                _errors.print_error()
        for unsub in list(self._unsubs.values()):
            try:
                unsub()
            except Exception:
                pass
        self._unsubs.clear()
        for comp in list(self._computed):
            try:
                comp.dispose()
            except Exception:
                pass
        self._computed.clear()
        if self._theme_unsub is not None:
            try:
                self._theme_unsub()
            except Exception:
                pass
            self._theme_unsub = None
        for fn in list(self._cleanup):
            try:
                fn()
            except BaseException:
                _errors.print_error()
        self._cleanup.clear()
        try:
            self._widget_scope.dispose()
        except Exception:
            _errors.print_error()
        if self._view is not None and self._bound_events:
            try:
                _events.unregister(self._view)
            except Exception:
                pass
        unregister_widget_event_target(self)
        unregister_widget_key(self._key, self)
        self._mounted = False
        self._view = None
