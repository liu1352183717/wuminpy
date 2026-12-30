# Wumin.Py 工具接口（MCP）

App 内置本机 Agent 服务，把"操控手机 / 读界面 / 截图 / 脚本 / 终端 / 日志 / 组件 / 文件 / 网络"整理成 **39 个标准 MCP 工具**，任何支持 MCP 的 AI 接上即用。

## 连接

- 地址：`http://127.0.0.1:8099`
- 协议：MCP（JSON-RPC 2.0），`POST /mcp`
- 认证：`?token=<token>` 或请求头 `X-Agent-Token`
- Token 文件（任一）：
  - `/sdcard/Android/data/com.wumin.wuminpy/files/agent-token`
  - `/sdcard/Download/DSH-Go/.agent-token`（仅老版本兼容；新版本启动时会删除旧文件）

前提：debug 包在运行；界面类工具需要无障碍服务已开启。

## 协议合规

| 项 | 支持 |
|---|---|
| `initialize` / `notifications/initialized` | ✅（含 protocolVersion 协商：2024-11-05 / 2024-10-07） |
| `tools/list` / `tools/call` / `ping` | ✅ |
| 批量请求（JSON-RPC 数组） | ✅ |
| 错误码 | ✅ `-32700` 解析失败、`-32601` 方法/工具不存在、`-32602` 参数错误、`-32603` 内部错误 |
| 图像内容 | ✅ `screen_capture` 传 `as_image=true` 返回 `{"type":"image"}` |
| 进度通知 / 取消 | 用 `job_*` 任务机制替代（见下） |

未实现：SSE 流式传输（本服务是普通 HTTP JSON 响应，主流客户端可接受）。

## 卡死风险怎么控的

| 工具 | 风险控制 |
|---|---|
| `shell_exec` | 同步硬上限 **30s**；更长的用 `async=true` 或 `job_start` |
| `component_install` | 默认**异步**返回 jobId；`wait_ms>0` 才同步等（上限 90s） |
| `ui_find` / `ui_wait` / `ui_wait_stable` | 等待上限 **60s**，有默认值 |
| `screen_capture` | 截屏 5s 超时 |
| `vision_detect` | 120s 超时（模型首次加载较慢） |
| 所有长任务 | `job_status` 轮询、`job_cancel` 取消，输出上限 200KB |

## 工具一览

工具数量持续增长，完整清单以 `tools/list` 返回和 [mcp-tools.md](mcp-tools.md) 为准。

### 状态
| 工具 | 说明 |
|---|---|
| `app_status` | 前台包名、无障碍状态、系统/屏幕/版本 |
| `debug_info` | 进程、内存、目录、组件安装数 |
| `app_launch` | 按包名启动应用 |

### 读界面
| 工具 | 说明 |
|---|---|
| `ui_dump` | 节点树；`package` 默认只看前台包（`all` 看全部） |
| `ui_text` | 扁平文字 + 坐标；同样支持 `package` 过滤 |
| `ui_find` | 按文字找节点；默认点**可点击祖先**，支持 `index` / `prefer_clickable` |
| `ui_wait` | 等文字出现 |
| `ui_wait_stable` | 等界面稳定（减少误操作） |
| `ui_node_at` | 查坐标处是什么节点 |

### 操作
| 工具 | 说明 |
|---|---|
| `ui_tap` / `ui_longpress` | 点击 / 长按 |
| `ui_swipe` / `ui_scroll` | 滑动 / 整屏滚动 |
| `ui_key` | back / home / recents / notifications / quick_settings |
| `ui_input` | 写文字；支持 `clear` 清空、`submit` 回车、`node_text` 定位输入框 |

### 截图与视觉
| 工具 | 说明 |
|---|---|
| `screen_capture` | 截屏；支持 `region` 裁剪、`scale` 缩放、`as_image` |
| `vision_detect` | ONNX/YOLO 检测图片目标（需组件） |

### 执行
| 工具 | 说明 |
|---|---|
| `python_run` | 跑手机上的 `.py` 脚本（异步） |
| `python_eval` | 直接执行一段 Python 代码并取输出 |
| `shell_exec` | 一次性命令：支持 `cwd`、`env`、`clean`（去启动横幅）、`async` |

### 终端会话（保持状态）
| 工具 | 说明 |
|---|---|
| `term_start` | 开持久会话，`cd`/`export` 会保留 |
| `term_write` | 写入命令或文本（可控制换行） |
| `term_read` | 读新增输出，可等待（`wait_ms`） |
| `term_close` | 关闭会话 |
| `term_list` | 列出会话与空闲时长 |

> 一次性命令用 `shell_exec`；需要连续操作（先 cd 再执行、安装后立刻验证）用 `term_*`，最多 4 个会话，闲置 15 分钟自动回收。

