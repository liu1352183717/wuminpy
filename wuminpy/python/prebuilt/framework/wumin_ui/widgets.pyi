from typing import Any, Callable, Self, overload

from .element import ViewElement
from .state import State


class TextView(ViewElement):
    @overload
    def __init__(
        self,
        text: str = "",
        *,
        fmt: Callable[[Any], str] | None = None,
        context: Any = None,
    ) -> None: ...
    @overload
    def __init__(
        self,
        context: Any,
        text: str = "",
        fmt: Callable[[Any], str] | None = None,
    ) -> None: ...
    @overload
    def __init__(
        self,
        text: State[Any],
        *,
        fmt: Callable[[Any], str] | None = None,
        context: Any = None,
    ) -> None: ...

    @overload
    def text(self) -> str: ...
    @overload
    def text(self, value: Any) -> Self: ...
    def text_size(self, sp: int | float) -> Self: ...
    def text_color(self, color: str | int) -> Self: ...
    def gravity(self, gravity: int) -> Self: ...
    def max_lines(self, lines: int) -> Self: ...
    def single_line(self, flag: bool = True) -> Self: ...
    def bind(self, state: State[Any], fmt: Callable[[Any], str] = str) -> Self: ...


class Button(TextView):
    @overload
    def __init__(
        self,
        text: str = "",
        *,
        on_click: Callable[..., Any] | None = None,
        fmt: Callable[[Any], str] | None = None,
        context: Any = None,
    ) -> None: ...
    @overload
    def __init__(
        self,
        context: Any,
        text: str = "",
        fmt: Callable[[Any], str] | None = None,
        on_click: Callable[..., Any] | None = None,
    ) -> None: ...


class FloatingActionButton(Button):
    def __init__(
        self,
        text: str = "+",
        on_click: Callable[..., Any] | None = None,
        color: str | int = "#0B5D56",
        size: int = 56,
        context: Any = None,
    ) -> None: ...


class EditText(TextView):
    @overload
    def __init__(
        self,
        text: str | State[str] = "",
        *,
        hint: str | None = None,
        context: Any = None,
    ) -> None: ...
    @overload
    def __init__(
        self,
        context: Any,
        text: str | State[str] = "",
        hint: str | None = None,
    ) -> None: ...

    def bind_state(self, state: State[str]) -> Self: ...
    def hint(self, text: str) -> Self: ...
    def input_type(self, input_type: int) -> Self: ...
    def password(self, flag: bool = True) -> Self: ...
    def on_text_change(self, callback: Callable[..., Any]) -> Self: ...


class ImageView(ViewElement):
    def image_resource(self, resource_id: int) -> Self: ...
    def scale_type(self, scale_type: Any) -> Self: ...


class CheckBox(TextView):
    def __init__(
        self,
        text: str = "",
        *,
        checked: bool | State[bool] = False,
        on_checked_change: Callable[..., Any] | None = None,
        context: Any = None,
    ) -> None: ...

    @overload
    def checked(self) -> bool: ...
    @overload
    def checked(self, value: bool) -> Self: ...
    def bind_checked(self, state: State[bool]) -> Self: ...
    def on_checked_change(self, callback: Callable[..., Any]) -> Self: ...


class Switch(CheckBox): ...


class SeekBar(ViewElement):
    def __init__(
        self,
        *,
        max: int = 100,
        progress: int | State[int] = 0,
        on_seek_change: Callable[..., Any] | None = None,
        context: Any = None,
    ) -> None: ...

    def max(self, value: int) -> Self: ...
    @overload
    def progress(self) -> int: ...
    @overload
    def progress(self, value: int) -> Self: ...
    def bind_progress(self, state: State[int]) -> Self: ...
    def on_seek_change(self, callback: Callable[..., Any]) -> Self: ...


class ProgressBar(ViewElement):
    def __init__(
        self,
        *,
        indeterminate: bool = False,
        progress: int | State[int] = 0,
        context: Any = None,
    ) -> None: ...

    def indeterminate(self, flag: bool) -> Self: ...
    @overload
    def progress(self) -> int: ...
    @overload
    def progress(self, value: int) -> Self: ...
    def bind_progress(self, state: State[int]) -> Self: ...


Text = TextView
Input = EditText
Checkbox = CheckBox
Slider = SeekBar
Progress = ProgressBar
Image = ImageView
