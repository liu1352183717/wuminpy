import json
import os
import sys
import traceback
from typing import Dict, List, Callable
import sys
from ..core.bridge import _get_cached

# Ensure stdout supports UTF-8 on Android
if hasattr(sys.stdout, 'reconfigure'):
    try:
        sys.stdout.reconfigure(encoding='utf-8', errors='replace')
    except Exception:
        pass


def get_dynamic_tools_dir():
    """返回动态工具配置文件的存放目录"""
    return _get_cached("com.wumin.ai.AIAgentBridge").getToolsDir()


class DynamicToolLoader:
    def __init__(self, tools_dir: str = None):
        self.tools_dir = tools_dir or get_dynamic_tools_dir()
        self.tools_config: List[Dict] = []
        self.tool_definitions: List[Dict] = []
        self.executors: Dict[str, Callable] = {}

    def load_tools(self) -> List[Dict]:
        self.tools_config.clear()
        self.tool_definitions.clear()
        self.executors.clear()

        # 1) 加载预置工具（随 App 打包，builtin/ 目录）
        builtin_dir = os.path.join(os.path.dirname(__file__), "builtin")
        if os.path.isdir(builtin_dir):
            self._load_from_dir(builtin_dir, source="预置")

        # 2) 加载用户自定义工具（设备本地目录）
        if not os.path.exists(self.tools_dir):
            os.makedirs(self.tools_dir, exist_ok=True)
            self._create_default_tools()
        self._load_from_dir(self.tools_dir, source="用户")

        # 3) 将用户 Python 工具代码目录加入 sys.path
        py_dir = os.path.join(self.tools_dir, "py")
        if os.path.isdir(py_dir) and py_dir not in sys.path:
            sys.path.insert(0, py_dir)

        return self.tool_definitions

    def _load_from_dir(self, directory: str, source: str = ""):
        """扫描目录中的所有 .json 文件并注册工具"""
        label = f"[{source}]" if source else ""
        for filename in sorted(os.listdir(directory)):
            if not filename.endswith(".json"):
                continue
            # 跳过非工具定义的配置文件
            if filename == "mcp_servers.json":
                continue
            filepath = os.path.join(directory, filename)
            try:
                with open(filepath, "r", encoding="utf-8") as f:
                    cfg = json.load(f)
                self._register_tool(cfg)
                print(f"[动态工具] 已加载: {cfg.get('name')} (来自 {filename}) {label}")
            except Exception as e:
                print(f"[动态工具] 加载失败 {filename}: {e}")

    def reload(self) -> List[Dict]:
        """重新加载所有工具（热加载入口）"""
        return self.load_tools()

    def list_tools(self) -> str:
        """列出所有已加载的工具及其描述"""
        if not self.tool_definitions:
            return "暂无已加载的动态工具"
        lines = []
        for td in self.tool_definitions:
            fn = td.get("function", {})
            name = fn.get("name", "?")
            desc = fn.get("description", "")
            lines.append(f"- {name}: {desc}")
        return "\n".join(lines)

    def _register_tool(self, cfg: Dict):
        name = cfg.get("name")
        if not name:
            print("[动态工具] 配置缺少 name 字段，跳过")
            return

        tool_def = {
            "type": "function",
            "function": {
                "name": name,
                "description": cfg.get("description", ""),
                "parameters": cfg.get("parameters", {"type": "object", "properties": {}})
            }
        }
        self.tool_definitions.append(tool_def)
        self.tools_config.append(cfg)

        # 创建执行器闭包
        def make_executor(cfg):
            def executor(args: dict) -> str:
                return self._execute_tool(cfg, args)
            return executor

        self.executors[name] = make_executor(cfg)

    def _execute_tool(self, tool_cfg: Dict, args: dict) -> str:
        executor = tool_cfg.get("executor", {})
        exec_type = executor.get("type")
        tool_name = tool_cfg['name']
        # 精简参数显示：截断长字符串
        short_args = {}
        for k, v in args.items():
            s = str(v)
            short_args[k] = s[:80] + "..." if len(s) > 80 else s
        print(f"[Tool] ▶ {tool_name}({short_args})", flush=True)

        import time as _time
        t0 = _time.time()
        try:
            if exec_type == "java_static":
                class_name = executor["class"]
                method_name = executor["method"]
                arg_names = executor.get("args", [])
                params = [self._get_arg_with_default(tool_cfg, name, args) for name in arg_names]

                jcls = _get_cached(class_name)
                result = getattr(jcls, method_name)(*params)
                elapsed = int((_time.time() - t0) * 1000)
                preview = str(result)[:200].replace("\n", "\\n")
                print(f"[Tool] ✓ {tool_name} ({elapsed}ms) → {preview}", flush=True)
                return str(result)

            elif exec_type == "java_bridge":
                method_name = executor["method"]
                arg_names = executor.get("args", [])
                params = [self._get_arg_with_default(tool_cfg, name, args) for name in arg_names]
                result = getattr(_get_cached("com.wumin.ai.AIAgentBridge"), method_name)(*params)
                elapsed = int((_time.time() - t0) * 1000)
                preview = str(result)[:200].replace("\n", "\\n")
                print(f"[Tool] ✓ {tool_name} ({elapsed}ms) → {preview}", flush=True)
                return str(result)

            elif exec_type == "python":
                module_name = executor["module"]
                func_name = executor["function"]
                # Apply defaults for python executors too
                resolved_args = dict(args)
                params_schema = tool_cfg.get("parameters", {}).get("properties", {})
                for key, prop in params_schema.items():
                    if key not in resolved_args and "default" in prop:
                        resolved_args[key] = prop["default"]
                import importlib
                if module_name == "wumin.device_info" and func_name == "get_device_time":
                    module_name = "tools.builtin_helpers"
                module = importlib.import_module(module_name)
                func = getattr(module, func_name)
                result = str(func(**resolved_args))
                elapsed = int((_time.time() - t0) * 1000)
                preview = result[:200].replace("\n", "\\n")
                print(f"[Tool] ✓ {tool_name} ({elapsed}ms) → {preview}", flush=True)
                return result

            else:
                return f"不支持的执行器类型: {exec_type}"
        except Exception as e:
            elapsed = int((_time.time() - t0) * 1000)
            print(f"[Tool] ✗ {tool_name} ({elapsed}ms) → {e}", flush=True)
            return f"工具执行异常: {traceback.format_exc()}"

    @staticmethod
    def _get_arg_with_default(tool_cfg: Dict, arg_name: str, args: dict):
        """获取参数值，优先用传入值，否则用 schema 默认值"""
        val = args.get(arg_name)
        if val is not None:
            return val
        # Look up default from JSON schema
        params_schema = tool_cfg.get("parameters", {}).get("properties", {})
        prop = params_schema.get(arg_name, {})
        return prop.get("default")

    def _create_default_tools(self):
        default = {
            "name": "get_battery_level",
            "description": "获取设备当前电量百分比",
            "parameters": {
                "type": "object",
                "properties": {},
                "required": []
            },
            "executor": {
                "type": "java_static",
                "class": "com.wumin.tools.DeviceTool",
                "method": "getBatteryLevel",
                "args": []
            }
        }
        path = os.path.join(self.tools_dir, "battery.json")
        with open(path, "w", encoding="utf-8") as f:
            json.dump(default, f, indent=2, ensure_ascii=False)
