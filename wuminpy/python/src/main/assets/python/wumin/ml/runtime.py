"""纯 Python 的 ONNX Runtime 调用（ctypes + numpy，不经过 Java）。

依赖同目录的 ort_fields.py（由 onnxruntime_c_api.h 自动生成的虚表定义）。
"""
import ctypes
import os

try:
    import numpy as np
except ImportError as _exc:  # 典型的新环境：还没装 numpy
    raise ImportError(
        "wumin.ml 需要 numpy：请优先在「扩展 → 扩展包」安装 NumPy 2.5.4（免编译）；"
        "也可在终端执行  pip install numpy==2.5.4  ") from _exc

from .fields import INDEX, ORT_API_VERSION, OrtApi, OrtApiBase

def _load_lib():
    """优先按库名加载（APK native 库自动在链接器搜索路径里），否则找文件。"""
    for candidate in (_pip_lib(), _component_lib()):
        if candidate:
            try:
                return ctypes.CDLL(candidate)
            except OSError:
                pass
    try:
        return ctypes.CDLL("libonnxruntime.so")
    except OSError:
        pass
    return ctypes.CDLL(_find_lib())


def _component_lib():
    """组件管理下载的 ONNX Runtime。"""
    import os as _os
    import sysconfig as _sc
    bindir = _sc.get_config_var("BINDIR") or ""
    if not bindir:
        return None
    files_dir = _os.path.dirname(_os.path.dirname(bindir))
    path = _os.path.join(files_dir, "home", "components", "onnxruntime", "lib", "libonnxruntime.so")
    return path if _os.path.isfile(path) else None


def _pip_lib():
    """pip 安装的 onnxruntime 包里的 .so（有轮子时优先用）。"""
    import glob
    import os as _os
    import site
    for root in site.getsitepackages() + [site.getusersitepackages()]:
        hits = glob.glob(_os.path.join(root, "onnxruntime", "capi", "libonnxruntime.so*"))
        if hits:
            return hits[0]
    return None


def _find_lib():
    """定位 libonnxruntime.so：只查 App 私有目录（pip 包、组件管理、~/ort）。"""
    import sysconfig
    candidates = []
    for candidate in (_pip_lib(), _component_lib()):
        if candidate:
            candidates.append(candidate)
    bindir = sysconfig.get_config_var("BINDIR") or ""
    if bindir:
        files_dir = os.path.dirname(os.path.dirname(bindir))   # .../files
        candidates.append(os.path.join(files_dir, "home", "ort", "lib", "libonnxruntime.so"))
    home = os.environ.get("HOME")
    if home and home != "/data":
        candidates.append(os.path.join(home, "ort", "lib", "libonnxruntime.so"))
    for path in candidates:
        if os.path.isfile(path):
            return path
    raise OrtError("找不到 ONNX Runtime，请到「组件管理」下载 ONNX Runtime；尝试过: %s" % candidates)


LIB_PATH = "libonnxruntime.so"

ORT_LOGGING_LEVEL_WARNING = 2
ORT_ENABLE_ALL = 99
OrtArenaAllocator = 1
OrtMemTypeDefault = 0
ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT = 1
ONNX_TENSOR_ELEMENT_DATA_TYPE_INT64 = 7


class OrtError(RuntimeError):
    pass


_lib = _load_lib()
_lib.OrtGetApiBase.restype = ctypes.POINTER(OrtApiBase)
_base = _lib.OrtGetApiBase().contents

_GetApi = ctypes.CFUNCTYPE(ctypes.POINTER(OrtApi), ctypes.c_uint32)(_base.GetApi)
_api_ptr = _GetApi(ORT_API_VERSION)
if not _api_ptr:
    raise OrtError("GetApi(%d) 返回空" % ORT_API_VERSION)
_api = _api_ptr.contents
_VersionString = ctypes.CFUNCTYPE(ctypes.c_char_p)(_base.GetVersionString)
VERSION = _VersionString().decode()


def _fn(name, restype, *argtypes):
    idx = INDEX[name]
    proto = ctypes.CFUNCTYPE(restype, *argtypes)
    addr = getattr(_api, "f%d" % idx)
    if not addr:
        raise OrtError("函数指针为空: %s" % name)
    return proto(addr)


_vp = ctypes.c_void_p
_sz = ctypes.c_size_t
_i64p = ctypes.POINTER(ctypes.c_int64)

