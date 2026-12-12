from typing import Any, Callable

from .element import ViewElement


def close_all_floating() -> None: ...


class FloatingWindow:
    def show(
        self,
        layout_builder: Callable[[Any], ViewElement | Any],
        width: int = -2,
        height: int = -2,
        x: int = 0,
        y: int = 0,
        duration: int = 0,
    ) -> None: ...
    def close(self) -> None: ...


def show_floating(
    content: str,
    duration: int = 3000,
    x: int = 100,
    y: int = 200,
) -> FloatingWindow: ...
