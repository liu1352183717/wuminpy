#!/usr/bin/env python3
"""Migrate old wumin_ui2 scripts (``.ui2.py``) to the unified ``wumin.ui`` API.

This is a conservative, opt-in helper for this repository's own examples and
tests.  It does NOT scan the whole project or touch user scripts unless the
caller passes explicit paths.  Default mode is dry-run; pass ``--apply`` to
write changes in place.

Usage::

    python tools/migrate_ui2_to_ui.py path/to/file.ui2.py ...
    python tools/migrate_ui2_to_ui.py --apply path/to/dir

Conversions performed:
- file name ``*.ui2.py`` -> ``*.ui.py``
- ``from wumin_ui2 import ...`` -> ``from wumin.ui import ...``
- ``import wumin_ui2`` -> ``import wumin.ui`` (report)
- ``App(root).run()`` -> ``app = App(); app.root = root; app.run()`` (simple single-line case, reported)
- ``ui2`` mentions / ``Node`` imports are reported for manual review.

Anything this tool cannot prove safe is left untouched and reported.
"""
from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

_IMPORT_RE = re.compile(r"^(\s*)from\s+wumin_ui2(\.[\w.]+)?\s+import\s+", re.M)
_IMPORT_NS_RE = re.compile(r"^(\s*)import\s+wumin_ui2\b", re.M)
_APP_RUN_RE = re.compile(
    r"^(?P<indent>\s*)(?P<var>[A-Za-z_]\w*)\s*=\s*App\((?P<arg>.+)\)\s*\n(?P=indent)(?P=var)\.run\(\)\s*$",
    re.M,
)


def _convert_source(text: str) -> tuple[str, list[str]]:
    notes: list[str] = []
    out = text
    out, n = _IMPORT_RE.subn(lambda m: "%sfrom wumin.ui%s import " % (m.group(1), m.group(2) or ""), out)
    if n:
        notes.append("rewrote %d wumin_ui2 import line(s)" % n)
    out, n2 = _IMPORT_NS_RE.subn(r"\1import wumin.ui", out)
    if n2:
        notes.append("rewrote %d namespace import(s); qualify names manually" % n2)
    # Single-line App(root).run() pattern only; multi-line is left for review.
    def repl(m):
        indent = m.group("indent")
        var = m.group("var")
        arg = m.group("arg").strip()
        notes.append("expanded %s = App(%s).run() into root assignment" % (var, arg))
        return "%s%s = App()\n%s%s.root = %s\n%s%s.run()" % (indent, var, indent, var, arg, indent, var)
    out = _APP_RUN_RE.sub(repl, out)
    if "ui2" in out.lower():
        notes.append("still mentions ui2; manual review required")
    if re.search(r"\bNode\b", out):
        notes.append("mentions Node; new widgets are View wrappers, review rendering code")
    return out, notes


def migrate_file(path: Path, apply: bool) -> int:
    if not path.is_file():
        print("SKIP missing: %s" % path)
        return 1
    original = path.read_text(encoding="utf-8")
    converted, notes = _convert_source(original)
    target = path.with_name(path.name[:-len(".ui2.py")] + ".ui.py") if path.name.endswith(".ui2.py") else path
    changed = converted != original
    if not changed and target == path:
        print("OK no change: %s" % path)
        return 0
    print("%s %s -> %s" % ("APPLY" if apply else "DRY", path, target))
    for note in notes:
        print("  note: %s" % note)
    if apply:
        target.write_text(converted, encoding="utf-8")
        if target != path:
            path.unlink()
    return 0


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("paths", nargs="+", help="files or directories containing .ui2.py scripts")
    parser.add_argument("--apply", action="store_true", help="write changes (default: dry-run)")
    args = parser.parse_args(argv)
    files: list[Path] = []
    for raw in args.paths:
        p = Path(raw)
        if p.is_dir():
            files.extend(sorted(p.rglob("*.ui2.py")))
        else:
            files.append(p)
    if not files:
        print("No .ui2.py files found.")
        return 0
    rc = 0
    for file in files:
        rc |= migrate_file(file, args.apply)
    if not args.apply:
        print("Dry-run only. Re-run with --apply to write changes.")
    return rc


if __name__ == "__main__":
    sys.exit(main())
