"""Script resource directory (``res/``) and ``R.*`` access.

Layouts live in ``<script_dir>/res/layout/*.xml``, values in
``<script_dir>/res/values/*.xml`` (plus ``values-night`` / ``values-land``),
and drawables in ``res/drawable*/``.  Scripts can rely on the :data:`R`
handle::

    layout = ui.inflate(R.layout.login)
    button("Go", text=@string/go)
    Text("Home", text_color=R.color.primary, padding=R.dimen.gap)

There is no AAPT2 step for plain scripts: the lightweight parser resolves
the same ``@string/`` / ``@color/`` / ``@dimen/`` / ``@style/`` references
and the integer id returned for ``R.layout`` is accepted by ``ui.inflate``.
"""

import os
import re
import sys

from .xml import ResourceResolver, XmlError, parse_xml

# Keep script layout ids away from host / Android compiled resources.
_LAYOUT_ID_BASE = 0x7F800000

_ID_RE = re.compile(r"@\+?id/([A-Za-z0-9_]+)")
_VALUE_KINDS = ("string", "color", "dimen", "integer", "bool", "style")


def _bool_value(text):
    low = str(text or "").strip().lower()
    if low in ("true", "1", "yes", "on"):
        return True
    if low in ("false", "0", "no", "off"):
        return False
    return bool(low)


