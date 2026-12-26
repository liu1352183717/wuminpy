"""共享缓冲区：Python memoryview 与 Java ByteBuffer 映射同一文件（零拷贝）。

用 Java 的 FileChannel.map 拿 MappedByteBuffer，Python 用 mmap.mmap 映射同一个
临时文件。两边读写同一块页面缓存，不经过桥接的类型转换。

    from wumin.util import shared_buffer
    sb = shared_buffer.create(1080 * 2340 * 4)
    try:
        sb.view[:] = pixels                        # Python 写
        bitmap.copyPixelsFromBuffer(sb.buffer)     # Java 直接读（bulk API）
    finally:
        sb.close()

注意：
- 缓冲区是临时文件（应用 cache 目录），close() 会删掉它。
- close() 之后 ``view`` 失效，``buffer`` 置为 None。已分出的切片要单独释放；
  外部持有的 Java 映射要等 Java GC 才真正解除。
- 多个线程同时写同一块区域不在本 API 的保证范围内，请自行同步。
"""

from __future__ import annotations

import mmap
import os
import time
import uuid
from contextlib import suppress

from wumin.bridge import JavaClass
from wumin.util.context import get_application_context
from wumin.util.resources import _track_buffer, _untrack_buffer

_classes_cache = None


def _classes():
    """延迟加载 Java 类：没用到共享缓冲区的脚本不为它付类加载成本。"""
    global _classes_cache
    if _classes_cache is None:
        _classes_cache = (
            JavaClass("java.io.RandomAccessFile"),
            JavaClass("java.nio.channels.FileChannel$MapMode"),
        )
    return _classes_cache


STALE_SECONDS = 6 * 3600
_PREFIX = "sharedbuf_"
_next_cleanup = 0.0


def cleanup_stale(max_age_s=STALE_SECONDS):
    """删除 cache 目录里早于 max_age_s 的共享缓冲区文件（进程崩溃的残留）。

    默认 6 小时；正在被别的进程 mmap 的文件即使被删，映射仍有效，所以误删无害。
    """
    ctx = get_application_context()
    cache = ctx.getCacheDir().getAbsolutePath()
    cutoff = time.time() - max_age_s
    removed = 0
    try:
        names = os.listdir(cache)
    except OSError:
        return 0
    for name in names:
        if not name.startswith(_PREFIX) or not name.endswith(".bin"):
            continue
        p = os.path.join(cache, name)
        try:
            if os.stat(p).st_mtime < cutoff:
                os.remove(p)
                removed += 1
        except OSError:
            pass
    return removed


def _release(path, view, mm, raf):
    # 某一步失败也要继续关闭其他资源。切片还在时 mmap.close() 会抛 BufferError，
    # 最后一个切片释放后，由 mmap 对象自身完成关闭。
    if view is not None:
        with suppress(BufferError, ValueError):
            view.release()
    if mm is not None:
        with suppress(BufferError, OSError):
            mm.close()
    if raf is not None:
        with suppress(Exception):
            raf.close()
    with suppress(OSError):
        os.remove(path)


class SharedBuffer:
    """一块 Python / Java 共享的内存。用 :func:`create` 构造，不要直接 new。"""

    def __init__(self, path, size, raf, buffer, mm, view):
        self.path = path
        self.size = size
        self.buffer = buffer   # Java MappedByteBuffer（ByteBuffer 子类）
        self.view = view       # memoryview（支持 Buffer Protocol）
        self._raf = raf
        self._mm = mm
        self._closed = False

    def close(self):
        """释放 memoryview、关闭映射并删除临时文件。重复调用安全。"""
        if self._closed:
            return
        self._closed = True
        _untrack_buffer(self)
        mm, raf = self._mm, self._raf
        self._mm = self._raf = self.buffer = None
        _release(self.path, self.view, mm, raf)

    def __enter__(self):
        return self

    def __exit__(self, *exc):
        self.close()
        return False

    def __del__(self):
        try:
            self.close()
        except Exception:
            pass


def create(size: int) -> SharedBuffer:
    """创建 ``size`` 字节的共享缓冲区。"""
    global _next_cleanup
    size = int(size)
    if size <= 0:
        raise ValueError("size must be > 0")
    # 逐帧创建时避免反复扫描整个应用缓存。显式 cleanup_stale() 仍立即执行。
    now = time.monotonic()
    if now >= _next_cleanup:
        _next_cleanup = now + 300
        with suppress(Exception):
            cleanup_stale()
    ctx = get_application_context()
    path = os.path.join(ctx.getCacheDir().getAbsolutePath(),
                        _PREFIX + uuid.uuid4().hex + ".bin")
    raf = None
    mm = None
    view = None
    try:
        RandomAccessFile, MapMode = _classes()
        raf = RandomAccessFile(path, "rw")
        raf.setLength(size)
        buf = raf.getChannel().map(MapMode.READ_WRITE, 0, size)
        fd = os.open(path, os.O_RDWR)
        try:
            mm = mmap.mmap(fd, size)
        finally:
            os.close(fd)
        view = memoryview(mm)
        result = SharedBuffer(path, size, raf, buf, mm, view)
    except BaseException:
        _release(path, view, mm, raf)
        raise
    try:
        _track_buffer(result)
    except BaseException:
        result.close()
        raise
    return result
