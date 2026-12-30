# wuminpy MCP 接入指南（给 AI / 自动化客户端）

wuminpy 是 Android 上的 Python 自动化 App，内置 MCP 服务，把整台手机的能力
暴露成 100+ 个工具：训练/推理模型、装组件、OCR、点击屏幕、跑 Python 和 shell，
以及不依赖无障碍的主 App 进程内调试（`app_*`）和 Shizuku 设备特权通道。

> 工具全表见 [mcp-tools.md](mcp-tools.md)。参数名以 `tools/list` 返回的 schema 为准。

## 1. 连接

| 项 | 值 |
|---|---|
| 本机端点 | `http://127.0.0.1:8099/mcp` |
| 局域网端点 | App「AI工具 → MCP → 允许局域网访问」开启后：`http://<手机IP>:8099/mcp` |
| 鉴权 | `?token=<token>` 或请求头 `X-Agent-Token: <token>` |
| token 获取 | App「AI工具 → MCP」页显示，或读应用专属目录 `/sdcard/Android/data/com.wumin.wuminpy/files/agent-token`（旧路径 `/sdcard/Download/DSH-Go/.agent-token` 启动时会删除） |
| 传输 | JSON-RPC 2.0 over HTTP POST；支持 SSE 与批量 |

协议版本：`2025-06-18` / `2025-03-26` / `2024-11-05` / `2024-10-07`（服务端自动协商）。

## 2. 握手 → 列工具 → 调用

