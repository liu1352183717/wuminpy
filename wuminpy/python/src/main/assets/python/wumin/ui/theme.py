"""Lightweight Material-like theme tokens for wumin.ui.

Usage::

    from wumin.ui import App, Theme, Column, Text, Button

    theme = Theme(primary="#6750A4", mode="system")
    Page(Column(Text("Hello", text_color="@on_surface", text_size="@title")))

Tokens start with ``@`` and resolve to concrete colors / sp sizes / dp
dimensions at property conversion time, so a theme switch re-applies them to
mounted widgets without rebuilding the tree.
"""

import threading
import traceback

_LIGHT = {
    "primary": "#6750A4",
    "on_primary": "#FFFFFF",
    "primary_container": "#EADDFF",
    "on_primary_container": "#21005D",
    "secondary": "#625B71",
    "on_secondary": "#FFFFFF",
    "secondary_container": "#E8DEF8",
    "on_secondary_container": "#1D192B",
    "surface": "#FFFBFE",
    "surface_variant": "#E7E0EC",
    "surface_container": "#F3EDF7",
    "on_surface": "#1C1B1F",
    "on_surface_variant": "#49454F",
    "outline": "#79747E",
    "outline_variant": "#CAC4D0",
    "error": "#B3261E",
    "on_error": "#FFFFFF",
    "error_container": "#F9DEDC",
    "success": "#2E6B3F",
    "warning": "#8A5300",
    "scrim": "#000000",
    "inverse_surface": "#313033",
    "inverse_on_surface": "#F4EFF4",
}

_DARK = {
    "primary": "#D0BCFF",
    "on_primary": "#381E72",
    "primary_container": "#4F378B",
    "on_primary_container": "#EADDFF",
    "secondary": "#CCC2DC",
    "on_secondary": "#332D41",
    "secondary_container": "#4A4458",
    "on_secondary_container": "#E8DEF8",
    "surface": "#141218",
    "surface_variant": "#49454F",
    "surface_container": "#211F26",
    "on_surface": "#E6E1E5",
    "on_surface_variant": "#CAC4D0",
    "outline": "#938F99",
    "outline_variant": "#49454F",
    "error": "#F2B8B5",
    "on_error": "#601410",
    "error_container": "#8C1D18",
    "success": "#8BD5A0",
    "warning": "#FFB870",
    "scrim": "#000000",
    "inverse_surface": "#E6E1E5",
    "inverse_on_surface": "#313033",
}

_COLOR_ALIASES = {
    "text": "on_surface",
    "text_primary": "on_surface",
    "text_secondary": "on_surface_variant",
    "text_muted": "on_surface_variant",
    "accent": "primary",
    "bg": "background",
    "background": "surface",
    "card": "surface",
    "card_bg": "surface_container",
    "divider": "outline_variant",
    "border": "outline",
    "danger": "error",
    "muted": "surface_variant",
}

_SP_TOKENS = {
    "display": 32.0,
    "headline": 26.0,
    "title": 21.0,
    "subtitle": 18.0,
    "body_large": 16.0,
    "body": 14.0,
    "caption": 12.0,
    "label": 12.0,
    "small": 11.0,
}

_SPACE_TOKENS = {
    "space_2": 2.0,
    "space_4": 4.0,
    "space_8": 8.0,
    "space_12": 12.0,
    "space_16": 16.0,
    "space_20": 20.0,
    "space_24": 24.0,
    "space_32": 32.0,
    "gap": 8.0,
    "page_padding": 16.0,
    "card_padding": 12.0,
}


# 同一批 "@token" 字符串在构建控件树时会被反复解析，缓存归一化后的名字。
_TOKEN_NORM_CACHE = {}
_TOKEN_NORM_LIMIT = 256


def _normalize_token(token):
    if not isinstance(token, str):
        raise TypeError("theme token must be a string: %r" % (token,))
    cached = _TOKEN_NORM_CACHE.get(token)
    if cached is not None:
        return cached
    name = token[1:] if token.startswith("@") else token
    name = name.strip().lower().replace("-", "_")
    if len(_TOKEN_NORM_CACHE) >= _TOKEN_NORM_LIMIT:
        _TOKEN_NORM_CACHE.clear()
    _TOKEN_NORM_CACHE[token] = name
    return name


def _normalize_color_argb(value):
    """Resolve '#RRGGBB' / int to ARGB int without importing props (cycle-free)."""
    if isinstance(value, bool):
        raise ValueError("color cannot be bool")
    if isinstance(value, int):
        return value & 0xFFFFFFFF
    text = str(value).strip()
    if text.startswith("#"):
        body = text[1:]
        if len(body) == 3:
            return 0xFF000000 | int("".join(c * 2 for c in body), 16)
        if len(body) == 4:
            return int("".join(c * 2 for c in body), 16)
        if len(body) == 6:
            return 0xFF000000 | int(body, 16)
        if len(body) == 8:
            return int(body, 16)
    raise ValueError("Invalid theme color: %r" % (value,))


