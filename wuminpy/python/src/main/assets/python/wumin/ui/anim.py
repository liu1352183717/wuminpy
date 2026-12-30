"""Animation helpers for wumin.ui.

Usage::

    widget.animate(alpha=0.5, translation_y="40dp", duration=300)
    with animation(duration=300):
        widget.alpha = 0.0
"""

import threading

from wumin.bridge import JavaClass
from wumin.proxy import JavaProxyMeta

from . import _errors
from .state import flush_reactive_updates

_ctx = threading.local()


def current_animation():
    stack = getattr(_ctx, "stack", None)
    return stack[-1] if stack else None


class Animation:
    def __init__(self, duration=300, delay=0, **props):
        self.duration = duration
        self.delay = delay
        self.props = props
        self._entries = []

    def __enter__(self):
        flush_reactive_updates()
        stack = getattr(_ctx, "stack", None)
        if stack is None:
            stack = []
            _ctx.stack = stack
        stack.append(self)
        return self

    def record(self, widget, prop, value):
        self._entries.append((widget, prop, value))

    def __exit__(self, exc_type, exc, tb):
        stack = getattr(_ctx, "stack", None)
        if stack and stack[-1] is self:
            try:
                # Capture reactive writes before popping this animation scope.
                flush_reactive_updates()
            finally:
                stack.pop()
        if exc_type is not None:
            return False
        grouped = []
        index = {}
        for widget, prop, value in self._entries:
            idx = index.get(id(widget))
            if idx is None:
                index[id(widget)] = len(grouped)
                grouped.append((widget, {prop: value}))
            else:
                grouped[idx][1][prop] = value
        for widget, props in grouped:
            try:
                widget.animate(duration=self.duration, delay=self.delay, **props)
            except Exception:
                _errors.print_error()
        return False


def animation(**props):
    return Animation(**props)


class Transition:
    """Base page transition: sets a starting state then animates to rest."""

    duration = 280

    def __init__(self, duration=280):
        self.duration = int(duration)

    def prepare(self, widget):
        pass

    def enter(self, widget):
        try:
            from .host import get_host

            get_host().run_sync(lambda: self._prepare_main(widget))
            widget.animate(duration=self.duration, **self._animate_props())
        except Exception:
            _errors.print_error()
        return widget

    def _prepare_main(self, widget):
        pass

    def _animate_props(self):
        return {}


class FadeTransition(Transition):
    def __init__(self, duration=250):
        super().__init__(duration)

    def _prepare_main(self, widget):
        view = widget._view
        if view is not None:
            view.setAlpha(0.0)

    def _animate_props(self):
        return {"alpha": 1.0}


class SlideTransition(Transition):
    """Slide in from a direction: left, right, up or down."""

    def __init__(self, direction="right", distance="320dp", duration=280):
        super().__init__(duration)
        self.direction = direction
        self.distance = distance

    def _offset_px(self):
        from wumin.jtypes import jfloat
        from .props import dimension
        return jfloat(float(dimension(self.distance)))

    def _prepare_main(self, widget):
        view = widget._view
        if view is None:
            return
        d = self.direction
        off = self._offset_px()
        if d in ("left", "from_left"):
            view.setTranslationX(jfloat(-float(off)))
        elif d in ("right", "from_right"):
            view.setTranslationX(off)
        elif d in ("up", "from_top"):
            view.setTranslationY(jfloat(-float(off)))
        elif d in ("down", "from_bottom"):
            view.setTranslationY(off)

    def _animate_props(self):
        if self.direction in ("left", "from_left", "right", "from_right"):
            return {"translation_x": 0.0}
        return {"translation_y": 0.0}


class ScaleTransition(Transition):
    def __init__(self, from_scale=0.92, duration=250):
        super().__init__(duration)
        self.from_scale = float(from_scale)

    def _prepare_main(self, widget):
        view = widget._view
        if view is None:
            return
        view.setScaleX(self.from_scale)
        view.setScaleY(self.from_scale)
        view.setAlpha(0.4)

    def _animate_props(self):
        return {"scale_x": 1.0, "scale_y": 1.0, "alpha": 1.0}


def _find_widget_by_key(root, key):
    if root is None:
        return None
    if hasattr(root, "_iter_tree"):
        for widget in root._iter_tree():
            if getattr(widget, "_key", None) == str(key):
                return widget
    return None


def _view_window_rect_main(view):
    """Return ``(x, y, width, height)`` of *view* in window coordinates."""
    from wumin.bridge import JavaClass
    from wumin.jtypes import jint, jint_array

    location = jint_array([0, 0])
    view.getLocationInWindow(location)
    array = JavaClass("java.lang.reflect.Array")
    x = int(array.get(location, jint(0)))
    y = int(array.get(location, jint(1)))
    return (x, y, int(view.getWidth()), int(view.getHeight()))