```bash
TOKEN=$(cat /sdcard/Android/data/com.wumin.wuminpy/files/agent-token)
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

TOKEN = open("/sdcard/Android/data/com.wumin.wuminpy/files/agent-token").read().splitlines()[0].strip()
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

界面「扩展 → 扩展包」的进度显示在组件卡片内部，下载阶段可「暂停 / 继续」：暂停会保留 `.part` 断点，继续时用 HTTP Range 续传并校验 SHA256；校验/解压阶段不可暂停。MCP 的 `component_install` 是一次性调用（可用 `wait_ms` 同步等待），不提供暂停/恢复参数。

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

### 5.9 主 App 进程内掌控（不依赖无障碍）

`app_*` 工具直接读取主 App 的 Activity/View 树并执行真实 View 动作，标准新页面/控件自动可见可点，
不需要无障碍服务，也不需要每加一个功能就改 MCP 工具。复杂业务状态/动作由 app 模块或其它模块通过
`DebugStateProvider` / `DebugActionProvider` 注册。

```python
call("app_state")                                  # app/activity/config/permissions/mcp
call("app_ui_tree", max_depth=20)                  # 进程内 View 树（id/text/desc/bounds/checked）
call("app_ui_action", action="click", desc="打开抽屉式导航栏")
call("app_ui_action", action="click", text="权限服务")   # 文本不可点时自动命中可点击行
call("app_wait_for", text="无障碍权限", timeout_ms=3000)  # 等控件/Activity/state 条件
call("app_action", action="accessibility.set", args={"enabled": True})
call("app_screenshot", name="main", scale=0.5)      # 当前 App 窗口 PixelCopy/view.draw
call("app_events", since_seq=0, wait_ms=0)          # Activity 生命周期事件环；wait_ms>0 长轮询
call("app_ui_tree", max_depth=30)                  # WebView 节点带 meta.url/title/progress
call("app_action", action="webview.eval", args={"js": "document.body.innerText"})
call("app_ui_action", action="tap", x=860, y=168)     # 窗口坐标真实触摸（Compose/自绘区域）
call("app_ui_action", action="swipe", x=540, y=1700, x2=540, y2=600, duration_ms=250)
call("app_ui_tree", max_depth=30)                      # Compose 根节点 meta 含语义节点列表
call("app_action", action="compose.click", args={"text": "Tab"})  # Compose 语义动作/触摸回退
call("app_action", action="compose.set_text", args={"test_tag": "input", "value": "hello"})
call("app_state", sections=["mcp"])                # mcp.audit 特权/语义操作审计
call("shizuku_status")
call("shizuku_exec", command="pm grant com.wumin.wuminpy android.permission.WRITE_SECURE_SETTINGS")
call("logcat_tail", lines=200, crash_only=True)      # Shizuku 读取系统 logcat / crash buffer
call("logs_wait", tag="McpAudit", text="...", timeout_ms=5000)  # 等待匹配 App 日志（长轮询）
call("app_record_start", name="my_flow")             # 通用树录制（不依赖无障碍）
call("app_record_stop")                              # -> /sdcard/PYScripts/recordings/my_flow.app.jsonl
call("app_replay", path="my_flow", delay_ms=400)     # 按通用树回放（触摸优先选择器，回退坐标）
call("media_projection", action="status")            # 可选 MediaProjection 通道状态
call("media_projection", action="request")           # 弹系统录屏授权，用户点“立即开始”
call("screen_capture", source="mediaprojection")     # 授权后整屏截图（auto 也会自动尝试该通道）
call("media_projection", action="record_start", name="demo")  # MediaRecorder 录 MP4
call("media_projection", action="record_stop")
call("mcp_tasks", action="list", type="shell_job")    # 统一任务管理：list/status/cancel/cancel_all
```

`app_screenshot` 仅截当前 App 窗口（支持 Android 8+）；整屏/其它应用截图优先用
`screen_capture`（无障碍 API 30+ 或 Shizuku `screencap` 自动回退）。
App 崩溃日志也可直接用 `logs_read kind="crash"`（不依赖 Shizuku）。
特权/语义操作（`app_action`、`shizuku_exec`、`logcat_tail`）会写入审计环：`app_state.mcp.audit`
或 `logs_read tag="McpAudit"` 可查看最近调用。
`logs_wait` 可等待 App/崩溃日志出现匹配条目（默认从调用时刻开始），与 `app_wait_for`/`app_events`
配合，操作后无需反复轮询。
标准 View 用语义选择器（id/text/desc/class/path）操作；Compose、自绘等 View 树不可见的区域用
`app_screenshot` 定位后调用 `app_ui_action` 的 `tap` / `swipe`（向 decorView 派发真实触摸事件）。
Compose 页面还会在 `app_ui_tree` 的 Compose 根节点 `meta.nodes` 中给出语义节点（含 `node_id`、text/desc/
test_tag/role/checked/bounds），可用 `app_action compose.click / compose.long_click / compose.set_text`
按语义操作；没有 `OnClick` 语义动作的自定义手势控件会自动回退为按节点 bounds 派发触摸。

#### 通用树动作录制/回放（不依赖无障碍）

- `app_record_start` / `app_record_stop` / `app_record_status`：录制通过 `AppDebugHub` 通用树完成，
  记录三类步骤：MCP 的 `app_ui_action` 调用、`app_action` 语义动作、以及包装 Window.Callback 捕获的
  真实触摸（tap / 长按 / swipe）和返回键。文件写到 `/sdcard/PYScripts/recordings/<name>.app.jsonl`。
- `app_replay`（`path` 可传绝对路径或 recordings 下文件名，可省略 `.app.jsonl`）：按顺序回放；
  UI 动作走 `app_ui_action`，语义动作走 `app_action`，真实触摸优先用录制的通用树选择器
  （`id/text/desc`，Compose 语义节点用 `compose_selector`）匹配，失败回退坐标 `tap/long_click/swipe`。
  支持 `delay_ms` 固定间隔、`speed` 倍速、`stop_on_error`（默认 true），返回每步结果与失败诊断。
- 原有 `record_start/record_stop/record_status` 仍是无障碍版（可跨 App 录屏式操作并生成 `wumin.auto`
  脚本），两套互不影响。真实手的文字输入若未经过 `app_ui_action set_text`，不会被通用树录制（可录制后
  用 `app_replay` 或手工补 `set_text`）。
- 生命周期：关闭“代理调试工具”开关会立即停止正在进行的录制（写入 stop 标记）、取消回放、
  释放所有 Window.Callback 监听；关闭后仍允许 `app_record_stop` / `app_record_status`
  执行收尾，其余 `app_*` 返回未启用。录制/回放也会注册到 `mcp_tasks`（`action_record` / `action_replay`）。
- 文件隔离：每次录制使用独立文件，同名自动编号（`name.app.jsonl` → `name_2.app.jsonl`…），
  不会覆盖旧录制，回放只读取本次录制的文件；真实触摸的 `PendingTouch` 绑定录制 generation，
  停止录制会清空 pending，抬起时再次校验 generation，跨会话手势不会写入新录制。
- 返回名称：`app_record_start` / `app_record_stop` / `app_record_status` 返回
  `requested_name`（用户原始输入）、`name`（实际文件名去掉 `.app.jsonl`，如 `test_2`）、
  `path`（完整文件路径）；按 `name` 或 `path` 回放都命中本次新文件，不会执行旧同名录制。

#### 可选 MediaProjection 整屏通道

- `media_projection`：`action=status` 查状态；`action=request` 打开系统录屏授权弹窗（需用户在手机点
  “立即开始”）；`action=record_start` / `record_stop` 用 MediaRecorder 录制 MP4 到
  `/sdcard/Download/DSH-Go/recordings/`（可传 `name`/`bitrate`）；`action=stop` 关闭会话。
- 兼容 Android 14+：整个会话只创建一个 VirtualDisplay（`stream_mode=single-virtual-display`）；
  录屏开始时用 `setSurface()` 把输出切到 MediaRecorder，停止后切回 ImageReader。录屏期间不提供截图
  （`status.capture_available=false`，显式截图会提示先 `record_stop`）；录屏会话在 `mcp_tasks`
  中为 `screen_record` 任务，可用 `mcp_tasks cancel` 结束录屏。
- 状态与恢复：`status.output_mode` 只有 `capture` / `recording` / `capture_unavailable`；
  只有 `setSurface()` 成功切回 ImageReader 后才提交 `capture` 状态。若恢复失败会标记
  `output_mode=capture_unavailable`、`capture_available=false`、`recovery_action=restore_capture`，
  可调用 `media_projection action=restore_capture` 重试；截图调用也会自动尝试恢复一次。
- 录屏文件保护：录制先写入同目录临时文件，成功停止后再改名为最终文件；目标名已存在时自动编号
  （`name_2.mp4` 等），启动失败只删除本次临时文件，绝不覆盖或删除已有同名录像。
  录屏任务的登记/完成/失败/取消由 `MediaProjectionSession` 直接上报 `mcp_tasks`（带 task_id）。
- 已在 Android 10（Redmi Note 7 Pro / SDK 29）与 Android 16（OnePlus PKR110 / SDK 36）真机验证：
  授权后截图、录屏（含 `setSurface` 切回后再次截图）、录屏中拒绝截图/恢复、`mcp_tasks` 取消录屏及
  同名文件保护均正常；Android 16 上未触发单 MediaProjection 重复 `createVirtualDisplay` 限制。
- 授权后 `screen_capture` 可传 `source="mediaprojection"` 取整屏 PNG/JPEG；默认 `source="auto"`
  按“无障碍 → MediaProjection（若会话活动）→ Shizuku”顺序尝试；也可显式 `accessibility` / `shizuku`。
- 授权仅当前会话有效，进程被杀/重启后需重新 `request`。该通道需要 manifest 声明 mediaProjection
  前台服务与独立通知（系统要求），不依赖无障碍或 Shizuku。

#### 进程隔离 MCP 守护

- 独立进程 `:mcp_guard` 的 `McpWatchdogService` 每 2 秒做一次轻量应用级健康检查：带 token POST
  `/mcp` 执行 JSON-RPC `ping`（`health_mode=http`，可识别 TCP 仍可连接但 HTTP 处理线程卡死）；
  连续 3 次失败后进入固定 12 秒恢复窗口并拉起主进程/MCP。
- 恢复状态机（`McpWatchdogState`）保证恢复期间不再刷新截止时间、不会重复触发恢复；宽限期结束后
  先重新确认主进程 pid 与恢复开始时一致才用同 uid 信号结束该进程，pid 已变化或进程不存在时
  只等待 8 秒冷却后重新评估；恢复动作本身未能发出时跳过进杀级升级。
- 状态可查 `mcp_server.watchdog` 或 `app_state(sections=["mcp"]).mcp.watchdog`：包含 `alive`、
  `state`（normal/recovering）、`health_mode`、`last_probe_ok`、`last_health_error`、`last_ok_at`、
  `fail_count`、`recoveries`、`kills`、`recovery_deadline`、`recovery_target_pid`、
  `last_recovery_reason`、`stale` 等；状态文件为应用内 `files/mcp_watchdog.json`。
- 关闭 MCP 开关时会同时停止守护服务且不再拉起；重新开启后由 App 启动流程重新启动守护。

#### MCP 统一任务管理（mcp_tasks）

- `mcp_tasks` 统一管理 MCP 侧长耗时/可取消任务：`action=list|status|cancel|cancel_all`，
  返回统一任务 ID（`mcp-...`）、类型、标签、状态（running/cancelling/timing_out/completed/failed/cancelled/timed_out）、
  超时、耗时、`ref_id`、错误/结果摘要；支持按 type/state 过滤。
- 当前接入：`action_record`、`action_replay`、`ui_wait`、`logs_wait`、`shizuku_exec`、
  `logcat_tail`、`screen_record`、`python_run`、`shell_job`。Python 执行仍由
  `PythonRuntimeManager` 管理（取消走 `requestStop`），shell job 仍由 `AgentShellRuntime` 管理，
  其余能力保持各自实现；任务层只协调生命周期、超时与取消。
- 状态唯一来源：Python 终态由 `PythonRuntimeManager` 事件主动上报（FINISHED→completed、
  FAILED/CRASHED→failed 并保留错误原因、CANCELLED→cancelled），`python_run` 不再用
  “是否仍在追踪”推断成功；已完成任务再取消会返回 `ok:false` 且状态保持 completed。
  录制/回放任务由 `AppActionRecorder` 实际控制点登记并带 generation，旧任务取消钩子不会误停新录制/回放；
  屏幕录制由 `MediaProjectionSession` 上报；等待类任务在自身循环退出时上报终态。
- 取消确认：取消先把状态置为 `cancelling` 再调用取消钩子；钩子返回 true（已确认停止）→ `cancelled`，
  返回 false → 等待执行器确认退出后上报 `cancelled`/`failed`；钩子抛异常 → `failed` 并保留
  “取消失败: …”；`cancelling` 超过 15 秒未确认也会进入 `failed`。
- 超时两阶段：超时先把状态置为 `timing_out`，再由独立清理线程（`mcp-task-cleanup-*`）执行停止钩子；
  只有执行器确认资源已回收（返回 true 或主动上报终态）后才提交 `timed_out`，清理失败/钩子异常为
  `failed` 并保留原因；`timing_out` 超过 15 秒未确认同样进入 `failed`。单线程超时调度器
  （`mcp-task-timeout`）只做状态切换与投递，不在调度线程同步执行耗时的进程回收，避免阻塞其他任务超时。
- 清理并发有界与排队/确认分离：清理池为固定 4 线程 + 容量 32 的有界队列；池满时调度线程不阻塞
  也不丢弃清理，每 50ms 重试提交，空转线程自动回收。进入 `cancelling`/`timing_out` 只开始排队
  （`cleanup_queued_at`），**排队时间不计入 15 秒确认期限**；清理线程真正开始执行时才记录
  `cleanup_started_at` 并启动确认计时，确认完成后提交终态。等待超过独立阈值 `queue_warn_ms`
  （默认 15000ms）只设置 `queue_warned=true` 与 `queue_warning` 告警，不改变任务状态、不丢弃
  尚未执行的清理；即使任务已因执行器结果进入终态，已排队的清理仍会执行资源回收，但不会改写终态。
  任务 JSON 同时返回 `queue_wait_ms`（等待清理线程的耗时）。
- 停止原因与执行器结果分离：`McpTaskManager.StopCause`（`CANCEL`/`TIMEOUT`/`SHUTDOWN`）决定进入
  `cancelling` 还是 `timing_out`，`reason` 仅用于错误描述与日志；任务 JSON 额外返回
  `stop_cause`（`cancel`/`timeout`/`shutdown`）。执行器权威确认自然结束（`completed`）时，
  即使任务已处于 `cancelling`/`timing_out` 也立即结算为 `completed`，不会被停止流程或确认超时改写为
  `failed`/`cancelled`；Shell Job 的自然结束结算与停止判定在 `job.lock` 内串行，保证
  `completed` 对 `job_status.stage=done`、`cancelled/timed_out` 对 `cancelled/timeout` 不分叉。
- 首次停止原因胜出：`mcp_tasks cancel`、`job_cancel` 与自动/自检超时全部统一进入 `McpTaskManager`；
  第一个停止请求决定进入 `cancelling` 还是 `timing_out`，后续取消/超时只共享同一轮清理，不改写原因、
  不重复执行钩子；超时已先到时 `mcp_tasks cancel`/`job_cancel` 返回 `ok:false` 并带
  `timing_out:true`/错误说明，不会出现 `job_cancel ok=true` 而任务最终 `timed_out` 的状态不一致。
- Shell Job：每个 job 通过 `setsid` 建立独立会话/进程组，PID 文件记录 leader/PID==PGID；
  取消、超时、正常退出都会回收整个进程组并确认无存活进程后再结算任务（`mcp_tasks cancel`、
  `job_cancel`、`timeout_ms` 三种路径都会终止后台子进程）；启动与取消共用同一把锁，取消先到时
  worker 不再启动进程，避免“进程尚未创建”竞态；`job_status` 仅在清理确认后变为非 running。
  `job_cancel` 返回的 `ok`/`killed` 仅在任务确实进入 `cancelled` 时为 true；`job_status.stage`
  与任务终态一致（`cancelled`/`timeout`/`cleanup_failed`），`timed_out` 出现时 `running` 必为 false。
  `endedAt` 写入职责明确：自然结束由完成分支、执行异常由异常清理分支、取消/超时由 `stopJob`
  清理完成后写入；worker 等待清理线程排队期间不写 `endedAt`，`job_status.running` 保持 true、
  `elapsedMs` 继续计时，`cleanupJobs` 不会把排队中的 job 当作已结束移除。
- 主线程任务超时采用非中断取消：`AppDebugHub.onMain` 超时只 `removeCallbacks` + `cancel(false)`，
  不会打断 Android 主线程，迟到的结果被丢弃。
- 跨模块生命周期回归脚本：`tests/mcp/lifecycle_regression.py`（真机覆盖 Python 四种终态、
  录制 A/B 任务隔离与同名文件隔离、logs_wait/app_wait_for/shell_job 取消、Shell 子进程在
  cancel/job_cancel/timeout 后不得继续写文件、超时 `running→timing_out→timed_out` 两阶段且终态后无
  新输出/子进程写入、job_cancel 与自动超时竞争时终态唯一且返回一致、按返回的 `name` 回放命中新文件）；
  并覆盖自然结束与取消/极短超时竞争时 task 与 job 状态一致、5 个以上 Shell Job 并发超时排队期间
  `job_status.running` 始终为 true；测试使用随机目录与唯一名称，只清理本轮创建的资源。

### 5.10 一键部署与调试（PC 端）

仓库脚本 `tools/mcp_deploy.py` 把「构建 benchmark APK → 安装 → 拉起 → 等 MCP 就绪 → 健康检查」
合成一条命令；自动读取 `ANDROID_SERIAL` / 唯一在线设备、SDK 与 JDK 环境，token 走应用专属目录：

```bash
python wuminpy/tools/mcp_deploy.py                       # 完整：构建 + 安装 + 拉起 + 健康检查
python wuminpy/tools/mcp_deploy.py --skip-build          # 复用已构建 APK 只安装/拉起
python wuminpy/tools/mcp_deploy.py --skip-build --skip-install --restart  # 只重启并等 MCP
python wuminpy/tools/mcp_deploy.py --skip-build --screenshot .tmp-test/home.png
python wuminpy/tools/mcp_deploy.py --skip-build --ui scripts/demo.ui.py --ui-mode float
```

- `--serial <id>` 指定设备；`--variant benchmark|debug` 选择构建变体；`--restart` 拉起前先 force-stop。
- 拉起后会等启动动画（`SplashOverlayView`）退场再输出健康摘要/截图，避免拍到启动画面；
  `--ui-ready-timeout 0` 可跳过该等待，`--wait-timeout` 控制 MCP 就绪超时。
- `--screenshot PATH` 调 `app_screenshot` 并把 PNG 拉回本机（`--screenshot-scale` 默认 0.5）。
- `--ui PATH` 把本地 `.ui.py` 推到 `/sdcard/PYScripts/_mcp_deploy_<文件名>` 并调 `vdisplay_run`；
  重复执行即热重启该脚本（`--ui-mode float|virtual`，`--ui-debug` 透传调试模式）。
- 若“代理调试工具”开关被关闭，脚本会给出明确提示并退出非 0，不会自行绕过。
- 关闭 MCP 服务时独立守护进程也会停止，不会在用户禁用后偷偷恢复端口。
- `media_projection` 整屏捕获需要用户在系统弹窗明确授权（每次会话有效），不会静默开启。

## 6. 安全模型

- **token 等于手机控制权**：能执行任意命令、读写文件、点屏幕、装组件、截屏。
- 默认只监听 `127.0.0.1`；开局域网后同一 Wi-Fi 可访问；公网请自建隧道。
- 不要转发 token；不用时在 App 里关掉「允许局域网访问」或「启用 MCP 服务」。
- MCP 页还有“代理调试工具”开关（默认开启）：关闭后 `app_*`、`shizuku_*`、`logcat_tail` 工具返回未启用，
  同时停止正在进行的通用树录制、取消回放并释放窗口监听（关闭期间仍允许 `app_record_stop` /
  `app_record_status` 收尾），仍保留基础 MCP 能力；需要完全掌控时再打开。
- `ui_*` 依赖 App 的无障碍服务处于连接状态；主 App 进程内界面使用 `app_*`，不依赖无障碍。
- `shizuku_exec` 以 Shizuku 授权的 shell/root 身份运行；`app_action accessibility.set` 需要
  `WRITE_SECURE_SETTINGS` 或已授权的 Shizuku。

## 7. 排错

| 现象 | 原因 / 处理 |
|---|---|
| HTTP 401 | token 不对；重新从设置页或 token 文件读取 |
| `unknown tool` | 工具名拼错；先 `tools/list` 确认 |
| 调用超时 | 训练/装组件等长任务用 `shell_exec` 的 `timeout_ms` 或 `component_install.wait_ms` |
| `dlopen failed` on torch | 未装 `ml-python` 组件，或 App 版本过旧（需要资源版本 34+） |
| UI 操作无反应 | 无障碍服务未连接；先 `app_status` 看 accessibility |
| 截屏失败 | 同上，或系统限制（Android 11+ 才支持 takeScreenshot） |
