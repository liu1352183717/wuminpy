"""Shared Java listener proxies.

Each Java interface is proxied once; callbacks are dispatched by view identity
to the owning widget and merely enqueue an event for the Python script thread
(the Android main thread is never blocked on user Python code).
"""

import traceback

from wumin.bridge import JavaClass
from wumin.proxy import JavaProxyMeta

_System = JavaClass("java.lang.System")

OnClickListener = JavaClass("android.view.View$OnClickListener")
OnLongClickListener = JavaClass("android.view.View$OnLongClickListener")
OnFocusChangeListener = JavaClass("android.view.View$OnFocusChangeListener")
OnCheckedChangeListener = JavaClass("android.widget.CompoundButton$OnCheckedChangeListener")
OnSeekBarChangeListener = JavaClass("android.widget.SeekBar$OnSeekBarChangeListener")
TextWatcher = JavaClass("android.text.TextWatcher")
OnItemSelectedListener = JavaClass("android.widget.AdapterView$OnItemSelectedListener")
OnGroupCheckedChangeListener = JavaClass("android.widget.RadioGroup$OnCheckedChangeListener")
OnRatingBarChangeListener = JavaClass("android.widget.RatingBar$OnRatingBarChangeListener")
OnNumberPickerChangedListener = JavaClass("android.widget.NumberPicker$OnValueChangeListener")
TextWatcher = TextWatcher

# (identity_hash, event) -> widget key
_BINDINGS = {}
# identity hashes of views whose programmatic setText must not emit text events
_TEXT_SUPPRESSED = set()

_dispatchers = {}


def reset_for_new_host():
    """Drop listener proxies created for the previous UI host/script.

    A process may run more than one .ui.py (the virtual-screen debug process
    reuses its interpreter across restarts). Listener proxies created during the
    previous run belong to that script's released object table, so reusing them
    for a new run raises ``LookupError: Java argument has been released``.
    Widget-key bindings are reset with them for the same reason.
    """
    _dispatchers.clear()
    _BINDINGS.clear()
    _TEXT_SUPPRESSED.clear()


def _view_key(view):
    try:
        return _System.identityHashCode(view)
    except Exception:
        return id(view)


def register(view, event, widget_key):
    _BINDINGS[(_view_key(view), event)] = widget_key


def unregister(view, event=None):
    vid = _view_key(view)
    if event is None:
        for key in [k for k in _BINDINGS if k[0] == vid]:
            _BINDINGS.pop(key, None)
    else:
        _BINDINGS.pop((vid, event), None)


def clear():
    _BINDINGS.clear()
    _TEXT_SUPPRESSED.clear()


def suppress_text(view, flag):
    vid = _view_key(view)
    if flag:
        _TEXT_SUPPRESSED.add(vid)
    else:
        _TEXT_SUPPRESSED.discard(vid)


def _emit(view, event, value=""):
    key = _BINDINGS.get((_view_key(view), event))
    if key is None:
        return
    try:
        from .host import get_host

        get_host().events.put(("ui", key, event, value))
    except Exception:
        traceback.print_exc()


def _dispatcher(name, factory):
    instance = _dispatchers.get(name)
    if instance is None:
        instance = factory()
        _dispatchers[name] = instance
    return instance


def _create_click():
    class _Click(OnClickListener, metaclass=JavaProxyMeta):
        def onClick(self, v):
            try:
                _emit(v, "click")
            except Exception:
                traceback.print_exc()

    return _Click()


def _create_long_click():
    class _LongClick(OnLongClickListener, metaclass=JavaProxyMeta):
        def onLongClick(self, v):
            try:
                _emit(v, "long_click")
            except Exception:
                traceback.print_exc()
            return True

        # Android 16 (API 36) adds this default method on the listener
        # interface. Implementing it here keeps Python-defined listeners safe
        # even before the Java proxy fallback runs.
        def onLongClickUseDefaultHapticFeedback(self, v):
            return True

    return _LongClick()


def _create_checked():
    class _Checked(OnCheckedChangeListener, metaclass=JavaProxyMeta):
        def onCheckedChanged(self, button, checked):
            try:
                _emit(button, "change", "1" if checked else "0")
            except Exception:
                traceback.print_exc()

    return _Checked()


def _create_radio():
    class _Radio(OnGroupCheckedChangeListener, metaclass=JavaProxyMeta):
        def onCheckedChanged(self, group, checked_id):
            try:
                index = -1
                if checked_id is not None:
                    checked = group.findViewById(checked_id)
                    if checked is not None:
                        index = int(group.indexOfChild(checked))
                _emit(group, "change", str(index))
            except Exception:
                traceback.print_exc()

    return _Radio()


def _create_seekbar():
    class _SeekBar(OnSeekBarChangeListener, metaclass=JavaProxyMeta):
        def onProgressChanged(self, bar, progress, from_user):
            try:
                if from_user:
                    _emit(bar, "change", str(int(progress)))
            except Exception:
                traceback.print_exc()

        def onStartTrackingTouch(self, bar):
            pass

        def onStopTrackingTouch(self, bar):
            pass

    return _SeekBar()