### 任务
| 工具 | 说明 |
|---|---|
| `job_start` / `job_status` / `job_list` / `job_cancel` | 长任务；`job_start` 支持 `timeout_ms` |

### 日志 / 插件 / 组件
| 工具 | 说明 |
|---|---|
| `logs_read` | 分类（app/plugin/script/crash）+ 时间 + tag + 只看错误 |
| `plugins_list` / `plugin_toggle` | 插件列表与启停 |
| `components_list` / `component_install` / `component_remove` | 组件状态、安装、删除 |

### 文件 / 网络
| 工具 | 说明 |
|---|---|
| `files_list` / `file_read` / `file_write` | 目录有 `limit`；`file_read` 遇二进制自动转 base64 |
| `http_fetch` | 限时限量；支持自定义 `headers` |

## 调用示例

```python
import json, urllib.request

TOKEN = open("/sdcard/Android/data/com.wumin.wuminpy/files/agent-token").read().splitlines()[0]
URL = "http://127.0.0.1:8099/mcp?token=" + TOKEN

def mcp(method, params=None):
    body = {"jsonrpc": "2.0", "id": 1, "method": method}
    if params:
        body["params"] = params
    req = urllib.request.Request(URL, data=json.dumps(body).encode(),
                                 headers={"Content-Type": "application/json"}, method="POST")
    with urllib.request.urlopen(req, timeout=120) as r:
        return json.loads(r.read().decode())

def call(name, **args):
    res = mcp("tools/call", {"name": name, "arguments": args})
    return json.loads(res["result"]["content"][0]["text"])

call("ui_find", text="设置", click=True, timeout_ms=3000)
call("shell_exec", cmd="pip install msgpack", async=True)   # 长命令走任务
call("component_install", id="ndk-r29")                      # 返回 jobId
```

## 命令行

```bash
agentctl tools
agentctl call app_status
agentctl call ui_find text=首页 timeout_ms=2000 click=true
agentctl call python_eval code="print(1+1)"
```

## 兼容 REST

旧端点（`/tap`、`/ui`、`/text`、`/logs`、`/shot` 等）保留，全部转发到同一套工具实现，不存在两套逻辑。新接入建议直接用 `/mcp`。

## cv2 兼容层

App 内可直接 `import cv2`（PIL + numpy 实现，常用接口）：

```python
import cv2
img = cv2.imread("/sdcard/x.jpg")        # BGR
small = cv2.resize(img, (320, 240))
gray = cv2.cvtColor(small, cv2.COLOR_BGR2GRAY)
cv2.rectangle(small, (10, 10), (120, 90), (0, 0, 255), 2)
cv2.imwrite("/sdcard/out.png", small)
```

支持：`imread/imwrite/imshow/resize/cvtColor/threshold/flip/copyMakeBorder/
hconcat/vconcat/split/merge/rectangle/circle/line/putText/GaussianBlur/
medianBlur/erode/dilate/inRange/getRotationMatrix2D/warpAffine/Canny`。

注意：这是兼容层，不是完整 OpenCV（无 VideoCapture、无 DNN、无特征点等）；
需要完整 OpenCV 请用 proot 环境（`pip install opencv-python-headless` 5.0.0）。

## 模型检测（vision_detect）

```bash
agentctl call vision_detect image=/sdcard/x.jpg \
  model=/sdcard/Download/DSH-Go/models/shapes_yolov8.onnx annotate=true
```

- 输入尺寸、类别数从 **ONNX 文件头**自动解析，不用手传 `size`；
- 类别名读取同名 `.json` sidecar（`{"labels": [...], "size": 128}`），没有则用 COCO / `cls_N`；
- `annotate=true` 输出画框图到 `shots/`；
- 默认按类别做 NMS（`class_aware`）；
- `models_list` 列出模型目录及 sidecar 标签。

## 手机端模型训练（Python）

不用 torch，纯 numpy 就能在手机上训练**小型图像分类模型**：

| 工具 | 作用 |
|---|---|
| `ml_train` | 训练分类器（MLP，默认 32×32 输入 / 128 隐藏） |
| `ml_predict` | 用训练好的模型预测单张图 |
| `ml_eval` | 在数据集上评估准确率与各类别精度 |

数据集按类别分子目录：

```
/sdcard/Download/DSH-Go/ml_dataset/
  circle/*.png
  square/*.png
  triangle/*.png
```

调用示例：

```bash
agentctl call ml_train data_dir=/sdcard/Download/DSH-Go/ml_dataset epochs=30
agentctl call ml_predict model=<内部目录>/tools/models/shapes.npz image=/sdcard/.../circle/000.png
```

实测（合成三分类数据集）：120 张图、30 轮、**4.8 秒**，训练/验证准确率 **100%**。

### 能力边界（重要）