class SharedElementTransition(Transition):
    """Shared-element page transition.

    ``source`` is a Widget, a widget ``key`` inside the page being left, or a
    callable returning a Widget.  ``target`` is a Widget, a widget ``key``
    inside the destination page, or a callable receiving the destination root.
    The target's view is animated from the source view's window rect to its
    laid-out position.  When either end cannot be resolved the transition
    falls back to a fade.

    Multiple elements can be coordinated with ``pairs=[(source, target), ...]``
    (or ``elements=``).  ``reversed()`` swaps every pair so a pushed shared
    transition can automatically play back in the return direction.
    """

    def __init__(self, source=None, target=None, duration=300, *, pairs=None, elements=None):
        super().__init__(duration)
        self.source = source
        self.target = target
        source_pairs = pairs if pairs is not None else elements
        if source_pairs is not None:
            self.pairs = [tuple(pair[:2]) for pair in source_pairs]
        elif source is not None or target is not None:
            self.pairs = [(source, target)]
        else:
            self.pairs = []
        self._source_rects = []
        self._source_rect = None

    def reversed(self):
        """Return a transition with source/target pairs swapped for back navigation."""
        return SharedElementTransition(
            pairs=[(target, source) for source, target in self.pairs],
            duration=self.duration,
        )

    @staticmethod
    def _resolve_widget(root, spec):
        if spec is None:
            return None
        if isinstance(spec, str):
            return _find_widget_by_key(root, spec)
        if callable(spec) and not hasattr(spec, "_java_class"):
            try:
                if spec is not None and root is not None and getattr(spec, "__code__", None) is not None:
                    try:
                        import inspect
                        params = [
                            p for p in inspect.signature(spec).parameters.values()
                            if p.kind in (p.POSITIONAL_ONLY, p.POSITIONAL_OR_KEYWORD)
                        ]
                        if len(params) >= 1:
                            candidate = spec(root)
                        else:
                            candidate = spec()
                    except Exception:
                        candidate = spec()
                else:
                    candidate = spec()
                if hasattr(candidate, "_key"):
                    return candidate
            except Exception:
                _errors.print_error()
                return None
        if hasattr(spec, "_key"):
            return spec
        return None

    def capture_source(self, root):
        """Capture the source widget rect (call before hiding the old page)."""
        from .host import get_host

        host = get_host()
        rects = []
        for source_spec, _target_spec in self.pairs:
            widget = self._resolve_widget(root, source_spec)
            if widget is None or getattr(widget, "_view", None) is None:
                rects.append(None)
                continue
            try:
                rect = host.run_sync(
                    lambda w=widget: _view_window_rect_main(w._view)
                    if getattr(w, "_view", None) is not None else None
                )
            except Exception:
                _errors.print_error()
                rect = None
            rects.append(rect)
        self._source_rects = rects
        self._source_rect = next((rect for rect in rects if rect), None)
        return self._source_rect

    def enter(self, widget):
        from .host import get_host

        host = get_host()
        entries = []
        for idx, (_source_spec, target_spec) in enumerate(self.pairs):
            source_rect = self._source_rects[idx] if idx < len(self._source_rects) else None
            if source_rect is None or source_rect[2] <= 0 or source_rect[3] <= 0:
                continue
            target_widget = self._resolve_widget(widget, target_spec)
            if target_widget is None or getattr(target_widget, "_view", None) is None:
                continue
            entries.append((target_widget, source_rect))
        if not entries:
            return FadeTransition(self.duration).enter(widget)
        for target_widget, source_rect in entries:
            self._schedule_target(host, target_widget, source_rect)
        return widget

    def _schedule_target(self, host, target_widget, source_rect):
        duration = self.duration
        owner = self

        def _prepare_main():
            from wumin.proxy import JavaProxyMeta

            view = target_widget._view
            if view is None:
                return
            import javabridge
            state = {"done": False, "proxy": None, "unlink": None}

            def detach():
                state["done"] = True
                proxy = state.pop("proxy", None)
                unlink = state.pop("unlink", None)
                if unlink is not None:
                    unlink()
                if proxy is not None:
                    try:
                        view.removeOnLayoutChangeListener(proxy)
                    finally:
                        javabridge.release_object(proxy.__proxy__.ref)

            def _run():
                if state["done"]:
                    return
                try:
                    if int(view.getWidth()) <= 0 or int(view.getHeight()) <= 0:
                        return
                except Exception:
                    return
                detach()
                try:
                    target_rect = _view_window_rect_main(view)
                    target_widget._has_animator = True
                    owner._animate_target_main(target_widget, source_rect, target_rect, duration)
                except Exception:
                    _errors.print_error()

            class _LayoutListener(JavaClass("android.view.View$OnLayoutChangeListener"), metaclass=JavaProxyMeta):
                def onLayoutChange(self, v, left, top, right, bottom, old_left, old_top, old_right, old_bottom):
                    _run()

            proxy = _LayoutListener()
            state["proxy"] = proxy
            try:
                view.addOnLayoutChangeListener(proxy)
                state["unlink"] = target_widget.scope.add_close(lambda: host.run_sync(detach))
                view.requestLayout()
            except BaseException:
                detach()
                raise
            # Re-attached pages may already be laid out with valid bounds.
            try:
                if int(view.getWidth()) > 0 and int(view.getHeight()) > 0 and view.isLaidOut():
                    _run()
            except Exception:
                pass

        try:
            host.run_sync(_prepare_main)
        except Exception:
            _errors.print_error()

    def _animate_target_main(self, widget, source_rect, target_rect, duration):
        from wumin.jtypes import jfloat, jlong

        view = widget._view
        sx, sy, sw, sh = [float(v) for v in source_rect]
        tx, ty, tw, th = [float(v) for v in target_rect]
        if tw <= 0 or th <= 0 or sw <= 0 or sh <= 0:
            return
        scale_x = max(0.05, sw / tw)
        scale_y = max(0.05, sh / th)
        source_cx = sx + sw / 2.0
        source_cy = sy + sh / 2.0
        target_cx = tx + tw / 2.0
        target_cy = ty + th / 2.0
        view.setPivotX(jfloat(tw / 2.0))
        view.setPivotY(jfloat(th / 2.0))
        view.setScaleX(jfloat(scale_x))
        view.setScaleY(jfloat(scale_y))
        view.setTranslationX(jfloat(source_cx - target_cx))
        view.setTranslationY(jfloat(source_cy - target_cy))
        view.setAlpha(jfloat(1.0))
        animator = view.animate()
        animator.scaleX(jfloat(1.0))
        animator.scaleY(jfloat(1.0))
        animator.translationX(jfloat(0.0))
        animator.translationY(jfloat(0.0))
        for name in ("scale_x", "scale_y", "translation_x", "translation_y"):
            widget._supersede_animation_main(name)
        animator.setStartDelay(jlong(0))
        animator.setDuration(jlong(int(duration)))
        animator.start()


