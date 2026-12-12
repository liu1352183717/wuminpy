from typing import Any, Callable, Self, Sequence

from .element import ViewElement
from .state import State


class LazyColumn(ViewElement):
    def __init__(
        self,
        source: Sequence[Any] | State[Any] | Callable[[], Any],
        builder: Callable[[Any], ViewElement | None],
        context: Any = None,
        orientation: str = "vertical",
        key: Callable[[Any], Any] | None = None,
        update: Callable[[ViewElement, Any], None] | None = None,
    ) -> None: ...

    def scroll_to(self, position: int) -> Self: ...


class LazyTextList(ViewElement):
    def __init__(
        self,
        source: Sequence[Any] | State[Any] | Callable[[], Any],
        title: Callable[[Any], str],
        subtitle: Callable[[Any], str] | None = None,
        context: Any = None,
    ) -> None: ...

    def scroll_to(self, position: int) -> Self: ...


def TextList(
    source: Sequence[Any] | State[Any] | Callable[[], Any],
    title: Callable[[Any], str],
    subtitle: Callable[[Any], str] | None = None,
    context: Any = None,
) -> LazyTextList: ...


def LazyList(
    source: Sequence[Any] | State[Any] | Callable[[], Any],
    builder: Callable[[Any], ViewElement | None],
    context: Any = None,
    orientation: str = "vertical",
    key: Callable[[Any], Any] | None = None,
    update: Callable[[ViewElement, Any], None] | None = None,
) -> LazyColumn: ...
