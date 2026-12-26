"""File helpers for app-scoped script data."""

from __future__ import annotations

import fnmatch
import json
import os
import shutil
from pathlib import Path
from typing import Any

from wumin.util import android


def files_dir() -> str:
    return str(android.context(False).getFilesDir().getAbsolutePath())


def cache_dir() -> str:
    return str(android.context(False).getCacheDir().getAbsolutePath())


def external_files_dir(kind: str | None = None) -> str | None:
    value = android.context(False).getExternalFilesDir(kind)
    return None if value is None else str(value.getAbsolutePath())


def path(*parts: str, base: str | None = None) -> str:
    root = base or files_dir()
    return str(Path(root).joinpath(*map(str, parts)))


def cache_path(*parts: str) -> str:
    return path(*parts, base=cache_dir())


def ensure_dir(value: str) -> str:
    Path(value).mkdir(parents=True, exist_ok=True)
    return str(value)


def exists(value: str) -> bool:
    return Path(value).exists()


def read_text(value: str, default: str = "", encoding: str = "utf-8") -> str:
    p = Path(value)
    if not p.exists():
        return default
    return p.read_text(encoding=encoding)


def write_text(value: str, text: str, encoding: str = "utf-8") -> str:
    p = Path(value)
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(str(text), encoding=encoding)
    return str(p)


def append_text(value: str, text: str, encoding: str = "utf-8") -> str:
    p = Path(value)
    p.parent.mkdir(parents=True, exist_ok=True)
    with p.open("a", encoding=encoding) as fh:
        fh.write(str(text))
    return str(p)


def read_bytes(value: str, default: bytes = b"") -> bytes:
    p = Path(value)
    if not p.exists():
        return default
    return p.read_bytes()


def write_bytes(value: str, data: bytes) -> str:
    p = Path(value)
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_bytes(bytes(data))
    return str(p)


def size(value: str) -> int:
    p = Path(value)
    if not p.is_file():
        return 0
    return int(p.stat().st_size)


def mtime(value: str) -> float:
    p = Path(value)
    if not p.exists():
        return 0.0
    return float(p.stat().st_mtime)


def read_json(value: str, default: Any = None, encoding: str = "utf-8") -> Any:
    p = Path(value)
    if not p.exists():
        return default
    with p.open("r", encoding=encoding) as fh:
        return json.load(fh)


def write_json(value: str, data: Any, encoding: str = "utf-8", indent: int = 2) -> str:
    p = Path(value)
    p.parent.mkdir(parents=True, exist_ok=True)
    with p.open("w", encoding=encoding) as fh:
        json.dump(data, fh, ensure_ascii=False, indent=indent)
    return str(p)


def copy(src: str, dst: str) -> str:
    target = Path(dst)
    target.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(src, dst)
    return str(target)


def move(src: str, dst: str) -> str:
    target = Path(dst)
    target.parent.mkdir(parents=True, exist_ok=True)
    shutil.move(src, dst)
    return str(target)


def remove(value: str) -> bool:
    p = Path(value)
    if not p.exists():
        return False
    if p.is_dir():
        shutil.rmtree(p)
    else:
        p.unlink()
    return True


def list_dir(
    value: str | None = None,
    pattern: str | None = None,
    recursive: bool = False,
) -> list[str]:
    root = Path(value or files_dir())
    if not root.exists():
        return []
    if recursive:
        items = [str(item) for item in root.rglob(pattern or "*")]
    else:
        items = [str(item) for item in root.iterdir()]
        if pattern is not None:
            items = [
                item for item in items
                if fnmatch.fnmatch(Path(item).name, str(pattern))
            ]
    return sorted(items)


def basename(value: str) -> str:
    return os.path.basename(value)