def _create_text():
    class _Text(TextWatcher, metaclass=JavaProxyMeta):
        def beforeTextChanged(self, s, start, count, after):
            pass

        def onTextChanged(self, s, start, before, count):
            try:
                v = None
                if _view_key_callback is not None:
                    v = _view_key_callback  # placeholder, replaced below
            except Exception:
                pass

        def afterTextChanged(self, s):
            try:
                key = _current_text_view
                if key is None:
                    return
                if key in _TEXT_SUPPRESSED:
                    return
                _emit_by_vid(key, "text", "" if s is None else str(s))
            except Exception:
                traceback.print_exc()

    return _Text()


# TextWatcher does not receive the view; we bind via a unique watcher
# per view only for text widgets (still one Java proxy class, many tiny
# instances if needed).  Use a per-view small wrapper class instance with
# callback to enqueue.
def bind_text_watcher(java_view, widget_key):
    """Attach a TextWatcher that forwards changes to the script thread."""
    vid = _view_key(java_view)
    _BINDINGS[(vid, "text")] = widget_key

    class _TW(TextWatcher, metaclass=JavaProxyMeta):
        def beforeTextChanged(self, s, start, count, after):
            pass

        def onTextChanged(self, s, start, before, count):
            if vid in _TEXT_SUPPRESSED:
                return
            try:
                from .host import get_host

                get_host().events.put(("ui", widget_key, "text", "" if s is None else str(s)))
            except Exception:
                traceback.print_exc()

        def afterTextChanged(self, s):
            pass

    watcher = _TW()
    java_view.addTextChangedListener(watcher)
    return watcher


def _emit_by_vid(vid, event, value):
    from .host import get_host

    key = _BINDINGS.get((vid, event))
    if key is not None:
        get_host().events.put(("ui", key, event, value))


def _create_focus():
    class _Focus(OnFocusChangeListener, metaclass=JavaProxyMeta):
        def onFocusChange(self, v, has_focus):
            try:
                _emit(v, "focus", "1" if has_focus else "0")
            except Exception:
                traceback.print_exc()

    return _Focus()


def _create_item_selected():
    class _ItemSelected(OnItemSelectedListener, metaclass=JavaProxyMeta):
        def onItemSelected(self, parent, view, position, id):
            try:
                _emit(parent, "change", str(int(position)))
            except Exception:
                traceback.print_exc()

        def onNothingSelected(self, parent):
            pass

    return _ItemSelected()


def _create_text_placeholder():
    # Placeholder because TextWatcher requires per-view binding (no view arg).
    class _Text2(TextWatcher, metaclass=JavaProxyMeta):
        def beforeTextChanged(self, s, start, count, after):
            pass

        def onTextChanged(self, s, start, before, count):
            pass

        def afterTextChanged(self, s):
            pass

    return _Text2()


def bind_click(java_view, widget_key):
    register(java_view, "click", widget_key)
    java_view.setOnClickListener(_dispatcher("click", _create_click))


def bind_long_click(java_view, widget_key):
    register(java_view, "long_click", widget_key)
    java_view.setOnLongClickListener(_dispatcher("long_click", _create_long_click))


def bind_checked(java_view, widget_key):
    register(java_view, "change", widget_key)
    java_view.setOnCheckedChangeListener(_dispatcher("checked", _create_checked))


def bind_radio(java_view, widget_key):
    register(java_view, "change", widget_key)
    java_view.setOnCheckedChangeListener(_dispatcher("radio", _create_radio))


def bind_seekbar(java_view, widget_key):
    register(java_view, "change", widget_key)
    java_view.setOnSeekBarChangeListener(_dispatcher("seekbar", _create_seekbar))


def bind_focus(java_view, widget_key):
    register(java_view, "focus", widget_key)
    java_view.setOnFocusChangeListener(_dispatcher("focus", _create_focus))


def bind_item_selected(java_view, widget_key):
    register(java_view, "change", widget_key)
    java_view.setOnItemSelectedListener(_dispatcher("item_selected", _create_item_selected))


def _create_rating():
    class _Rating(OnRatingBarChangeListener, metaclass=JavaProxyMeta):
        def onRatingChanged(self, bar, rating, from_user):
            try:
                if from_user:
                    _emit(bar, "change", str(float(rating)))
            except Exception:
                traceback.print_exc()

    return _Rating()


def bind_ratingbar(java_view, widget_key):
    register(java_view, "change", widget_key)
    java_view.setOnRatingBarChangeListener(_dispatcher("rating", _create_rating))


def _create_numberpicker():
    class _NumberPicker(OnNumberPickerChangedListener, metaclass=JavaProxyMeta):
        def onValueChange(self, picker, old_value, new_value):
            try:
                _emit(picker, "change", str(int(new_value)))
            except Exception:
                traceback.print_exc()

    return _NumberPicker()


def bind_numberpicker(java_view, widget_key):
    register(java_view, "change", widget_key)
    java_view.setOnValueChangedListener(
        _dispatcher("numberpicker", _create_numberpicker)
    )
