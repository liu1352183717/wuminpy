# wuminpy MCP 接入指南（给 AI / 自动化客户端）

wuminpy 是 Android 上的 Python 自动化 App，内置 MCP 服务，把整台手机的能力
暴露成 48 个工具：训练/推理模型、装组件、OCR、点击屏幕、跑 Python 和 shell。

> 工具全表见 [mcp-tools.md](mcp-tools.md)。参数名以 `tools/list` 返回的 schema 为准。

## 1. 连接

| 项 | 值 |
|---|---|
| 本机端点 | `http://127.0.0.1:8099/mcp` |
| 局域网端点 | App「AI工具 → MCP → 允许局域网访问」开启后：`http://<手机IP>:8099/mcp` |
| 鉴权 | `?token=<token>` 或请求头 `X-Agent-Token: <token>` |
| token 获取 | App「AI工具 → MCP」页显示，或读 `/sdcard/Download/DSH-Go/.agent-token` |
| 传输 | JSON-RPC 2.0 over HTTP POST；支持 SSE 与批量 |

协议版本：`2025-06-18` / `2025-03-26` / `2024-11-05` / `2024-10-07`（服务端自动协商）。

## 2. 握手 → 列工具 → 调用

```bash
TOKEN=$(cat /sdcard/Download/DSH-Go/.agent-token)
URL="http://127.0.0.1:8099/mcp?token=$TOKEN"

curl -s "$URL" -H 'Content-Type: application/json' -d '{
  "jsonrpc":"2.0","id":1,"method":"initialize",
  "params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"my-ai","version":"1.0"}}
}'

curl -s "$URL" -H 'Content-Type: application/json' \
  -d '{"jsonrpc":"2.0","id":2,"method":"tools/list"}'

curl -s "$URL" -H 'Content-Type: application/json' -d '{
  "jsonrpc":"2.0","id":3,"method":"tools/call",
  "params":{"name":"app_status","arguments":{}}
}'
```

`tools/call` 的返回：

```json
{"result":{"content":[{"type":"text","text":"{\"ok\":true,...}"}]}}
```

**注意：真正的结果在 `content[0].text` 里，是一段 JSON 字符串，需要二次解析。**

## 3. Python 客户端（推荐直接照抄）

```python
import json, urllib.request

TOKEN = open("/sdcard/Download/DSH-Go/.agent-token").read().splitlines()[0].strip()
URL = "http://127.0.0.1:8099/mcp?token=" + TOKEN
_id = 0

def rpc(method, params=None):
    global _id
    _id += 1
    body = {"jsonrpc": "2.0", "id": _id, "method": method}
    if params is not None:
        body["params"] = params
    req = urllib.request.Request(URL, data=json.dumps(body).encode(),
                                 headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=600) as resp:
        return json.loads(resp.read().decode())

def call(tool, **args):
    r = rpc("tools/call", {"name": tool, "arguments": args})
    if "error" in r:
        raise RuntimeError(r["error"])
    return json.loads(r["result"]["content"][-1]["text"])

print(call("app_status"))
```

## 4. 传输细节

- **SSE**：请求头加 `Accept: text/event-stream`，返回 `event: message\ndata: {json}`。
- **批量**：请求体传 JSON 数组，返回数组（通知类请求没有响应时返回 204）。
- **通知**：`notifications/initialized` 等返回 204，不要等响应体。
- **CORS**：所有响应带 `Access-Control-Allow-Origin: *`，支持 `OPTIONS` 预检。
- **错误**：JSON-RPC 错误码 `-32700` 解析失败、`-32601` 未知方法/工具、`-32602` 参数错误；
  HTTP 401 = token 不对，413 = 请求体超过 1MB。

## 5. 常见任务

### 5.1 训练 YOLO（App 内，bionic torch）

先确认组件：`components_list` → 若 `ml-python` 未安装：

```python
call("component_install", id="ml-python", wait_ms=900000)
```

然后跑训练（示例用内置小数据集，可换成自己的 `data.yaml`）：

```python
script = '''
import os
os.environ.setdefault("YOLO_CONFIG_DIR", os.path.expanduser("~/.config/Ultralytics"))
from ultralytics import YOLO
m = YOLO("/sdcard/Download/DSH-Go/yolo/pretrained/yolov8n.pt")
m.train(data="/sdcard/Download/DSH-Go/yolo_dataset/data.yaml",
        epochs=30, imgsz=128, batch=4, workers=0, device="cpu",
        project="/sdcard/Download/DSH-Go/yolo_runs", name="ai_run", exist_ok=True)
print("TRAIN DONE")
'''
call("file_write", path="/data/user/0/com.wumin.wuminpy/files/home/train.py", content=script)
print(call("shell_exec", cmd="python3 $HOME/train.py", timeout_ms=1800000))
```

参考耗时：150 张 64px 2 轮约 14 秒；128px 30 轮约 367 秒。

### 5.2 装组件

```python
print(call("components_list"))
call("component_install", id="ml-python", wait_ms=900000)   # torch/ultralytics/matplotlib
```

组件来自 GitHub Releases（`android_ndk`），安装到 App 的 `usr/`，删除用 `component_remove`。

### 5.3 屏幕 OCR + 点击