def resolve_transition(transition):
    """Normalize ``None``/str/bool/Transition instance to a Transition or None."""
    if transition is None or transition is False:
        return None
    if isinstance(transition, Transition):
        return transition
    if transition is True:
        return FadeTransition()
    if isinstance(transition, str):
        name = transition.strip().lower()
        if name == "fade":
            return FadeTransition()
        if name == "scale":
            return ScaleTransition()
        if name in ("slide", "slide_left", "slide_right", "slide_up", "slide_down"):
            direction = {
                "slide": "right",
                "slide_left": "left",
                "slide_right": "right",
                "slide_up": "up",
                "slide_down": "down",
            }[name]
            return SlideTransition(direction)
    return FadeTransition()


class AnimationSequence:
    """Run a timed list of animation steps on one widget.

    Each step is a dict: ``{"duration": 200, "alpha": 0.5, ...}``.  Steps are
    scheduled with cumulative offsets; ``loop=True`` restarts after the last
    step until :meth:`cancel` is called or the widget is disposed.
    """

    def __init__(self, widget, steps, loop=False):
        if not isinstance(widget, object) or not hasattr(widget, "animate"):
            raise TypeError("AnimationSequence expects a Widget")
        self.widget = widget
        self.steps = [dict(s) for s in steps]
        self.loop = bool(loop)
        self._timers = []
        self._cancelled = False
        self._total = 0
        self._stamp = widget._binding_stamp(include_pending=True)

    def _active(self):
        return (not self._cancelled and not self.widget._disposed and self._stamp is not False
                and self.widget._binding_stamp(include_pending=True) == self._stamp)

    def start(self):
        if not self._active():
            return self
        offset = 0
        last_end = 0
        for raw_step in self.steps:
            step = dict(raw_step)
            duration = int(step.pop("duration", 300))
            delay = int(step.pop("delay", 0))
            on_end = step.pop("on_end", None)
            props = step

            def _run(p=dict(props), d=duration, e=on_end):
                if not self._active():
                    return
                try:
                    self.widget.animate(duration=d, on_end=e, **p)
                except Exception:
                    _errors.print_error()

            start_at = offset + delay
            self._timers.append(self.widget.scope.delay(start_at / 1000.0, _run))
            # Each step starts after the previous step has finished, so a
            # sequence plays one keyframe after another instead of all at once.
            offset = start_at + duration
            last_end = max(last_end, offset)
        self._total = last_end
        if self.loop and self.steps and not self._cancelled:
            self._timers.append(self.widget.scope.delay(max(self._total, 1) / 1000.0, self._restart))
        return self

    def _restart(self):
        if not self._active():
            return
        self._timers = []
        self.start()

    def cancel(self):
        active = self._active()
        self._cancelled = True
        for cancel in self._timers:
            try:
                cancel()
            except Exception:
                pass
        self._timers = []
        try:
            if active:
                self.widget.cancel_animation()
        except Exception:
            pass
        return self


def sequence(widget, *steps, loop=False):
    return AnimationSequence(widget, list(steps), loop=loop).start()
