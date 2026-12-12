MATCH_PARENT: int
WRAP_CONTENT: int
MATCH: int
WRAP: int


class LayoutParamsBuilder:
    def __init__(self, width: int = WRAP_CONTENT, height: int = WRAP_CONTENT) -> None: ...

    width: int
    height: int
    margin_left: int
    margin_top: int
    margin_right: int
    margin_bottom: int

    def size(self, width: int, height: int) -> LayoutParamsBuilder: ...
    def margin(
        self,
        left: int = 0,
        top: int = 0,
        right: int = 0,
        bottom: int = 0,
    ) -> LayoutParamsBuilder: ...
    def gravity(self, gravity: int) -> LayoutParamsBuilder: ...
