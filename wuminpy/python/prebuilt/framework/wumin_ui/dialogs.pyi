from typing import Any, Callable


def show_alert(
    title: str = "",
    message: str = "",
    positive_text: str | None = "OK",
    positive_callback: Callable[..., Any] | None = None,
    negative_text: str | None = None,
    negative_callback: Callable[..., Any] | None = None,
) -> None: ...


def alert(
    title: str = "",
    message: str = "",
    positive_text: str = "OK",
    on_confirm: Callable[..., Any] | None = None,
) -> None: ...


def confirm(
    title: str = "",
    message: str = "",
    positive_text: str = "OK",
    negative_text: str = "Cancel",
    on_confirm: Callable[..., Any] | None = None,
    on_cancel: Callable[..., Any] | None = None,
) -> None: ...
