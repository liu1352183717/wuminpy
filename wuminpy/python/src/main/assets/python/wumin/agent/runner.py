"""MCP 自定义工具执行器：python3 runner.py <module> <function>

从 stdin 读 JSON 参数，调用 module.function(args)，返回值以 JSON 打到 stdout。
"""
import importlib
import json
import sys
import traceback


def _sanitize(obj):
    """把 NaN/Inf 转成 None，保证输出是合法 JSON。"""
    import math
    if isinstance(obj, float):
        return None if (math.isnan(obj) or math.isinf(obj)) else obj
    if isinstance(obj, dict):
        return {k: _sanitize(v) for k, v in obj.items()}
    if isinstance(obj, (list, tuple)):
        return [_sanitize(v) for v in obj]
    return obj


def _default(obj):
    """让 numpy 标量/数组等也能 JSON 序列化。"""
    try:
        import numpy as np
        if isinstance(obj, np.generic):
            return obj.item()
        if isinstance(obj, np.ndarray):
            return obj.tolist()
    except Exception:
        pass
    try:
        return dict(obj)
    except Exception:
        return str(obj)


def main():
    if len(sys.argv) < 3:
        print(json.dumps({"ok": False, "error": "用法: runner.py <module> <function>"}))
        return 1
    module_name, func_name = sys.argv[1], sys.argv[2]
    try:
        raw = sys.stdin.read()
        args = json.loads(raw) if raw.strip() else {}
    except Exception as exc:
        print(json.dumps({"ok": False, "error": "参数解析失败: %s" % exc}))
        return 1
    try:
        module = importlib.import_module(module_name)
        result = getattr(module, func_name)(args)
        print(json.dumps(_sanitize(result), ensure_ascii=False, default=_default))
        return 0
    except Exception as exc:
        print(json.dumps({
            "ok": False,
            "error": "%s: %s" % (type(exc).__name__, exc),
            "traceback": traceback.format_exc()[-2000:],
        }, ensure_ascii=False, default=_default))
        return 1


if __name__ == "__main__":
    sys.exit(main())