```python
r = call("ocr_screen", text_only=False)          # 截屏 + 识别，返回 items 带 cx/cy
for line in r["items"][:5]:
    print(line["text"], line["cx"], line["cy"])

call("ocr_screen", text_only=True)               # 只要文本
call("screen_capture", name="ai_shot")           # 单纯截图（JPEG/PNG）
```

点击某个文字（无障碍找不到时用坐标）：

```python
hit = call("ui_find", text="确定")
if hit.get("node"):
    b = hit["node"]["bounds"]
    call("ui_tap", x=(b["left"]+b["right"])//2, y=(b["top"]+b["bottom"])//2)
```

### 5.4 看界面 / 操作

```python
call("ui_text")                                  # 当前界面文字
call("ui_dump", mode="full")                     # 完整节点树
call("ui_find", text="微信", click=True)
call("ui_input", text="hello")                   # 需要先聚焦输入框
call("ui_swipe", x1=540, y1=1800, x2=540, y2=600, ms=300)
call("ui_key", key="back")
```

### 5.5 直接调 Java（`java_call`）

```python
call("java_call", **{"class": "android.os.Build$VERSION", "field": "SDK_INT"})   # 36
call("java_call", **{"class": "java.lang.Math", "method": "max", "args": "[3,7]"})  # 7
call("java_call", **{"class": "java.lang.System", "method": "currentTimeMillis"})
call("java_call", **{"class": "java.util.ArrayList", "new": True})  # 返回 {ref, repr}
```

- 走 App 内嵌解释器 + javabridge，Java 调用约 14µs/次（单次 MCP 往返约 0.5s）；
- 嵌套类用 `$`，如 `android.os.Build$VERSION`。

### 5.6 跑 Python / shell

```python
call("python_eval", code="print(1)")                         # 外部进程（默认，隔离）
call("python_eval", code="from android.os import Build; print(Build.VERSION.SDK_INT)",
     engine="app")                                           # 内嵌解释器，可用 javabridge 调 Java
```

- `engine="app"` 走 App 内嵌 CPython（JNI 桥），可直接 `import android` / `javabridge`，单次 Java 调用约 7 微秒；
- 默认 `engine="shell"` 是外部 `python3` 进程，崩溃不影响 App，但没有 javabridge。


```python
call("python_run", path="/sdcard/PYScripts/示例/ocr_test.py")
call("shell_exec", cmd="ls /sdcard/Download/DSH-Go | head")
```

### 5.6 模型转换（.pt → .onnx）

```python
r = call("yolo_export", model="/sdcard/Download/DSH-Go/yolo_runs/app/weights/best.pt", imgsz=128)
print(r)   # {"ok": true, "path": ".../best_128.onnx", "size": 452245}
```

- 依赖组件 `onnx-bionic`（onnx 1.19 + onnxscript + protobuf/abseil 运行库，14MB）；
- 导出用 `torch.export` + `torch.onnx.export(dynamo=True)`（Python 3.14 上 TorchScript 导出器不可用）；
- 产物是「小 onnx + 同名 `.onnx.data` 权重」，拷贝时两个一起带；
- 实测 10 秒，onnxruntime 检测结果与 `.pt` 一致。

### 5.7 一键流水线

`/sdcard/PYScripts/示例/yolo_pipeline.py` 把「训练 → 导出 ONNX → 推理」串起来（独立运行，不嵌套调 MCP）：

```bash
python3 /sdcard/PYScripts/示例/yolo_pipeline.py --epochs 30 --imgsz 128
python3 /sdcard/PYScripts/示例/yolo_pipeline.py --skip-train --model .../best.pt
```

实测（1 轮 / 64px）：训练 8 秒 → 导出 8 秒 → 推理 108ms。

### 5.8 模型推理

```python
img = "/sdcard/Download/DSH-Go/test/bus.jpg"
call("vision_detect", image=img, model="/sdcard/Download/DSH-Go/models/yolov8n.onnx")  # 快
call("vision_detect", image=img, model="/sdcard/Download/DSH-Go/yolo_runs/app/weights/best.pt", size=128)  # .pt 直用
```

## 6. 安全模型

- **token 等于手机控制权**：能执行任意命令、读写文件、点屏幕、装组件、截屏。
- 默认只监听 `127.0.0.1`；开局域网后同一 Wi-Fi 可访问；公网请自建隧道。
- 不要转发 token；不用时在 App 里关掉「允许局域网访问」或「启用 MCP 服务」。
- 所有 UI 操作依赖 App 的无障碍服务处于连接状态。

## 7. 排错

| 现象 | 原因 / 处理 |
|---|---|
| HTTP 401 | token 不对；重新从设置页或 token 文件读取 |
| `unknown tool` | 工具名拼错；先 `tools/list` 确认 |
| 调用超时 | 训练/装组件等长任务用 `shell_exec` 的 `timeout_ms` 或 `component_install.wait_ms` |
| `dlopen failed` on torch | 未装 `ml-python` 组件，或 App 版本过旧（需要资源版本 34+） |
| UI 操作无反应 | 无障碍服务未连接；先 `app_status` 看 accessibility |
| 截屏失败 | 同上，或系统限制（Android 11+ 才支持 takeScreenshot） |