CreateEnv = _fn("CreateEnv", _vp, ctypes.c_int, ctypes.c_char_p, ctypes.POINTER(_vp))
CreateSessionOptions = _fn("CreateSessionOptions", _vp, ctypes.POINTER(_vp))
SetIntraOpNumThreads = _fn("SetIntraOpNumThreads", _vp, _vp, ctypes.c_int)
SetSessionGraphOptimizationLevel = _fn("SetSessionGraphOptimizationLevel", _vp, _vp, ctypes.c_int)
CreateSession = _fn("CreateSession", _vp, _vp, ctypes.c_char_p, _vp, ctypes.POINTER(_vp))
GetAllocatorWithDefaultOptions = _fn("GetAllocatorWithDefaultOptions", _vp, ctypes.POINTER(_vp))
CreateCpuMemoryInfo = _fn("CreateCpuMemoryInfo", _vp, ctypes.c_int, ctypes.c_int, ctypes.POINTER(_vp))
CreateTensorWithDataAsOrtValue = _fn(
    "CreateTensorWithDataAsOrtValue", _vp,
    _vp, _vp, _sz, _i64p, _sz, ctypes.c_int, ctypes.POINTER(_vp))
Run = _fn("Run", _vp,
          _vp, _vp, ctypes.POINTER(ctypes.c_char_p), ctypes.POINTER(_vp), _sz,
          ctypes.POINTER(ctypes.c_char_p), _sz, ctypes.POINTER(_vp))
GetTensorMutableData = _fn("GetTensorMutableData", _vp, _vp, ctypes.POINTER(_vp))
GetTensorTypeAndShape = _fn("GetTensorTypeAndShape", _vp, _vp, ctypes.POINTER(_vp))
SessionGetInputTypeInfo = _fn("SessionGetInputTypeInfo", _vp, _vp, ctypes.c_size_t,
                              ctypes.POINTER(_vp))
SessionGetOutputTypeInfo = _fn("SessionGetOutputTypeInfo", _vp, _vp, ctypes.c_size_t,
                               ctypes.POINTER(_vp))
CastTypeInfoToTensorInfo = _fn("CastTypeInfoToTensorInfo", _vp, _vp)
ReleaseTypeInfo = _fn("ReleaseTypeInfo", None, _vp)
ReleaseTensorTypeAndShapeInfo = _fn("ReleaseTensorTypeAndShapeInfo", None, _vp)
GetDimensionsCount = _fn("GetDimensionsCount", _vp, _vp, ctypes.POINTER(_sz))
GetDimensions = _fn("GetDimensions", _vp, _vp, _i64p, _sz)
SessionGetInputCount = _fn("SessionGetInputCount", _vp, _vp, ctypes.POINTER(_sz))
SessionGetOutputCount = _fn("SessionGetOutputCount", _vp, _vp, ctypes.POINTER(_sz))
SessionGetInputName = _fn("SessionGetInputName", _vp, _vp, _sz, _vp, ctypes.POINTER(ctypes.c_char_p))
SessionGetOutputName = _fn("SessionGetOutputName", _vp, _vp, _sz, _vp, ctypes.POINTER(ctypes.c_char_p))
GetErrorMessage = _fn("GetErrorMessage", ctypes.c_char_p, _vp)
ReleaseStatus = _fn("ReleaseStatus", None, _vp)
ReleaseValue = _fn("ReleaseValue", None, _vp)
ReleaseSession = _fn("ReleaseSession", None, _vp)
ReleaseSessionOptions = _fn("ReleaseSessionOptions", None, _vp)
ReleaseEnv = _fn("ReleaseEnv", None, _vp)
ReleaseMemoryInfo = _fn("ReleaseMemoryInfo", None, _vp)
ReleaseTensorTypeAndShapeInfo = _fn("ReleaseTensorTypeAndShapeInfo", None, _vp)


def _check(status, what):
    if status:
        msg = GetErrorMessage(status)
        text = msg.decode("utf-8", "replace") if msg else "unknown"
        ReleaseStatus(status)
        raise OrtError("%s 失败: %s" % (what, text))


def _shape_ptr(shape):
    dims = (ctypes.c_int64 * len(shape))(*shape)
    return dims