class ScriptResources:
    """Merged view of one script directory's ``res/`` folder."""

    def __init__(self, base_dir):
        self.base_dir = base_dir
        self.res_dir = os.path.join(base_dir, "res")
        self.values = {}
        self.layouts = {}
        self.layout_ids = {}
        self.layout_names = {}
        self.drawables = {}
        self.ids = set()
        self._night = False
        self._land = False
        self.reload()

    # ---- scan ----

    def reload(self):
        self._night = _is_night()
        self._land = _is_landscape()
        values = {}
        for name in self._value_dirs():
            d = os.path.join(self.res_dir, name)
            if os.path.isdir(d):
                for fn in sorted(os.listdir(d)):
                    if fn.endswith(".xml"):
                        self._load_values_file(os.path.join(d, fn), values)
        # Resolve simple value aliases (e.g. <color name="alias">@color/brand).
        for _ in range(20):
            changed = False
            for key, val in list(values.items()):
                if (
                    isinstance(val, str)
                    and val.startswith("@")
                    and not val.startswith("@android:")
                    and not val.startswith("@+")
                ):
                    ref = val[1:]
                    if "/" not in ref:
                        continue
                    target = values.get(ref)
                    if target is None:
                        continue
                    if (
                        isinstance(target, str)
                        and target.startswith("@")
                        and not target.startswith("@android:")
                    ):
                        continue
                    values[key] = target
                    changed = True
            if not changed:
                break
        styles = {}
        parents = {}
        for key in list(values):
            if key.startswith("style/"):
                styles[key] = values.pop(key)
            elif key.startswith("@style_parent/"):
                parents[key[len("@style_parent/"):]] = values.pop(key)
        # Merge style parents (AAPT-like: dotted names inherit from the prefix,
        # and explicit parent="Base" / "@style/Base" is honoured).
        def _merged(name, seen):
            if name in seen:
                raise XmlError("cyclic style parent", "<style>", None)
            style = styles.get("style/" + name) or {}
            parent = parents.get(name)
            base = {}
            if parent and not str(parent).startswith("android:"):
                pname = str(parent).rsplit("/", 1)[-1]
                if "style/" + pname in styles:
                    base = _merged(pname, seen + (name,))
            base.update(style)
            return base
        for key in list(styles):
            short = key[len("style/"):]
            styles[key] = _merged(short, ())
        # Resolve @-references and ?attr tokens inside styles after all
        # values are collected.
        self.values = values
        self._resolve_style_refs(values, styles)
        for key, style in styles.items():
            self.values[key] = style
        # integer/bool keep Python types for direct Python usage; XML coercion
        # handles string values as well.
        for key, val in list(self.values.items()):
            if key.startswith("integer/"):
                try:
                    self.values[key] = int(str(val).strip())
                except ValueError:
                    pass
            elif key.startswith("bool/"):
                self.values[key] = _bool_value(val)

        layouts = {}
        for name in self._layout_dirs():
            d = os.path.join(self.res_dir, name)
            if not os.path.isdir(d):
                continue
            for fn in sorted(os.listdir(d)):
                if fn.endswith(".xml"):
                    key = fn.rsplit(".", 1)[0]
                    try:
                        with open(os.path.join(d, fn), "r", encoding="utf-8") as fh:
                            layouts[key] = fh.read()
                    except OSError as exc:
                        raise XmlError("cannot read layout %s: %s" % (fn, exc), fn, None)
        self.layouts = layouts
        self.layout_ids = {}
        self.layout_names = {}
        for index, name in enumerate(sorted(layouts)):
            rid = _LAYOUT_ID_BASE + index + 1
            self.layout_ids[rid] = name
            self.layout_names[name] = rid
        self.ids = set()
        for text in layouts.values():
            self.ids.update(_ID_RE.findall(text))

        self.drawables = {}
        for name in self._drawable_dirs():
            d = os.path.join(self.res_dir, name)
            if not os.path.isdir(d):
                continue
            for fn in sorted(os.listdir(d)):
                path = os.path.join(d, fn)
                if not os.path.isfile(path):
                    continue
                stem = fn.rsplit(".", 1)[0]
                # Later (higher density) dirs win.
                self.drawables[stem] = path

    def _value_dirs(self):
        dirs = ["values"]
        if self._night:
            dirs.append("values-night")
        if self._land:
            dirs.append("values-land")
            if self._night:
                dirs.append("values-land-night")
        return dirs

    def _layout_dirs(self):
        return ["layout", "layout-land"] if self._land else ["layout"]

    def _drawable_dirs(self):
        return [
            "drawable-xxxhdpi",
            "drawable-xxhdpi",
            "drawable-xhdpi",
            "drawable-hdpi",
            "drawable-mdpi",
            "drawable-ldpi",
            "drawable-nodpi",
            "drawable",
        ]

    def _load_values_file(self, path, out):
        fn = os.path.basename(path)
        try:
            with open(path, "r", encoding="utf-8") as fh:
                text = fh.read()
        except OSError as exc:
            raise XmlError("cannot read resource file %s: %s" % (path, exc), fn, None)
        node = parse_xml(text, fn)
        for child in node.children:
            local = child.tag.rsplit("}", 1)[-1].rsplit(".", 1)[-1].lower()
            name = child.attrs.get("name")
            if not name:
                continue
            if local == "style":
                style = out.get("style/" + name)
                if not isinstance(style, dict):
                    style = {}
                parent = child.attrs.get("parent")
                if parent:
                    out["@style_parent/" + name] = parent
                elif "." in name:
                    out["@style_parent/" + name] = name.rsplit(".", 1)[0]
                for item in child.children:
                    item_name = item.attrs.get("name")
                    if item_name:
                        style[item_name] = (item.text or "").strip()
                out["style/" + name] = style
            elif local == "string":
                out["string/" + name] = (child.text or "").strip()
            elif local in _VALUE_KINDS:
                out[local + "/" + name] = (child.text or "").strip()
            else:
                out[local + "/" + name] = (child.text or "").strip()

    def _resolve_style_refs(self, values, styles):
        # Resolve @-refs inside style item values now that base values exist.
        for style in styles.values():
            for key, val in list(style.items()):
                if isinstance(val, str) and val.startswith("@") and not val.startswith("@android:"):
                    resolved = values.get(val[1:])
                    if resolved is None:
                        raise XmlError(
                            "unresolved style reference %r" % val, "<style>", None
                        )
                    style[key] = resolved

    # ---- lookups ----

    def resolver(self):
        return ResourceResolver(self.values, "<resources>", self.layouts)

    def layout_name(self, rid):
        return self.layout_ids.get(int(rid)) if isinstance(rid, int) else None

    def layout_id(self, name):
        key = str(name)
        if key.startswith("@layout/"):
            key = key.split("/", 1)[1]
        if key not in self.layout_names:
            raise AttributeError("no layout resource %r in %s" % (name, self.res_dir))
        return self.layout_names[key]

    def resolve(self, kind, name):
        if kind == "layout":
            return self.layout_id(name)
        if kind == "id":
            if name not in self.ids:
                raise AttributeError("no id resource %r in %s" % (name, self.res_dir))
            return name
        if kind == "drawable":
            if name not in self.drawables:
                raise AttributeError(
                    "no drawable resource %r in %s" % (name, self.res_dir)
                )
            return self.drawables[name]
        if kind in _VALUE_KINDS:
            key = kind + "/" + str(name)
            if key not in self.values:
                raise AttributeError("no resource %r in %s" % (key, self.res_dir))
            return self.values[key]
        raise AttributeError("unknown R namespace %r" % kind)

    def __bool__(self):
        return bool(self.values or self.layouts or self.drawables)


