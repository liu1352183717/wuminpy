from typing import Any, Callable

from .element import ViewElement
from .layouts import LinearLayout
from .widgets import TextView


def check_permission() -> bool: ...
def request_permission() -> None: ...


class FloatyHandle:
    def show(
        self,
        content: Callable[[Any], ViewElement] | ViewElement,
        x: int = 0,
        y: int = 100,
        width: int = -2,
        height: int = -2,
        draggable: bool = True,
        snap: bool = True,
        focusable: bool = False,
        title: str | None = None,
    ) -> "FloatyHandle": ...
    def close(self) -> None: ...
    def move(self, x: int, y: int) -> None: ...
    def position(self) -> tuple[int, int]: ...
    @property
    def view(self) -> Any: ...
    @property
    def error(self) -> str | None: ...
    @property
    def exists(self) -> bool: ...


def show(
    content: Callable[[Any], ViewElement] | ViewElement,
    x: int = 0,
    y: int = 100,
    width: int = -2,
    height: int = -2,
    draggable: bool = True,
    snap: bool = True,
    focusable: bool = False,
    title: str | None = None,
) -> FloatyHandle: ...


def panel(
    content: Callable[[Any], ViewElement] | ViewElement,
    title: str = "悬浮面板",
    x: int = 40,
    y: int = 200,
    width: int = -2,
    height: int = -2,
    draggable: bool = True,
    snap: bool = True,
) -> FloatyHandle: ...


def close_all() -> None: ...
def shutdown() -> None: ...
def active() -> int: ...
def native_count() -> int: ...
def layout(ctx: Any, direction: str = "vertical") -> LinearLayout: ...


Text = TextView
