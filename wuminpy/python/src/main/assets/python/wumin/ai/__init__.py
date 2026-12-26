"""Wumin AI runtime package."""

try:
    from .llm import get_llm, call_llm
except Exception:
    get_llm = None
    call_llm = None

__all__ = ["get_llm", "call_llm"]
