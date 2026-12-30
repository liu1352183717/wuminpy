"""Router ownership and result delivery under cancellation and teardown."""
import asyncio
import json
import traceback

from wumin.ui import App, Column, Page, Router, Text
from wumin.ui.anim import Transition
from wumin.ui.host import get_host

root = Column()
app = App(root)
results = []


def check(name, ok, **details):
    results.append(dict(name=name, ok=bool(ok), **details))


def mounted():
    nav = Router({"/": lambda: Page(Text("home")), "/item": lambda: Page(Text("item"))})
    root.add(nav)
    nav.start()
    return nav


class BrokenTransition(Transition):
    def enter(self, widget):
        raise ValueError("transition failed")


async def wait_result(handle):
    return await handle


async def exercise():
    try:
        nav = mounted()
        handle = nav.push("/item")
        other = asyncio.create_task(wait_result(handle))
        for _ in range(12):
            task = asyncio.create_task(wait_result(handle))
            await asyncio.sleep(0)
            task.cancel()
            try:
                await task
            except asyncio.CancelledError:
                pass
        check("cancel_detaches_only_its_waiter", len(handle._callbacks) == 1,
              retained=len(handle._callbacks))
        nav.back(42)
        check("other_waiter_receives_result", await asyncio.wait_for(other, 1) == 42
              and await handle == 42 and not handle._callbacks)

        # Popping commits before the incoming page runs its transition.
        first = nav.push("/item")
        try:
            nav.back("back", transition=BrokenTransition())
        except ValueError:
            pass
        check("back_settles_despite_failed_transition", first.is_done()
              and first.result == "back" and nav.stack_depth == 1)
        handles = [nav.push("/item") for _ in range(2)]
        nav.set_transition(BrokenTransition())
        try:
            nav.pop_to("/", "pop")
        except ValueError:
            pass
        nav.set_transition(None)
        check("pop_to_settles_despite_failed_transition", nav.stack_depth == 1
              and all(h.is_done() and h.result == "pop" for h in handles))
        root.remove(nav)

        nav = mounted()
        home = nav.current
        middle = nav.push("/item")
        hidden = nav.current[2]
        top = nav.push("/item")
        nav.remove(hidden)
        check("remove_hidden_keeps_top", middle.is_done() and not top.is_done()
              and nav.current[3] is top and nav.stack_depth == 2)
        nav.remove(nav.current[2])
        check("remove_top_reveals_home", top.is_done() and nav.current is home
              and home[2]._route_visible
              and get_host().run_sync(lambda: int(home[2].view.getVisibility())) == 0)
        nav.clear()
        check("clear_releases_routes", nav.current is None and home[3].is_done()
              and not nav._children and not nav.export_state()["stack"])
        nav.start()
        check("clear_allows_restart", nav.stack_depth == 1 and nav.current[2]._route_visible)
        root.remove(nav)

        nav = mounted()
        original = nav.current[3]
        returned = []
        top = nav.push("/item", on_result=returned.append)
        waiter = asyncio.create_task(wait_result(top))
        await asyncio.sleep(0)
        root.remove(nav)
        await asyncio.sleep(0)
        await asyncio.sleep(0)
        check("dispose_settles_entire_stack", original.is_done() and top.is_done()
              and returned == [None] and waiter.done() and waiter.result() is None)
        if not waiter.done():
            waiter.cancel()
        check("dispose_drops_page_references", not nav._stack and not nav._children)

        # Removing the router from a hook must not build queued destinations.
        nav = mounted()
        queued, built = [], []
        nav.add_route("/late", lambda: built.append(True) or Page())

        def detach():
            queued.append(nav.push("/late"))
            root.remove(nav)

        nav.current[2].page_on_hide = detach
        pending = nav.push("/item")
        check("teardown_during_hide_cancels_commit", pending.is_done() and not nav._stack
              and not nav._children and not nav._pending_nav)
        check("teardown_skips_queued_builder", not built and len(queued) == 1
              and queued[0].is_done() and queued[0].result is None)

        # A failed restore must leave an empty router for App's initial route.
        nav = Router()
        root.add(nav)
        staged = []

        def enqueue(_params):
            staged.append(nav.current[3])
            staged.append(nav.push("/queued"))

        def broken():
            raise ValueError("cannot restore")

        nav.add_route("/", lambda: Page(on_create=enqueue))
        nav.add_route("/broken", broken)
        nav.add_route("/queued", lambda: Page())
        ok = nav.restore_stack({"stack": [{"path": "/"}, {"path": "/broken"}]})
        check("restore_rollback_discards_queued_navigation", not ok and not nav._stack
              and not nav._children and not nav._pending_nav)
        check("restore_rollback_settles_staged_handles", len(staged) == 2
              and all(h.is_done() and h.result is None for h in staged))
        root.remove(nav)
    except BaseException:
        check("exception", False, error=traceback.format_exc())
    finally:
        app.stop()


app.on_create(lambda: app.launch(exercise()))
app.run()
with open("/sdcard/PYScripts/ui_suite_route_lifetime.json", "w", encoding="utf-8") as out:
    json.dump(results, out)
