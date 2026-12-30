"""Roadmap 3/5: auto initial batch and recycled row templates."""
import json
import time
import traceback

from wumin.ui import App, Button, Column, LazyColumn, Row, State, Text
from wumin.ui.scheduler import sleep

results = []


def check(name, ok, **details):
    results.append(dict(name=name, ok=bool(ok), **details))


page = Column()
app = App(page)
clicked = []


class UserRow:
    created = 0
    binds = 0

    def create(self):
        UserRow.created += 1
        self.name = Text("")
        self.open = Button("view")
        return Row(self.name, self.open)

    def bind(self, item):
        UserRow.binds += 1
        self.name.text = str(item)

        def on_open():
            clicked.append(item)

        self.open.on_click(on_open)


def adapter_count(lazy):
    return int(app.host.run_sync(lambda: int(lazy.view.getAdapter().getItemCount())))


async def exercise():
    try:
        # auto: the first batch adapts to measured bind cost.
        data = State(list(range(200)))
        text_row = lambda i: Text("row-%d" % i).padding(8)
        auto = LazyColumn(data, text_row, initial_batch="auto",
                          height="400dp").fill_width()
        page.add(auto)
        await sleep(0.9)
        check("auto_batch_renders", adapter_count(auto) >= 3, count=adapter_count(auto))
        auto.scroll_to(150)
        await sleep(0.6)
        check("auto_batch_scroll",
              app.host.run_sync(lambda: auto.view.getLayoutManager().findViewByPosition(150) is not None))
        page.clear()
        await sleep(0.3)

        # Validation.
        bad = []
        for kwargs in ({"initial_batch": "bogus"}, {"initial_batch": -1},
                       {"template": UserRow, "builder": text_row},
                       {"template": UserRow, "retain_inputs": True}):
            try:
                if "template" in kwargs:
                    LazyColumn([], **kwargs)
                else:
                    LazyColumn([], text_row, **kwargs)
            except (ValueError, TypeError):
                bad.append(True)
            else:
                bad.append(False)
        check("validation_errors", all(bad), values=bad)

        # Template reuse: widgets are built once per holder and rebound.
        UserRow.created = 0
        UserRow.binds = 0
        clicked.clear()
        rows = State(list(range(200)))
        tpl = LazyColumn(rows, template=UserRow, key=lambda i: i,
                         initial_batch=4, height="400dp").fill_width()
        page.add(tpl)
        await sleep(0.9)
        created_first = UserRow.created
        ids_first = {id(v[0]) for v in tpl._controller._views.values()}
        check("template_created_some", created_first > 0, created=created_first)
        check("template_not_all_created", created_first < 60, created=created_first,
              held=len(ids_first))

        history = []
        for target in (40, 80, 120, 150, 100, 50, 0):
            tpl.scroll_to(target)
            await sleep(0.35)
            history.append((target, UserRow.created, UserRow.binds))
        created_after = UserRow.created
        check("template_reused_across_scroll",
              UserRow.binds >= UserRow.created + 5 and created_after < 80,
              before=created_first, after=created_after, binds=UserRow.binds, history=history)
        check("template_scroll_attached",
              app.host.run_sync(lambda: tpl.view.getLayoutManager().findViewByPosition(0) is not None))

        # Every retained holder's latest item must be reflected in its text.
        fresh_ok = True
        for holder_id, (child, item) in tpl._controller._views.items():
            if child._children[0]._resolved.get("text") != str(item):
                fresh_ok = False
                break
        check("template_text_rebound", fresh_ok)

        # Clicking a recycled holder must invoke the current row's handler.
        clicked.clear()
        target = next(iter(tpl._controller._views.values()))
        child, item = target
        app.host.events.put(("ui", child._children[1]._event_id, "click", ""))
        await sleep(0.4)
        check("template_click_current_item", clicked == [item],
              clicked=clicked, item=item)
        versions = [getattr(inst, "bind_version", 0) for inst in tpl._controller._templates.values()]
        check("template_bind_versions", bool(versions) and min(versions) >= 1, versions=versions)

        page.clear()
        await sleep(0.4)
        check("template_disposed",
              not tpl._controller._views and not tpl._controller._templates)
    except Exception:
        check("exception", False, error=traceback.format_exc())
    finally:
        app.stop()
        try:
            with open("/sdcard/PYScripts/ui_suite_templates.json", "w", encoding="utf-8") as out:
                json.dump(results, out, ensure_ascii=False)
        except Exception:
            pass


app.on_create(lambda: app.launch(exercise()))
app.run()