def _mix(a, b, t):
    """Mix two ARGB ints (t in 0..1)."""
    out = 0
    for shift in (0, 8, 16):
        ca = (a >> shift) & 0xFF
        cb = (b >> shift) & 0xFF
        out |= int(round(ca + (cb - ca) * t)) << shift
    return out


def _system_dark():
    try:
        from .host import get_host

        activity = get_host().activity
        cfg = activity.getResources().getConfiguration()
        return (int(cfg.uiMode) & 0x30) == 0x20
    except Exception:
        return False


def _system_accent():
    """Best-effort system accent color (used for mode='dynamic')."""
    try:
        from wumin.bridge import JavaClass
        from .host import get_host

        activity = get_host().activity
        TypedValue = JavaClass("android.util.TypedValue")
        RAttr = JavaClass("android.R$attr")
        tv = TypedValue()
        resolved = activity.getTheme().resolveAttribute(RAttr.colorAccent, tv, True)
        if resolved:
            try:
                color = tv.data
            except Exception:
                color = tv.coerceToHexColor() if hasattr(tv, "coerceToHexColor") else None
            if color is not None:
                return int(color) & 0xFFFFFFFF
    except Exception:
        traceback.print_exc()
    return None


class Theme:
    """Theme description: color tokens, typography scale and radius."""

    def __init__(
        self,
        *,
        primary=None,
        mode="system",
        radius=12,
        font_scale=1.0,
        dark=None,
        colors=None,
        name=None,
    ):
        # Token/widget conversion runs on the main thread while scripts may change
        # the active theme. Keep cache publication and invalidation in one lock.
        self._lock = threading.RLock()
        self._primary_override = primary
        self._colors_override = dict(colors or {})
        self._override_key = tuple(sorted(self._colors_override.items()))
        self.radius = float(radius)
        self.font_scale = float(font_scale)
        self.name = name
        self.mode = str(mode or "system").lower()
        if self.mode in ("dark", "night"):
            self.mode = "dark"
        elif self.mode in ("light", "day"):
            self.mode = "light"
        elif self.mode not in ("system", "auto", "dynamic"):
            raise ValueError("Unknown theme mode: %r" % (mode,))
        if dark is not None:
            self.mode = "dark" if dark else "light"
        self._resolved = {}
        self._resolved_dark = None
        self._cache = {}
        self._token_cache = {}
        self._refresh()

    # ---- constructors ----

    @classmethod
    def material3(cls, primary=None, mode="system", **kwargs):
        return cls(primary=primary or "#6750A4", mode=mode, **kwargs)

    @classmethod
    def light(cls, primary=None, **kwargs):
        kwargs.setdefault("mode", "light")
        return cls(primary=primary, **kwargs)

    @classmethod
    def dark(cls, primary=None, **kwargs):
        kwargs.setdefault("mode", "dark")
        return cls(primary=primary, **kwargs)

    # ---- state ----

    @property
    def is_dark(self):
        if self.mode == "dark":
            return True
        if self.mode == "light":
            return False
        return bool(_system_dark())

    @is_dark.setter
    def is_dark(self, value):
        with self._lock:
            self.mode = "dark" if value else "light"
            self._refresh()
        notify_theme_changed()

    def _refresh(self):
        with self._lock:
            if self.mode == "dynamic":
                accent = _system_accent()
                if accent is not None:
                    self._resolved["primary"] = accent
            # invalidate cached maps so next resolution picks up new values
            self._cache.clear()
            self._token_cache.clear()

    def set_mode(self, mode):
        mode = str(mode).lower()
        if mode in ("dark", "night"):
            mode = "dark"
        elif mode in ("light", "day"):
            mode = "light"
        with self._lock:
            self.mode = mode
            self._refresh()
        notify_theme_changed()
        return self

    def set_dark(self, enabled=True):
        return self.set_mode("dark" if enabled else "light")

    def set_primary(self, color):
        with self._lock:
            self._primary_override = color
            self._refresh()
        notify_theme_changed()
        return self

    def toggle(self):
        return self.set_dark(not self.is_dark)

    # ---- token resolution ----

    def _base_map(self):
        dark_now = self.mode == "dark" or (self.mode in ("system", "auto", "dynamic", "dark", "night") and self.is_dark)
        source = dict(_DARK if dark_now else _LIGHT)
        source.update(self._colors_override)
        primary = self._resolved.get("primary") or self._primary_override
        if primary is not None:
            source["primary"] = primary
        return source

    def _colors_map(self):
        """Return the cached internal token->ARGB map (do not mutate)."""
        with self._lock:
            cache_key = (
                self.is_dark,
                self._primary_override,
                self._resolved.get("primary"),
                self._override_key,
            )
            cached = self._cache.get("map")
            if cached is not None and cached[0] == cache_key:
                return cached[1]
            source = self._base_map()
            for alias, target in _COLOR_ALIASES.items():
                if alias not in source and target in source:
                    source[alias] = source[target]
            parsed = {}
            for key, value in source.items():
                try:
                    parsed[key] = _normalize_color_argb(value)
                except Exception:
                    parsed[key] = 0xFF000000
            # "background" alias resolves to surface
            if "background" not in parsed:
                parsed["background"] = parsed.get("surface", 0xFFFFFFFF)
            self._cache["map"] = (cache_key, parsed)
            self._token_cache.clear()
            return parsed

    def colors(self):
        """Return a fresh dict of resolved ARGB colors."""
        with self._lock:
            return dict(self._colors_map())

    def _color(self, token, depth=0):
        with self._lock:
            # System/auto/dynamic depend on Configuration.uiMode, which can change
            # without calling _refresh(). Only explicit fixed modes are cacheable.
            cache_key = (self.mode, token) if self.mode in ("light", "dark") else None
            if cache_key is not None:
                try:
                    return self._token_cache[cache_key]
                except KeyError:
                    pass
            colors = self._colors_map()
            if token in colors:
                argb = colors[token]
            else:
                alias = _COLOR_ALIASES.get(token)
                if alias is None or alias not in colors:
                    raise KeyError("Unknown theme color token: @%s" % token)
                argb = colors[alias]
            if cache_key is not None:
                self._token_cache[cache_key] = argb
            return argb

    def resolve_color(self, token):
        """Resolve '@token' -> ARGB int."""
        name = _normalize_token(token)
        if "/" in name:
            raise ValueError("Unresolved color resource: %r" % (token,))
        return self._color(name)

    def resolve_sp(self, token):
        name = _normalize_token(token)
        if name in _SP_TOKENS:
            return _SP_TOKENS[name] * self.font_scale
        raise ValueError("Unknown theme text size token: %r" % (token,))

    def resolve_dimension(self, token, default_unit="dp"):
        name = _normalize_token(token)
        if name in ("radius", "radius_sm", "radius_lg"):
            if name == "radius":
                value = self.radius
            elif name == "radius_sm":
                value = max(0.0, self.radius * 0.5)
            else:
                value = self.radius * 1.5
            return _dimension(value, default_unit)
        if name in _SPACE_TOKENS:
            return _dimension(_SPACE_TOKENS[name], default_unit)
        raise ValueError("Unknown theme dimension token: %r" % (token,))

    def describe(self):
        return {
            "mode": self.mode,
            "is_dark": self.is_dark,
            "primary": "#%08X" % self.colors().get("primary", 0),
            "radius": self.radius,
        }