| 任务 | 手机端 | 说明 |
|---|---|---|
| 小图像分类（≤几十类、小分辨率） | ✅ 可训练 | 纯 numpy，秒级 |
| YOLO 目标检测训练 | ❌ 不建议 | 需要 GPU 与数小时训练，放电脑 |
| YOLO 推理 | ✅ | 电脑训练导出 ONNX → 「扩展 → 扩展包」装 onnxruntime → `vision_detect` |

训练产物是 `.npz`（numpy 权重 + 标准化参数），推理用同一套 numpy 前向；
如果要在电脑上继续用，可以按权重结构导出。

## 免重装扩展工具（Python）

内置工具是 Java（因为要无障碍 API），改它们需要重编 App。但**新增工具不用**：

1. 在 App 内部目录 `files/home/tools` 放一个 `.py`，函数接收一个 dict、返回 dict：
   （可用 MCP 的 `file_write` 写入，路径写 `/data/user/0/com.wumin.wuminpy/files/home/tools/xxx.py`）

```python
def run(args):
    return {"ok": True, "sum": int(args.get("a", 0)) + int(args.get("b", 0))}
```

2. 在同目录写 `wumin_tools.json` 登记：

```json
{
  "tools": [{
    "name": "demo_echo",
    "description": "示例工具",
    "inputSchema": {"type": "object", "properties": {"text": {"type": "string"}}},
    "module": "wumin_tool_demo",
    "function": "run"
  }]
}
```

3. **不用重装、不用重启**，下次 `tools/list` 就会多出这个工具，`tools/call` 直接可用。

执行方式：App 用内置 Python 跑 `wumin/agent/runner.py <module> <function>`，参数走 stdin、结果走 stdout，60 秒超时。

适合放进去的：OCR、数据处理、调用设备 Python 库、自定义业务脚本。需要无障碍的操作（读界面/点击/截图）建议调用内置工具或 `wumin.auto`。

> 目录位于 App 内部（卸载会清空）；旧的 `/sdcard/PYLibs/wumin_tools.json` 仍会被读取作为兼容。

## 安全

- MCP 请求体上限 **1MB**，超出直接 413；
- 文件工具只能访问 `/sdcard` 或 App 私有目录（canonical 前缀校验，防 `..` 绕过）；
- 组件安装强制 **sha256** 校验，清单缺失直接拒绝；
- 组件解压前先用 `tar -t` 列出条目，拒绝绝对路径与 `../` 穿越；
- 默认只监听 `127.0.0.1`；在 MCP 页面打开“允许局域网访问”后才监听 `0.0.0.0`，默认关闭。
- 所有请求校验 token（`?token=` 或 `X-Agent-Token`）；当前由 `mcp_enabled` 开关控制启动（默认开启），
  token 持久化在 SharedPreferences，并写入应用专属外部目录
  `/sdcard/Android/data/com.wumin.wuminpy/files/agent-token`（启动时删除旧公共 Download 副本），
  方便本机 adb/脚本读取。请勿在不可信环境或公共局域网开启 MCP。
- 特权能力边界：`shell_exec` 以 App uid 运行；`shizuku_exec` 以 Shizuku 授权的 shell/root 身份运行；
  `app_action accessibility.set` 需要 `WRITE_SECURE_SETTINGS` 或已授权 Shizuku；`app_*` 仅作用于本 App 进程内窗口。
  另有独立“代理调试工具”开关（MCP 页，默认开启），关闭后 `app_*`/`shizuku_*`/`logcat_tail` 返回未启用；
  这些工具的调用会写入 `McpAudit` 审计环。

## 已知限制

| 工具 | 限制 |
|---|---|
| `ui_input` 的 `submit` | 需要 Android 11+（`ACTION_IME_ENTER`），低版本会返回 `submitted=false` |
| `ui_wait_stable` | 界面有持续动画/时钟时可能一直不"稳定"，建议配合固定 `timeout_ms` |
| `ui_dump` 的 `nodeId` | 是一次性生成的，不能用于后续点击；点击请用 `ui_find` 或坐标 |
| `vision_detect` | 首次调用要加载模型，约 1-3 秒；后续走缓存 |
| `screen_capture as_image` | base64 体积较大（约 2-3MB），频繁调用建议 `scale=0.5` |
| `shell_exec` 超时 | 会先 SIGTERM 再 SIGKILL 进程组，但极端情况下子进程可能残留 |

## 建议后续新增

1. `ui_press`（回车/删除键）、`ui_toggle`（勾选）、`ui_pick`（下拉选择）；
2. `actions_run`：一次调用顺序执行多个动作，减少往返；
3. `ocr`：用设备上的 PaddleOCR 模型读文字；
4. `record_start/record_stop/record_play`：动作录制回放；
5. `notification_list`、`clipboard_get/set`。