class Session:
    """最小可用的 ONNX 会话，接口对齐 onnxruntime.InferenceSession.run。"""

    def __init__(self, model_path, threads=None):
        if not os.path.isfile(model_path):
            raise OrtError("模型不存在: %s" % model_path)
        self._env = _vp()
        _check(CreateEnv(ORT_LOGGING_LEVEL_WARNING, b"wuminpy", ctypes.byref(self._env)), "CreateEnv")

        opts = _vp()
        _check(CreateSessionOptions(ctypes.byref(opts)), "CreateSessionOptions")
        n = threads or max(1, (os.cpu_count() or 4) // 2)
        SetIntraOpNumThreads(opts, n)
        SetSessionGraphOptimizationLevel(opts, ORT_ENABLE_ALL)

        self._session = _vp()
        try:
            _check(CreateSession(self._env, model_path.encode("utf-8"), opts,
                                 ctypes.byref(self._session)), "CreateSession")
        finally:
            ReleaseSessionOptions(opts)

        self._allocator = _vp()
        _check(GetAllocatorWithDefaultOptions(ctypes.byref(self._allocator)), "GetAllocator")
        self._meminfo = _vp()
        _check(CreateCpuMemoryInfo(OrtArenaAllocator, OrtMemTypeDefault,
                                   ctypes.byref(self._meminfo)), "CreateCpuMemoryInfo")

        self.input_names = [self._name(True, i) for i in range(self._count(True))]
        self.output_names = [self._name(False, i) for i in range(self._count(False))]
        self.input_shapes = []
        self.output_shapes = []

    def _count(self, is_input):
        c = _sz()
        fn = SessionGetInputCount if is_input else SessionGetOutputCount
        _check(fn(self._session, ctypes.byref(c)), "SessionCount")
        return c.value

    def _name(self, is_input, index):
        name = ctypes.c_char_p()
        fn = SessionGetInputName if is_input else SessionGetOutputName
        _check(fn(self._session, index, self._allocator, ctypes.byref(name)), "SessionGetName")
        return name.value.decode("utf-8")

    def _shape(self, is_input, index):
        """返回张量形状列表；动态维度为 None，失败时返回 []。"""
        info = _vp()
        fn = SessionGetInputTypeInfo if is_input else SessionGetOutputTypeInfo
        try:
            _check(fn(self._session, index, ctypes.byref(info)), "SessionGetTypeInfo")
        except Exception:
            return []
        tensor = _vp()
        try:
            tensor = CastTypeInfoToTensorInfo(info)
            if not tensor:
                return []
            ndim = _sz()
            _check(GetDimensionsCount(tensor, ctypes.byref(ndim)), "GetDimensionsCount")
            dims = (ctypes.c_int64 * ndim.value)()
            _check(GetDimensions(tensor, dims, ndim.value), "GetDimensions")
            return [None if d < 0 else int(d) for d in dims]
        except Exception:
            return []
        finally:
            if info:
                ReleaseTypeInfo(info)

    def run(self, inputs, output_names=None):
        """inputs: {名称: numpy 数组}；返回 {输出名: numpy 数组}。"""
        if not isinstance(inputs, dict):
            inputs = {self.input_names[0]: inputs}

        in_names = (ctypes.c_char_p * len(inputs))()
        in_values = (_vp * len(inputs))()
        created = []
        try:
            for i, (name, array) in enumerate(inputs.items()):
                arr = np.ascontiguousarray(array, dtype=np.float32)
                dims = _shape_ptr(arr.shape)
                value = _vp()
                _check(CreateTensorWithDataAsOrtValue(
                    self._allocator, arr.ctypes.data_as(_vp), arr.nbytes,
                    dims, len(arr.shape), ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT,
                    ctypes.byref(value)), "CreateTensor")
                created.append(value)
                in_names[i] = name.encode("utf-8")
                in_values[i] = value

            names = output_names or self.output_names
            out_names = (ctypes.c_char_p * len(names))()
            for i, n in enumerate(names):
                out_names[i] = n.encode("utf-8")
            out_values = (_vp * len(names))()

            _check(Run(self._session, None, in_names, in_values, len(inputs),
                       out_names, len(names), out_values), "Run")

            results = {}
            for i, name in enumerate(names):
                results[name] = self._to_numpy(out_values[i])
                ReleaseValue(out_values[i])
            return results
        finally:
            for value in created:
                ReleaseValue(value)

    def _to_numpy(self, value):
        info = _vp()
        _check(GetTensorTypeAndShape(value, ctypes.byref(info)), "GetTensorTypeAndShape")
        try:
            ndim = _sz()
            _check(GetDimensionsCount(info, ctypes.byref(ndim)), "GetDimensionsCount")
            dims = (ctypes.c_int64 * ndim.value)()
            _check(GetDimensions(info, dims, ndim.value), "GetDimensions")
            shape = tuple(dims[i] for i in range(ndim.value))

            data = _vp()
            _check(GetTensorMutableData(value, ctypes.byref(data)), "GetTensorMutableData")
            count = int(np.prod(shape)) if shape else 1
            buf = (ctypes.c_float * count).from_address(data.value)
            return np.frombuffer(buf, dtype=np.float32).reshape(shape).copy()
        finally:
            ReleaseTensorTypeAndShapeInfo(info)

    def close(self):
        if getattr(self, "_session", None):
            ReleaseSession(self._session)
            self._session = None
        if getattr(self, "_meminfo", None):
            ReleaseMemoryInfo(self._meminfo)
            self._meminfo = None
        if getattr(self, "_env", None):
            ReleaseEnv(self._env)
            self._env = None

    def __del__(self):
        try:
            self.close()
        except Exception:
            pass
