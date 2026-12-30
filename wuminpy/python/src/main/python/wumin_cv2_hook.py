# -*- coding: utf-8 -*-
"""预加载组件安装的 OpenCV 共享库（libopencv_*.so*），让 ``import cv2`` 可成功。

通过 site-packages 中的 zz_wumin_cv2.pth 在解释器启动时导入本模块：
1. 幂等安装一个 sys.meta_path finder；
2. 仅当 import 的 fullname == "cv2" 时调用 preload()，随后返回 None 交回正常导入；
3. preload() 线程安全、幂等、任何异常都不向导入流程抛出。
"""
import ctypes
import glob
import os
import sys
import threading

# 常见依赖顺序优先；即使顺序变化，重试循环也会在依赖就绪后继续加载。
_LIB_ORDER = (
    "core", "flann", "geometry", "calib", "imgproc", "features",
    "imgcodecs", "objdetect", "stereo", "video", "videoio", "highgui",
    "dnn", "ml", "photo", "stitching",
)

_LOCK = threading.RLock()
_INSTALL_LOCK = threading.Lock()
_LOADED = set()
_FINDER = None
_CDLL_MODE = getattr(ctypes, "RTLD_GLOBAL", 0)


def _candidate_lib_dirs():
    """返回可能存放 libopencv_*.so* 的目录列表（去重）。"""
    dirs = []

    def add(path):
        if not path:
            return
        try:
            norm = os.path.abspath(path)
        except Exception:
            return
        if norm not in dirs:
            dirs.append(norm)

    try:
        add(os.path.join(sys.prefix, "lib"))
    except Exception:
        pass

    try:
        entries = list(sys.path)
    except Exception:
        entries = []
    for entry in entries:
        if not entry:
            continue
        try:
            norm = os.path.abspath(entry)
        except Exception:
            continue
        base = os.path.basename(norm.rstrip("/\\"))
        if base != "site-packages":
            continue
        # 常见布局：<prefix>/lib/pythonX.Y/site-packages -> 向上三级到 <prefix> 再拼 lib；
        # 同时补上沿途遇到的 lib 目录，兼容 prefix/lib 与 site-packages 不共前缀的环境。
        up3 = os.path.dirname(os.path.dirname(os.path.dirname(norm)))
        if up3:
            add(os.path.join(up3, "lib"))
        cur = norm
        for _ in range(3):
            cur = os.path.dirname(cur)
            if not cur or cur == os.path.dirname(cur):
                break
            if os.path.basename(cur.rstrip("/\\")) == "lib":
                add(cur)
    return dirs


def _lib_sort_key(path):
    name = os.path.basename(path)
    module = None
    if name.startswith("libopencv_") and ".so" in name:
        module = name[len("libopencv_"):].split(".so", 1)[0]
    if module in _LIB_ORDER:
        return (_LIB_ORDER.index(module), name)
    return (len(_LIB_ORDER), name)


def _find_opencv_libs(dirs):
    """只收集真实存在的非符号链接 libopencv_*.so* 文件。"""
    found = []
    seen = set()
    for directory in dirs:
        try:
            matches = glob.glob(os.path.join(directory, "libopencv_*.so*"))
        except Exception:
            continue
        for path in matches:
            try:
                if os.path.islink(path) or not os.path.isfile(path):
                    continue
                norm = os.path.abspath(path)
            except Exception:
                continue
            if norm in seen:
                continue
            seen.add(norm)
            found.append(norm)
    found.sort(key=_lib_sort_key)
    return found


def preload():
    """按依赖重试加载 libopencv 库；线程安全、幂等，任何异常都吞掉。"""
    try:
        with _LOCK:
            try:
                paths = _find_opencv_libs(_candidate_lib_dirs())
            except BaseException:
                return False
            if not paths:
                return bool(_LOADED)
            remaining = [p for p in paths if p not in _LOADED]
            while remaining:
                progress = False
                next_remaining = []
                for path in remaining:
                    try:
                        ctypes.CDLL(path, mode=_CDLL_MODE)
                    except BaseException:
                        next_remaining.append(path)
                        continue
                    _LOADED.add(path)
                    progress = True
                remaining = next_remaining
                if not progress:
                    break
            return bool(_LOADED)
    except BaseException:
        return False


class _Cv2MetaPathFinder:
    """仅拦截 cv2 的导入：先预加载库，然后返回 None 交给正常查找。"""

    _wumin_cv2_hook = True

    def find_spec(self, fullname, path=None, target=None):
        if fullname == "cv2":
            try:
                preload()
            except BaseException:
                pass
        return None


def install():
    """幂等安装 cv2 预加载 finder；异常不外抛。"""
    global _FINDER
    try:
        with _INSTALL_LOCK:
            for finder in list(sys.meta_path):
                if getattr(finder, "_wumin_cv2_hook", False):
                    if _FINDER is None:
                        _FINDER = finder
                    return _FINDER
            if _FINDER is None:
                _FINDER = _Cv2MetaPathFinder()
            sys.meta_path.insert(0, _FINDER)
            return _FINDER
    except BaseException:
        return None


install()
