"""Lightweight UI build statistics (item 4 of the rebuild roadmap).

Counters are intentionally tiny and Python-only: a widget type tally, text
batch hit rate, and why otherwise-batchable children fell back to the normal
per-widget build path.  They are exposed through ``wumin.ui.stats()`` and
``diag_get()["ui"]`` and reset with ``reset_stats()``.
"""

from collections import Counter

_WIDGETS = Counter()
_LEAVES = {"calls": 0, "children": 0}
_NESTED = {"calls": 0, "roots": 0, "nodes": 0}
_UPDATES = {"calls": 0, "setters": 0}
_BATCH = {
    "runs": 0,
    "calls": 0,
    "batched_children": 0,
    "short_runs": 0,
    "fallbacks": Counter(),
    "unsupported_props": Counter(),
}


def record_widget(name):
    _WIDGETS[name] += 1


def record_leaf_batch(count):
    _LEAVES["calls"] += 1
    _LEAVES["children"] += count


def record_nested_batch(roots, nodes):
    _NESTED["calls"] += 1
    _NESTED["roots"] += roots
    _NESTED["nodes"] += nodes


def record_update_batch(count):
    _UPDATES["calls"] += 1
    _UPDATES["setters"] += count


def record_batch_call(count):
    _BATCH["runs"] += 1
    _BATCH["calls"] += 1
    _BATCH["batched_children"] += count


def record_short_run(count):
    _BATCH["short_runs"] += 1


def record_fallback(reason, prop=None):
    _BATCH["fallbacks"][reason] += 1
    if prop:
        _BATCH["unsupported_props"][prop] += 1


def snapshot():
    return {
        "widgets_by_type": dict(_WIDGETS),
        "leaf_batch": dict(_LEAVES),
        "nested_batch": dict(_NESTED),
        "update_batch": dict(_UPDATES),
        "text_batch": {
            "runs": _BATCH["runs"],
            "calls": _BATCH["calls"],
            "batched_children": _BATCH["batched_children"],
            "short_runs": _BATCH["short_runs"],
            "fallbacks": dict(_BATCH["fallbacks"]),
            "unsupported_props": dict(_BATCH["unsupported_props"]),
        },
    }


def reset():
    _WIDGETS.clear()
    _LEAVES.update(calls=0, children=0)
    _NESTED.update(calls=0, roots=0, nodes=0)
    _UPDATES.update(calls=0, setters=0)
    _BATCH["runs"] = 0
    _BATCH["calls"] = 0
    _BATCH["batched_children"] = 0
    _BATCH["short_runs"] = 0
    _BATCH["fallbacks"].clear()
    _BATCH["unsupported_props"].clear()
