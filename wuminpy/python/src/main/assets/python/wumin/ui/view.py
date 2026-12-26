"""Lightweight native-view wrappers for wumin.ui.

A ``Widget`` is a thin Python handle for exactly one Android ``View``.
Building a tree is deferred and executed as one main-thread batch; after that
all mutations are queued to the main thread and applied directly to the
native view.  There is no persistent virtual tree or JSON render tree.
"""

import inspect
import itertools
import threading
import traceback

from wumin.bridge import JavaClass
from wumin.jtypes import jfloat, jint, jlong

from . import events as _events
from .host import get_host
from .props import (
    BASE_PROPS,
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
_WIDGETS = {}
_builder_local = threading.local()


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


def register_widget_key(key, widget):
    _WIDGETS[key] = widget


def get_widget_by_key(key):
    return _WIDGETS.get(key)


def _is_reactive_value(value):
    if isinstance(value, (State, Computed)):
        return True
    if isinstance(value, type):
        return False
    if callable(value) and not hasattr(value, "_java_class"):
        return True
    return False


def invoke_handler(handler, value=None, label="callback"):
    """Invoke a user event handler with 0 args or 1 value arg by its arity."""
    if handler is None:
        return None
    try:
        sig = inspect.signature(handler)
    except (TypeError, ValueError):
        return handler(value)
    positional = 0
    has_varargs = False
    for param in sig.parameters.values():
        if param.kind in (param.POSITIONAL_ONLY, param.POSITIONAL_OR_KEYWORD):
            positional += 1
        elif param.kind == param.VAR_POSITIONAL:
            has_varargs = True
    try:
        if positional == 0 and not has_varargs:
            return handler()
        return handler(value)
    except Exception:
        traceback.print_exc()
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


class Widget:
    """Base wrapper for one native Android View."""

    _java_class_name = "android.view.View"
    _default_width = WRAP_CONTENT
    _default_height = WRAP_CONTENT
    _allow_children = False
    # property definitions owned by this class: name -> props.PropDef
    _OWN_PROPS = {}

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
        stack.append(self)
        return self

    def __exit__(self, exc_type, exc, tb):
        stack = _builder_stack()
        if stack and stack[-1] is self:
            stack.pop()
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
        # 属性表在类定义后不再变化；按类缓存解析结果，避免每次设置/读取属性都
        # 遍历 MRO 与全部基础属性别名。
        cache = cls.__dict__.get("_PROP_CACHE")
        if cache is None:
            cache = {}
            setattr(cls, "_PROP_CACHE", cache)
        if name in cache:
            return cache[name]
        spec = cls._resolve_prop(name)
        cache[name] = spec
        return spec

    @classmethod
    def _resolve_prop(cls, name):
        for klass in cls.__mro__:
            own = klass.__dict__.get("_OWN_PROPS")
            if own:
                if name in own:
                    return own[name]
                for spec in own.values():
                    if name in spec.aliases or name in spec.xml_names:
                        return spec
        spec = BASE_PROPS.get(name)
        if spec is not None:
            return spec
        for candidate in BASE_PROPS.values():
            if name in candidate.aliases:
                return candidate
        return None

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

    def _add_initial_child(self, child):
        if child is None:
            return
        if not isinstance(child, Widget):
            raise TypeError(
                "%s children must be widgets, got %r" % (self._type_name, type(child).__name__)
            )
        if not self._allow_children:
            raise TypeError("%s does not accept children" % self._type_name)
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
                child._parent = None
                child._auto_attached = None
            else:
                raise ValueError("widget %s already has a parent" % child._key)
        child._auto_attached = None
        self._children.append(child)
        child._parent = self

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

    def _bind_reactive_tree(self):
        components = []
        for widget in self._iter_tree():
            widget._bind_reactive()
            if widget._mounted and type(widget)._notify_mounted is not None:
                components.append(widget)
        if components:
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

            self._subscribe_prop(prop, source)
            try:
                current = source.get()
            except Exception:
                traceback.print_exc()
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

        self._unsubs[prop] = detach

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
                    traceback.print_exc()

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
        self._parent = parent
        self._initialize_view_main()
        _stats.record_widget(type(self).__name__)
        for event, handler in list(self._events.items()):
            if handler is not None:
                self._bind_event_main(event)
        self._build_children_main(self._children)
        self._after_build_main()
        self._mounted = True
        register_widget_key(self._key, self)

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
            _events.bind_click(view, self._key)
        elif event == "long_click":
            _events.bind_long_click(view, self._key)
        elif event == "focus":
            _events.bind_focus(view, self._key)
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
        self._text_watcher = _events.bind_text_watcher(view, self._key)
        _events.suppress_text(view, False)

    def _set_event_handler(self, event, handler):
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

    def _binding_stamp(self):
        node = self
        stamp = None
        while node is not None:
            token = node._row_token
            if token is False:
                return False
            if token is not None:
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
        try:
            from .anim import current_animation

            anim = current_animation()
            if anim is not None:
                anim.record(self, prop, value)
                return
        except Exception:
            pass
        get_host().post_prop(self, prop, value)

    def animate(self, duration=300, delay=0, on_end=None, repeat=0, reverse=False, **props):
        """Animate native view properties on the main thread."""
        host = get_host()

        def _apply():
            view = self._view
            if view is None or self._disposed:
                return
            animator = view.animate()
            self._has_animator = True
            animator.setDuration(jlong(int(duration)))
            if delay:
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
                else:
                    try:
                        self._apply_prop_main(name, value, initial=False)
                    except Exception:
                        traceback.print_exc()
            if on_end is None:
                animator.start()
                return

            from wumin.proxy import JavaProxyMeta
            import javabridge
            widget = self

            def deliver():
                if not widget._disposed:
                    invoke_handler(on_end, None, "animate.on_end")

            class _EndAction(JavaClass("java.lang.Runnable"), metaclass=JavaProxyMeta):
                def run(self):
                    ref = self.__proxy__.ref
                    if ref in widget._animation_actions:
                        widget._animation_actions.remove(ref)
                        javabridge.release_object(ref)
                        host.post_callback(deliver)

            action = _EndAction()
            ref = action.__proxy__.ref
            self.__dict__.setdefault("_animation_actions", set()).add(ref)
            try:
                animator.withEndAction(action)
                animator.start()
            except BaseException:
                if ref in self._animation_actions:
                    self._animation_actions.remove(ref)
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
                javabridge.release_object(actions.pop())

    def cancel_animation(self):
        """Cancel any running ViewPropertyAnimator on this view."""
        view = self._view
        if view is not None:
            get_host().run_sync(lambda: self._cancel_animation_main(view))
        return self

    def set_prop(self, name, value):
        event = _EVENT_ALIASES.get(name)
        if event is not None:
            self._set_event_handler(event, value)
            return self
        canonical = self._canonical_prop(name)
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
        if _is_reactive_value(value):
            self._plain.pop(canonical, None)
            if isinstance(value, (State, Computed)):
                comp = value
            else:
                comp = Computed(value)
                self._computed.append(comp)
            self._reactive[canonical] = comp
            if self._mounted:
                self._subscribe_prop(canonical, comp)
            self._queue_prop_update(canonical, comp.get())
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
        self._prepare_tree()
        host.run_sync(lambda: self._build_tree_main(None))
        self._bind_reactive_tree()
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
        new_children = []
        for child in children:
            if child is None:
                continue
            if not isinstance(child, Widget):
                raise TypeError("children must be widgets, got %r" % (type(child).__name__,))
            if child._parent is not None:
                raise ValueError("widget %s already has a parent" % child._key)
            if not self._allow_children:
                raise TypeError("%s does not accept children" % self._type_name)
            new_children.append(child)
        if not new_children:
            return self
        if not self._mounted:
            for child in new_children:
                child._parent = self
                self._children.append(child)
            return self
        host = get_host()
        for child in new_children:
            child._prepare_tree()
        host.run_sync(lambda: self._attach_dynamic_main(new_children))
        for child in new_children:
            child._bind_reactive_tree()
        return self

    def _attach_dynamic_main(self, new_children):
        for child in new_children:
            child._parent = self
            self._children.append(child)
        try:
            self._build_children_main(new_children)
        except BaseException:
            for child in reversed(new_children):
                if child._view is not None:
                    self._view.removeView(child._view)
                self._children.remove(child)
                child._parent = None
                child._dispose_subtree()
            raise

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
                    traceback.print_exc()

            host.run_sync(detach_main)
        for child in children:
            child._parent = None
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
                    traceback.print_exc()

            host.run_sync(remove_main)
        child._parent = None
        child._dispose_subtree()
        return self

    def _dispose_subtree(self):
        if self._disposed:
            return
        job = getattr(self, "_mount_job", None)
        if job is not None:
            try:
                job.cancel()
            except Exception:
                traceback.print_exc()
            self._mount_job = None
        if self._view is not None and self._has_animator:
            try:
                view = self._view
                host = get_host()
                host.post(lambda: self._cancel_animation_main(view))
            except Exception:
                pass
        for child in list(self._children):
            child._dispose_subtree()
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
            except Exception:
                traceback.print_exc()
        self._cleanup.clear()
        try:
            self._widget_scope.dispose()
        except Exception:
            traceback.print_exc()
        if self._view is not None and self._bound_events:
            try:
                _events.unregister(self._view)
            except Exception:
                pass
        if _WIDGETS.get(self._key) is self:
            _WIDGETS.pop(self._key, None)
        self._disposed = True
        self._mounted = False
        self._view = None