def _dimension(value, default_unit="dp"):
    from .props import dimension

    return dimension(value, default_unit)


# ---------------------------------------------------------------------------
# global active theme + change bus
# ---------------------------------------------------------------------------

_theme = None
_listeners = []
_listeners_lock = None


def _lock():
    global _listeners_lock
    if _listeners_lock is None:
        import threading

        _listeners_lock = threading.Lock()
    return _listeners_lock


def default_theme():
    return Theme(mode="system")


def get_theme():
    """Return the active theme (creating a default one if needed)."""
    global _theme
    if _theme is None:
        _theme = default_theme()
    return _theme


def set_theme(theme):
    """Activate *theme* as the global theme and notify listeners."""
    global _theme
    if theme is None:
        theme = default_theme()
    elif isinstance(theme, dict):
        theme = Theme(**theme)
    elif isinstance(theme, str):
        theme = Theme(mode=theme)
    if not isinstance(theme, Theme):
        raise TypeError("theme must be Theme, dict, mode string or None")
    _theme = theme
    notify_theme_changed()
    return theme


def subscribe_theme(listener):
    """Subscribe a *theme changed* listener; returns an unsubscribe callable."""
    if not callable(listener):
        raise TypeError("theme listener must be callable")
    with _lock():
        _listeners.append(listener)

    def unsubscribe():
        with _lock():
            try:
                _listeners.remove(listener)
            except ValueError:
                pass

    return unsubscribe


def notify_theme_changed():
    with _lock():
        current = list(_listeners)
    for listener in current:
        try:
            listener()
        except BaseException:
            traceback.print_exc()


def reapply_theme():
    """Notify listeners so widgets with '@token' props refresh their native views."""
    notify_theme_changed()
