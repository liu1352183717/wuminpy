from typing import Any, Callable, Iterable, Mapping, Sequence

from .element import ViewElement
from .state import State


class LinearLayout(ViewElement):
    def __init__(
        self,
        context: Any = None,
        orientation: str = "vertical",
        children: ViewElement | Iterable[ViewElement] | None = None,
        *extra_children: ViewElement,
    ) -> None: ...

    def orientation(self, orientation: str) -> LinearLayout: ...


class FrameLayout(ViewElement):
    def __init__(
        self,
        context: Any = None,
        children: ViewElement | Iterable[ViewElement] | None = None,
        *extra_children: ViewElement,
    ) -> None: ...


class ScrollView(ViewElement):
    def __init__(
        self,
        context: Any = None,
        child: ViewElement | None = None,
        children: ViewElement | Iterable[ViewElement] | None = None,
        *extra_children: ViewElement,
    ) -> None: ...

    def fill_viewport(self, flag: bool = True) -> ScrollView: ...


class DrawerLayout(FrameLayout):
    def __init__(
        self,
        content: ViewElement,
        drawer: ViewElement,
        width: int = 300,
        context: Any = None,
    ) -> None: ...

    def open(self) -> DrawerLayout: ...
    def close(self) -> DrawerLayout: ...
    def is_open(self) -> bool: ...
    def bind_open(self, state: State[bool]) -> DrawerLayout: ...
    def on_state_change(
        self,
        callback: Callable[..., Any],
    ) -> DrawerLayout: ...


class Card(LinearLayout):
    def __init__(
        self,
        context: Any = None,
        orientation: str = "vertical",
        children: ViewElement | Iterable[ViewElement] | None = None,
        color: str | int = "#FFFFFFFF",
        radius: int | float = 8,
    ) -> None: ...


class Spacer(ViewElement):
    def __init__(self, width: int = 0, height: int = 0) -> None: ...


class Divider(ViewElement):
    def __init__(
        self,
        color: str | int = "#33000000",
        height: int = 1,
    ) -> None: ...


class Conditional(ViewElement):
    def __init__(
        self,
        condition: bool | State[Any] | Callable[[], bool | State[Any]],
        then: ViewElement,
        otherwise: ViewElement | None = None,
    ) -> None: ...


def VStack(
    *nodes: ViewElement,
    context: Any = None,
    orientation: str = "vertical",
    children: ViewElement | Iterable[ViewElement] | None = None,
) -> LinearLayout: ...


def HStack(
    *nodes: ViewElement,
    context: Any = None,
    orientation: str = "horizontal",
    children: ViewElement | Iterable[ViewElement] | None = None,
) -> LinearLayout: ...


def For(
    source: Sequence[Any] | State[Any] | Callable[[], Any],
    builder: Callable[[Any], ViewElement | None],
    orientation: str = "vertical",
    key: Callable[[Any], Any] | None = None,
    update: Callable[[ViewElement, Any], None] | None = None,
) -> LinearLayout: ...


def BottomNav(
    items: Sequence[str | Mapping[str, Any]],
    selected: Any | State[Any] | None = None,
    on_select: Callable[..., Any] | None = None,
    height: int = 56,
    active_color: str | int = "#E6F4F1",
    inactive_color: str | int = "#FFFFFFFF",
    background_color: str | int = "#FFFFFFFF",
) -> LinearLayout: ...


def Sidebar(
    items: Sequence[str | Mapping[str, Any]],
    selected: Any | State[Any] | None = None,
    on_select: Callable[..., Any] | None = None,
    title: str | None = None,
    width: int = 280,
    collapsed_width: int = 72,
    expanded: bool | State[bool] | None = None,
    on_toggle: Callable[..., Any] | None = None,
    background_color: str | int = "#F6F8FA",
) -> LinearLayout: ...


def Scroll(
    *nodes: ViewElement,
    context: Any = None,
    child: ViewElement | None = None,
    children: ViewElement | Iterable[ViewElement] | None = None,
) -> ScrollView: ...


Frame = FrameLayout
Drawer = DrawerLayout
If = Conditional
Row = HStack
Column = VStack
