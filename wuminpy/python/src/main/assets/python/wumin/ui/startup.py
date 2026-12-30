"""Optional startup diagnostics. Only imported when measuring a real window."""

import time

from wumin.bridge import JavaClass
from wumin.proxy import JavaProxyMeta


class _DrawListener(JavaClass("android.view.ViewTreeObserver$OnDrawListener"),
                    metaclass=JavaProxyMeta):
    def onDraw(self):
        probe = self._probe
        if probe is not None:
            probe.on_draw()


class StartupProbe:
    """Measure draw start, script responsiveness and gaps between vsync timestamps."""

    def __init__(self, app, host):
        self.app = app
        self.host = host
        self.resumed = False
        self.drawn = False
        self.sent = False
        self.complete = False
        self.closed = False
        self.listener = None
        self.view = None
        self.previous = None
        self.frames = 0
        self.missed = 0
        self.max_gap_ns = 0
        self.refresh_hz = 0.0

    def prepare(self):
        """Create the listener proxy on the script thread (off the main thread)."""
        mark = time.perf_counter()
        listener = _DrawListener()
        listener._probe = self
        self.listener = listener
        self._prepared_timings = {
            "listener_create": round((time.perf_counter() - mark) * 1000.0, 3)
        }
        return self

    def start(self):
        timings = dict(getattr(self, "_prepared_timings", {}) or {})
        mark = time.perf_counter()
        from wumin.util.context import get_script_refresh_hz

        rate = get_script_refresh_hz(self.host.activity)
        if rate is None:
            display = self.host.activity.getWindowManager().getDefaultDisplay()
            rate = float(display.getRefreshRate())
        self.refresh_hz = rate
        now = time.perf_counter()
        timings["display"] = round((now - mark) * 1000.0, 3)
        mark = now
        if self.listener is None:
            self.listener = _DrawListener()
            self.listener._probe = self
            timings["listener_create"] = round((time.perf_counter() - mark) * 1000.0, 3)
            mark = time.perf_counter()
        else:
            timings.setdefault("listener_create", 0.0)
        self.view = self.app._root._view
        self.view.getViewTreeObserver().addOnDrawListener(self.listener)
        now = time.perf_counter()
        timings["listener_add"] = round((now - mark) * 1000.0, 3)
        mark = now
        if not self.host.post_frame(self._sample):
            self.close()
        self.start_timings = timings
        self.start_timings["post_frame"] = round((time.perf_counter() - mark) * 1000.0, 3)

    def on_draw(self):
        if self.drawn or self.closed:
            return
        root = self.app._root
        view = root._view
        if view is None or not view.isShown() or view.getWidth() <= 0 or view.getHeight() <= 0:
            return
        if root._children and not any(child._mounted for child in root._children):
            return
        self.drawn = True
        self.app._mark("first_draw")
        # Android forbids removing an OnDrawListener during dispatch.
        self.host.post(self._after_draw)

    def _after_draw(self):
        self._detach()
        self._ping()

    def _ping(self):
        if not self.closed and self.resumed and not self.sent:
            self.sent = True
            self.host.post_callback(self._script_reply)

    def _script_reply(self):
        if not self.closed:
            self.host.post(self._ack)

    def _ack(self):
        if self.closed:
            return
        if self.resumed and self.view.isAttachedToWindow():
            self.app._mark("first_interactive")
        else:
            self.sent = False

    def _sample(self):
        if self.closed:
            return
        now = self.host.frame_time_ns
        if self.previous is not None:
            gap = now - self.previous
            self.max_gap_ns = max(self.max_gap_ns, gap)
            self.missed += max(0, round(gap * self.refresh_hz / 1e9) - 1)
        self.previous = now
        self.frames += 1
        if self.drawn and self.listener is None:
            self._ping()
        marks = self.app._timings
        if "mount_done" in marks and "first_interactive" in marks:
            self.complete = True
            self.close()
        elif self.frames >= 1200 or not self.host.post_frame(self._sample):
            self.close()

    def stats(self):
        return {
            "refresh_hz": self.refresh_hz,
            "frame_callbacks": self.frames,
            "missed_vsync_intervals": self.missed,
            "max_frame_gap_ms": self.max_gap_ns / 1e6,
            "complete": self.complete,
            "probe_timings": dict(getattr(self, "start_timings", {}) or {}),
        }

    def _detach(self):
        if self.listener is not None:
            listener, self.listener = self.listener, None
            listener._probe = None
            from .events import release_listener
            try:
                if self.view is not None:
                    observer = self.view.getViewTreeObserver()
                    if observer.isAlive():
                        observer.removeOnDrawListener(listener)
            finally:
                release_listener(listener)

    def close(self):
        if self.closed:
            return
        self.closed = True
        try:
            self._detach()
        finally:
            self.app = self.host = self.view = None
