"""Keep exception formatting out of normal UI startup and cleanup paths."""

import sys


def format_error(error):
    try:
        import traceback
        return "".join(traceback.format_exception(error))
    except Exception:
        # Even a broken project-local traceback.py must not prevent mount
        # completion, wakeups, or delivery of the next callback.
        try:
            return f"{type(error).__name__}: {error}\n"
        except Exception:
            return f"{type(error).__name__}\n"


def print_error(error=None):
    if error is None:
        error = sys.exception()
    if error is not None:
        print(format_error(error), file=sys.stderr, end="")
