"""Safe evaluation of Instaloader-style post and story filters.

A filter is a boolean expression over the properties of an item, for example
`likes > 100 and not is_video` or `date_utc >= datetime(2024, 1, 31)`. Only names, plain values,
comparisons, and/or/not and datetime(...) are accepted, so an expression cannot call methods or
reach anything outside the item.
"""

from __future__ import annotations

import ast
import datetime
from typing import Any, Callable, FrozenSet, Optional

_MAX_LENGTH = 1000
_COMPARISONS = (ast.Eq, ast.NotEq, ast.Lt, ast.LtE, ast.Gt, ast.GtE, ast.In, ast.NotIn)
_ONLY_COMPARISONS = "Only comparisons and and/or/not are allowed"


class FilterError(ValueError):
    """The expression is not a valid filter. The message is short enough to show to the user."""


def allowed_names(item_type: type) -> FrozenSet[str]:
    """Public properties of an item class; methods are left out because calls are not allowed."""
    return frozenset(
        name for name in dir(item_type)
        if not name.startswith("_") and not callable(getattr(item_type, name, None))
    )


def _check_datetime(node: ast.Call) -> None:
    if not isinstance(node.func, ast.Name) or node.func.id != "datetime":
        raise FilterError(_ONLY_COMPARISONS)
    values = [arg.value for arg in node.args if isinstance(arg, ast.Constant) and type(arg.value) is int]
    if node.keywords or len(values) != len(node.args):
        raise FilterError("Write dates as datetime(2024, 1, 31)")
    try:
        datetime.datetime(*values)
    except (TypeError, ValueError, OverflowError):
        raise FilterError("Write dates as datetime(2024, 1, 31)") from None


def _check(node: ast.AST, names: FrozenSet[str]) -> None:
    if isinstance(node, ast.Expression):
        _check(node.body, names)
    elif isinstance(node, ast.BoolOp):
        for value in node.values:
            _check(value, names)
    elif isinstance(node, ast.UnaryOp) and isinstance(node.op, ast.Not):
        _check(node.operand, names)
    elif isinstance(node, ast.Compare):
        if not all(isinstance(op, _COMPARISONS) for op in node.ops):
            raise FilterError(_ONLY_COMPARISONS)
        for value in (node.left, *node.comparators):
            _check(value, names)
    elif isinstance(node, ast.Call):
        _check_datetime(node)
    elif isinstance(node, ast.Name):
        if node.id not in names:
            raise FilterError(f"Unknown name: {node.id}")
    elif isinstance(node, ast.Constant):
        if node.value is not None and not isinstance(node.value, (bool, int, float, str)):
            raise FilterError(_ONLY_COMPARISONS)
    elif isinstance(node, (ast.List, ast.Tuple)):
        for value in node.elts:
            _check(value, names)
    else:
        raise FilterError(_ONLY_COMPARISONS)


class _ToAttributes(ast.NodeTransformer):
    """Rewrites each bare name to an attribute of `item`."""

    def visit_Call(self, node: ast.Call) -> ast.AST:
        return node  # datetime(...) with constant arguments, already checked

    def visit_Name(self, node: ast.Name) -> ast.AST:
        return ast.copy_location(
            ast.Attribute(value=ast.Name(id="item", ctx=ast.Load()), attr=node.id, ctx=ast.Load()), node)


class _NaiveDates:
    """Drops time zones from an item's dates: Python refuses to compare them with datetime(...)."""

    __slots__ = ("_item",)

    def __init__(self, item: Any) -> None:
        self._item = item

    def __getattr__(self, name: str) -> Any:
        value = getattr(self._item, name)
        if value is None and name == "caption":
            # Otherwise `"ad" not in caption` would reject every post without a caption.
            return ""
        if isinstance(value, datetime.datetime) and value.tzinfo is not None:
            return value.replace(tzinfo=None)
        return value


def compile_filter(expression: Optional[str], item_type: type) -> Optional[Callable[[Any], bool]]:
    """Compile a filter for items of `item_type`. None for a blank expression.

    :raises FilterError: when the expression is not valid.
    """
    text = (expression or "").strip()
    if not text:
        return None
    if len(text) > _MAX_LENGTH:
        raise FilterError("The filter is too long")
    try:
        tree = ast.parse(text, mode="eval")
        _check(tree, allowed_names(item_type))
        code = compile(ast.fix_missing_locations(_ToAttributes().visit(tree)), "<filter>", "eval")
    except FilterError:
        raise
    except SyntaxError as exc:
        raise FilterError(f"Not a valid filter: {exc.msg}") from None
    except (ValueError, RecursionError, MemoryError):
        raise FilterError("Not a valid filter") from None

    def matches(item: Any) -> bool:
        names = {"__builtins__": {}, "item": _NaiveDates(item), "datetime": datetime.datetime}
        try:
            return bool(eval(code, names))  # pylint: disable=eval-used - the tree was checked above
        except TypeError:
            # The item lacks the value being compared, e.g. video_duration of a photo.
            return False

    return matches


def validate(expression: Optional[str], item_type: type) -> Optional[str]:
    """None when the filter is valid or blank, otherwise a short message."""
    try:
        compile_filter(expression, item_type)
    except FilterError as exc:
        return str(exc)
    return None