class _RNamespace:
    def __init__(self, kind):
        self._kind = kind

    def __getattr__(self, name):
        if name.startswith("_"):
            raise AttributeError(name)
        return self._resolve().resolve(self._kind, name)

    def __getitem__(self, name):
        return self.__getattr__(name)

    def __dir__(self):
        bundle = self._resolve()
        kind = self._kind
        if kind == "layout":
            return sorted(bundle.layouts)
        if kind == "drawable":
            return sorted(bundle.drawables)
        if kind == "id":
            return sorted(bundle.ids)
        prefix = kind + "/"
        return sorted(k[len(prefix):] for k in bundle.values if k.startswith(prefix))

    def _resolve(self):
        return default_resources()


class _R:
    """Lazy resource id/value handle: ``R.layout.x``, ``R.string.x`` ..."""

    def __getattr__(self, kind):
        if kind.startswith("_"):
            raise AttributeError(kind)
        return _RNamespace(kind)

    def __dir__(self):
        return ["layout", "string", "color", "dimen", "integer", "bool", "style", "id", "drawable"]


R = _R()


def script_dir():
    """Best-effort directory of the running user script."""
    main = sys.modules.get("__main__")
    filename = getattr(main, "__file__", None)
    if filename and filename not in ("<stdin>", "<string>"):
        return os.path.dirname(os.path.abspath(filename))
    argv = sys.argv[0] if sys.argv else ""
    if argv and argv.endswith(".py"):
        return os.path.dirname(os.path.abspath(argv))
    return os.getcwd()


def _is_night():
    try:
        from .host import get_host
        from wumin.util.context import get_script_config

        activity = get_host().activity
        config = get_script_config(activity)
        if config is not None:
            return (config[0] & 0x30) == 0x20
        config = activity.getResources().getConfiguration()
        return int(config.uiMode) & 0x30 == 0x20
    except Exception:
        return False


def _is_landscape():
    try:
        from .host import get_host
        from wumin.util.context import get_script_config

        activity = get_host().activity
        config = get_script_config(activity)
        if config is not None:
            return config[1] == 2
        config = activity.getResources().getConfiguration()
        return int(config.orientation) == 2
    except Exception:
        return False


_CACHE = {}


def default_resources(base_dir=None):
    """Return (cached) resources for the current script's ``res/`` directory."""
    base = base_dir or script_dir()
    key = (base, _is_night(), _is_landscape())
    bundle = _CACHE.get(key)
    if bundle is None:
        bundle = ScriptResources(base)
        _CACHE[key] = bundle
    return bundle


def invalidate_resources():
    """Drop cached resource tables (used after editing ``res/`` files)."""
    _CACHE.clear()
