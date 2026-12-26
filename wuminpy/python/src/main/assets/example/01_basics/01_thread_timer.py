"""Thread, timer loop and UI-thread callback example."""

import queue
import threading
import time


events = queue.Queue()


def post_to_ui(message):
    try:
        from wumin.util.context import run_on_ui_thread, show_toast

        run_on_ui_thread(lambda: show_toast(message))
    except Exception as exc:
        print("ui callback skipped:", repr(exc), flush=True)


def worker(stop_event):
    for index in range(5):
        if stop_event.is_set():
            break
        events.put({"tick": index, "thread": threading.current_thread().name})
        time.sleep(0.25)
    events.put({"done": True})


def main():
    stop_event = threading.Event()
    thread = threading.Thread(target=worker, args=(stop_event,), name="example-worker")
    thread.start()

    while True:
        item = events.get()
        print("event:", item, flush=True)
        if item.get("tick") == 2:
            post_to_ui("worker reached tick 2")
        if item.get("done"):
            break

    thread.join(timeout=2)
    print("THREAD_TIMER_OK", flush=True)


main()
