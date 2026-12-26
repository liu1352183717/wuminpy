"""Script-thread asyncio scheduler for wumin.ui.

The Android host already delivers every UI event through a single FIFO
``EventQueue`` drained by ``App._loop`` on the script thread.  The scheduler
keeps its asyncio loop on that same thread: :meth:`Scheduler.pump` runs the
loop until the current ready/timer work is done and then returns control to
the event loop, which computes the next wake-up timeout from the loop's timer
heap instead of polling at a fixed rate.
"""

import asyncio
import functools
import threading
import traceback

_scheduler = None
_scheduler_lock = threading.Lock()


def set_scheduler(scheduler):
    global _scheduler
    with _scheduler_lock:
        _scheduler = scheduler


def get_scheduler():
    with _scheduler_lock:
        return _scheduler


class Scheduler:
    """Owns an asyncio event loop bound to the App script thread."""

    def __init__(self, host):
        self.host = host
        self.loop = asyncio.new_event_loop()
        asyncio.set_event_loop(self.loop)
        self._owner_thread = threading.get_ident()
        self._tasks = set()
        self._closed = False
        self._pumping = False

    # ---- wake helpers ----

    def wake_host(self):
        """Enqueue a no-op callback so ``EventQueue.get`` returns promptly."""
        if self._closed:
            return
        try:
            self.host.post_callback(lambda: None)
        except Exception:
            pass

    def call_later(self, seconds, callback):
        """Use one event loop for all UI timers, including registrations from workers."""
        if self._closed:
            raise RuntimeError("async scheduler is not running")
        handle = None
        deadline = self.loop.time() + seconds

        def arm():
            nonlocal handle
            if not self._closed:
                handle = self.loop.call_at(deadline, callback)

        def disarm():
            if handle is not None:
                handle.cancel()

        def dispatch(fn):
            if self._closed:
                return
            if threading.get_ident() == self._owner_thread:
                fn()
            else:
                self.loop.call_soon_threadsafe(fn)
                self.wake_host()

        dispatch(arm)
        return lambda: dispatch(disarm)

    def spawn(self, awaitable):
        """Schedule *awaitable* on the script-thread loop and return its Task."""
        if self._closed or self.loop.is_closed():
            raise RuntimeError("async scheduler is not running")
        task = asyncio.ensure_future(awaitable, loop=self.loop)
        self._tasks.add(task)

        def done(t):
            self._tasks.discard(t)
            if not t.cancelled():
                try:
                    exc = t.exception()
                except BaseException:
                    exc = None
                if exc is not None:
                    traceback.print_exception(type(exc), exc, exc.__traceback__)
            self.wake_host()

        task.add_done_callback(done)
        self.wake_host()
        return task

    # ---- pump / timing ----

    def pump(self):
        """Run currently ready callbacks and due timers once, then return."""
        if self._closed or self.loop.is_closed() or self._pumping:
            return
        self._pumping = True
        try:
            # ``call_soon(loop.stop)`` is processed after callbacks that were
            # already ready; run_forever therefore returns in the same tick.
            self.loop.call_soon(self.loop.stop)
            self.loop.run_forever()
        except BaseException:
            traceback.print_exc()
        finally:
            self._pumping = False

    def next_timeout(self, default=0.5):
        """Seconds until the next loop timer, or *default* when idle."""
        loop = self.loop
        if loop.is_closed():
            return default
        try:
            # A coroutine may have scheduled another step in the last pump.
            # Waiting for an unrelated UI event here adds up to 500 ms per await.
            if getattr(loop, "_ready", None):
                return 0.0
            scheduled = getattr(loop, "_scheduled", None)
            if scheduled:
                # asyncio maintains a min-heap. A cancelled root may wake us early,
                # but pump() removes it without scanning the heap on every UI event.
                delay = max(0.0, scheduled[0].when() - loop.time())
                return min(delay, default) if default is not None else delay
        except Exception:
            pass
        return default

    def close(self):
        if self._closed:
            return
        self._closed = True
        loop = self.loop
        # This loop belongs exclusively to the App. Include nested create_task()
        # calls, which do not pass through Scope.launch().
        tasks = {t for t in self._tasks if not t.done()}
        tasks.update(asyncio.all_tasks(loop))
        for task in tasks:
            try:
                task.cancel()
            except Exception:
                pass
        if tasks and not loop.is_closed():
            try:
                # A coroutine that suppresses CancelledError must not block UI teardown forever.
                done, pending = loop.run_until_complete(asyncio.wait(tasks, timeout=0.5))
                for task in done:
                    if not task.cancelled():
                        task.exception()
                for task in pending:
                    task.cancel()
                if pending:
                    loop.run_until_complete(asyncio.sleep(0))
            except BaseException:
                traceback.print_exc()
        self._tasks.clear()
        try:
            if not loop.is_closed():
                loop.close()
        except BaseException:
            traceback.print_exc()
        try:
            if asyncio.get_event_loop() is loop:
                asyncio.set_event_loop(None)
        except Exception:
            pass


async def run_in_thread(fn, *args, **kwargs):
    """Run a blocking callable on a worker thread, keeping the UI loop alive.

    Returns the callable's result when awaited.  A wake-up callback is posted
    to the host queue on completion so the script loop re-pumps promptly.
    """
    loop = asyncio.get_running_loop()
    call = functools.partial(fn, *args, **kwargs)
    future = loop.run_in_executor(None, call)

    def wake(_fut):
        sched = get_scheduler()
        if sched is not None:
            sched.wake_host()

    future.add_done_callback(wake)
    return await future


async def sleep(seconds):
    """Async sleep that yields to other UI work on the script thread."""
    await asyncio.sleep(max(0.0, float(seconds)))
