# wuminpy MCP 工具全表

带 `*` 的参数必填。接入方式见 [mcp.md](mcp.md)；共 **113** 个工具（与设备 `tools/list` 对齐）。

## 设备、应用与日志

| 工具 | 说明 | 参数 |
|---|---|---|
| `app_launch` | 按包名拉起应用。 | `package*:string` |
| `app_status` | 查看 App 与设备状态：前台包名、无障碍是否可用、系统版本、屏幕尺寸、版本号。 | — |
| `apps_list` | 列出可启动的应用（名称 + 包名），可按关键字过滤。 | `query:string`, `limit:integer` |
| `clipboard` | 读写剪贴板文本（action=get/set）。 | `action:string`, `text:string` |
| `download` | 下载 URL 到手机文件（二进制安全）。 | `url*:string`, `path:string`, `max_bytes:integer`, `timeout_ms:integer` |
| `logs_clear` | 清空 App 日志（crash 日志默认保留）。 | `kind:string` |
| `logs_read` | 读取 App 日志，可按分类/时间/关键字筛选。 | `kind:string`, `n:integer`, `since_ms:integer`, `tag:string`, `error_only:boolean` |
| `logs_wait` | 等待 App 日志出现匹配条目（长轮询，支持 tag/text/error_only/since_ms 与超时）。 | `kind:string`, `text:string`, `tag:string`, `error_only:boolean`, `since_ms:integer`, `timeout_ms:integer`, `interval_ms:integer`, `limit:integer` |
| `mcp_server` | MCP 服务信息与控制：查看地址/局域网开关。 | `action:string` |
| `notify` | 发一条系统通知（任务完成提醒）。 | `title*:string`, `text*:string` |
| `plugin_toggle` | 启用/停用插件。 | `id*:string`, `activate:boolean` |
| `plugins_list` | 列出插件与状态。 | — |

## MCP 统一任务管理

| 工具 | 说明 | 参数 |
|---|---|---|
| `mcp_tasks` | MCP 统一任务管理：list/status/cancel/cancel_all；事件驱动状态源，取消/超时两阶段（cancelling/timing_out），StopCause 枚举（cancel/timeout/shutdown），首次停止原因胜出，执行器权威 completed 优先结算；有界清理池，排队与执行确认计时分离，排队超时仅告警不丢弃清理。 | `action:string`, `id:string`, `type:string`, `state:string`, `limit:integer` |

> 任务类型：action_record / action_replay / ui_wait / logs_wait / shizuku_exec / logcat_tail / screen_record / python_run / shell_job。

## 界面自动化（无障碍）

| 工具 | 说明 | 参数 |
|---|---|---|
| `ui_assist_dump` | 通过默认助手 AssistStructure 读取焦点界面树（不依赖无障碍）。 | `timeout_ms:integer`, `max_nodes:integer`, `redact:boolean` |
| `ui_dump` | 读取界面节点树。mode=interactive 只保留可点击/有文字节点。 | `mode:string`, `max_nodes:integer`, `package:string` |
| `ui_find` | 按文字/描述查找节点，可等待、可直接点击。 | `text*:string`, `timeout_ms:integer`, `click:boolean`, `exact:boolean`, `prefer_clickable:boolean`, `index:integer`, `package:string` |
| `ui_input` | 向输入框写文字：可清空、可提交（回车）。 | `text*:string`, `clear:boolean`, `submit:boolean`, `node_text:string` |
| `ui_key` | 发送系统按键：back / home / recents / notifications / quick_settings。 | `key*:string` |
| `ui_longpress` | 长按屏幕坐标。 | `x*:integer`, `y*:integer`, `ms:integer` |
| `ui_node_at` | 查询屏幕坐标处的节点（用于确认点击目标）。 | `x*:integer`, `y*:integer` |
| `ui_scroll` | 滚动屏幕；可指定 until_text 自动滚到文字出现为止。 | `direction*:string`, `ms:integer`, `until_text:string`, `max_times:integer` |
| `ui_swipe` | 从一点滑到另一点。 | `x1*:integer`, `y1*:integer`, `x2*:integer`, `y2*:integer`, `ms:integer` |
| `ui_tap` | 点击屏幕坐标。 | `x*:integer`, `y*:integer` |
| `ui_text` | 读取界面扁平文字列表（带中心坐标，可按包名过滤）。 | `package:string` |
| `ui_wait` | 等待文字出现。 | `text*:string`, `timeout_ms:integer`, `package:string` |
| `ui_wait_stable` | 等待界面稳定（节点树连续一段时间不变），减少误操作。 | `timeout_ms:integer`, `stable_ms:integer` |

## 动作录制

| 工具 | 说明 | 参数 |
|---|---|---|
| `record_start` | 开始无障碍操作录制（点击/输入/滚动），停止时生成脚本。 | `name:string` |
| `record_stop` | 停止无障碍录制并生成 /sdcard/PYScripts/<name>.py。 | — |
| `record_status` | 查看无障碍录制状态。 | — |
| `record_floaty` | 显示/关闭悬浮录制按钮。 | `enabled*:boolean` |

> `record_*` 为无障碍版录制（可跨 App，生成 `wumin.auto` 脚本）；主 App 进程内通用树录制/回放见 `app_record_*` / `app_replay`。

## 主 App 进程内调试（不依赖无障碍）

| 工具 | 说明 | 参数 |
|---|---|---|
| `app_state` | 读取主 App 进程内状态聚合：app/activity/config/permissions/mcp 及注册的 DebugStateProvider。 | `sections:array` |
| `app_ui_tree` | 读取当前主 App Activity 的进程内 View 树，不依赖无障碍；WebView/Compose 等节点带 `meta`（URL/标题或 Compose 语义节点列表）。 | `max_depth:integer`, `max_nodes:integer`, `include_invisible:boolean` |
| `app_ui_action` | 对主 App View 执行通用动作：click/long_click/set_text/clear_text/scroll/tap/swipe/back；tap/swipe 用窗口坐标派发真实触摸，可操作 Compose/自绘区域。 | `action*:string`, `id:string`, `text:string`, `desc:string`, `class:string`, `path:string`, `index:integer`, `contains:boolean`, `value:string`, `direction:string`, `amount:integer`, `x:integer`, `y:integer`, `x2:integer`, `y2:integer`, `duration_ms:integer`, `timeout_ms:integer` |
| `app_action` | 执行 DebugActionProvider 语义动作（内置 accessibility.set/toggle、webview.eval、compose.click/long_click/set_text；调用记录进入审计环）。 | `action*:string`, `args:object` |
| `app_screenshot` | 截取当前主 App 窗口（PixelCopy，失败回退 decorView.draw），支持 Android 8+。 | `name:string`, `scale:number`, `as_image:boolean` |
| `app_wait_for` | 等待控件/Activity/app_state 字段满足条件，支持 gone 与超时诊断。 | `text:string`, `desc:string`, `id:string`, `class:string`, `activity:string`, `state:string`, `equals:string`, `contains:boolean`, `gone:boolean`, `timeout_ms:integer`, `interval_ms:integer` |
| `app_events` | 主 App Activity 生命周期事件环，支持 since_seq 增量拉取与 wait_ms 长轮询。 | `since_seq:integer`, `wait_ms:integer`, `limit:integer`, `types:array` |
| `app_record_start` | 开始基于通用树录制（MCP 动作 + 真实触摸/返回键，不依赖无障碍）。 | `name:string` |
| `app_record_stop` | 停止通用树录制并返回 .app.jsonl 路径与步数。 | — |
| `app_record_status` | 查看通用树录制/回放状态。 | — |
| `app_replay` | 回放 .app.jsonl：动作走通用树，触摸优先选择器、失败回退坐标。 | `path*:string`, `speed:number`, `delay_ms:integer`, `stop_on_error:boolean`, `max_results:integer` |

## 屏幕、OCR 与视觉

| 工具 | 说明 | 参数 |
|---|---|---|
| `ocr_image` | OCR 识别图片文字（dbnet 检测 + crnn 识别，纯 Python）。 | `image*:string`, `det_thresh:number`, `min_score:number`, `text_only:boolean`, `upright:boolean` |
| `ocr_screen` | 截屏并 OCR 识别屏幕文字。 | `min_score:number` |
| `screen_capture` | 截屏。支持裁剪区域与缩放，as_image=true 直接返回图像内容；source=auto/accessibility/mediaprojection/shizuku。 | `name:string`, `region:string`, `scale:number`, `source:string`, `as_image:boolean` |
| `media_projection` | 可选 MediaProjection 整屏通道控制：status/request/stop/record_start/record_stop/restore_capture（单 VirtualDisplay 切换截图/录屏，录屏期间不可截图；临时文件成功后改名、同名自动编号；MP4 到 DSH-Go/recordings）。 | `action*:string`, `name:string`, `bitrate:integer` |
| `vision_detect` | 用 ONNX 模型检测图片中的目标（自动读模型输入尺寸/类别名）。 | `image*:string`, `model:string`, `conf:number`, `iou:number`, `size:integer`, `labels:array`, `annotate:boolean`, `annotate_path:string`, `class_aware:boolean` |
| `yolo_export` | 把 App 内训练的 .pt 导出为 ONNX（dynamo）。 | `model*:string`, `imgsz:integer`, `opset:integer`, `output:string` |
| `image_find` | 模板匹配找图（OpenCV，image 为空则截屏）。 | `template*:string`, `image:string`, `threshold:number`, `region:string`, `max_results:integer`, `scale_min:number`, `scale_max:number`, `scale_x_min:number`, `scale_x_max:number`, `scale_y_min:number`, `scale_y_max:number`, `steps:integer`, `angle_min:number`, `angle_max:number`, `angle_steps:integer` |
| `image_find_multi` | 一次匹配多个模板，返回各自命中。 | `templates*:string`, `image:string`, `threshold:number`, `max_results:integer`, `region:string` |
| `feature_find` | 特征点匹配（SIFT/ORB + 单应，支持旋转/缩放/透视）。 | `template*:string`, `image:string`, `method:string`, `ratio:number`, `min_matches:integer`, `region:string`, `ransac:number` |
| `shape_find` | 轮廓形状匹配（Hu 矩，旋转/缩放不敏感）。 | `template*:string`, `image:string`, `threshold:number`, `region:string`, `max_results:integer`, `min_area_ratio:number`, `max_area_ratio:number` |
| `color_at` | 读取若干坐标的像素颜色。 | `points*:string`, `image:string`, `region:string` |
| `color_check` | 判断某点颜色是否接近目标色。 | `x*:integer`, `y*:integer`, `color*:string`, `tolerance:integer`, `image:string` |
| `color_find` | 按颜色找像素点（带容差，image 为空则截屏）。 | `color*:string`, `image:string`, `tolerance:integer`, `region:string`, `limit:integer`, `mode:string` |
| `color_find_any` | 同时查找多种颜色。 | `colors*:string`, `image:string`, `tolerance:integer`, `limit:integer`, `region:string` |
| `color_find_multi` | 多点找色（points 形如 0,0,#ff0000;...）。 | `points*:string`, `image:string`, `tolerance:integer`, `region:string`, `limit:integer` |
| `color_find_regions` | 找色并聚类成色块（返回 bbox）。 | `color*:string`, `image:string`, `tolerance:integer`, `region:string`, `min_area:integer`, `max_regions:integer` |

## Python 与命令执行

| 工具 | 说明 | 参数 |
|---|---|---|
| `python_eval` | 直接执行一段 Python 代码并返回输出（同步，限时）。 | `code*:string`, `timeout_ms:integer`, `engine:string` |
| `python_run` | 运行手机目录下的 Python 脚本（异步，返回 scriptId）。 | `path*:string`, `debug:boolean` |
| `python_session` | 内嵌 Python 常驻会话管理（status/stop）。 | `action:string` |
| `java_call` | 直接调用 Java 类（静态方法/字段/构造，javabridge）。 | `class*:string`, `method:string`, `field:string`, `args:string`, `new:boolean` |
| `script_pool` | 脚本进程池（status/diagnostics/reset）。 | `action:string` |
| `shell_exec` | 执行一条命令（一次性 shell，环境变量齐全，自动去掉启动横幅）。长命令用 async。 | `cmd*:string`, `cwd:string`, `env:object`, `timeout_ms:integer`, `async:boolean`, `clean:boolean` |
| `job_start` | 启动后台任务（长命令、安装等），立即返回 jobId。 | `cmd*:string`, `name:string`, `timeout_ms:integer` |
| `job_status` | 查询任务状态与输出。 | `id*:string`, `tail:integer` |
| `job_list` | 列出所有任务。 | — |
| `job_cancel` | 取消任务。 | `id*:string` |

## 文件读写

| 工具 | 说明 | 参数 |
|---|---|---|
| `file_read` | 读取文本文件。 | `path*:string`, `max_bytes:integer` |
| `file_write` | 写入文本文件（仅 /sdcard）。 | `path*:string`, `content*:string`, `append:boolean` |
| `files_list` | 列出目录内容（默认最多 200 项，目录优先）。 | `path*:string`, `limit:integer` |

## 组件、模型与训练

| 工具 | 说明 | 参数 |
|---|---|---|
| `component_install` | 下载安装组件。默认异步返回 jobId；wait_ms>0 时同步等待。 | `id*:string`, `wait_ms:integer` |
| `component_remove` | 删除已安装组件（共享目录组件会按清单文件清理）。 | `id*:string` |
| `components_list` | 列出可下载组件及状态。 | — |
| `models_list` | 列出可用的 ONNX 模型（含输入尺寸、类别数与 sidecar 标签）。 | `dir:string` |
| `ml_train` | 训练手机端小型图像分类模型（numpy，无需 torch） | `data_dir*:string`, `epochs:integer`, `lr:number`, `hidden:integer`, `out:string` |
| `ml_predict` | 用小模型预测单张图片 | `model*:string`, `image*:string` |
| `ml_eval` | 在数据集上评估模型准确率 | `model*:string`, `data_dir*:string` |

> `ml_train` / `ml_predict` / `ml_eval` 来自内置自定义工具资产 `app/src/main/assets/train_tools/wumin_tools.json`。

## 持久终端

| 工具 | 说明 | 参数 |
|---|---|---|
| `term_start` | 开一个持久终端会话（cd/export 会保留）。 | `cwd:string` |
| `term_write` | 向会话写入命令或文本。 | `session*:string`, `input*:string`, `newline:boolean` |
| `term_read` | 读取会话新增输出（可等待）。 | `session*:string`, `wait_ms:integer`, `max_chars:integer` |
| `term_close` | 关闭终端会话。 | `session*:string` |
| `term_list` | 列出终端会话。 | — |

## 网络请求

| 工具 | 说明 | 参数 |
|---|---|---|
| `http_fetch` | 发起 HTTP 请求并返回文本（限时限量）。 | `url*:string`, `method:string`, `body:string`, `headers:object`, `timeout_ms:integer`, `max_bytes:integer` |

## 调试

| 工具 | 说明 | 参数 |
|---|---|---|
| `debug_info` | 调试信息：进程、内存、目录、Python 环境、组件数量。 | — |
| `debug_session` | 管理独立调试会话（start/stop/list/status）。 | `action*:string`, `path:string`, `task_id:string`, `script_id:string`, `wait_ms:integer` |
| `debug_breakpoints` | 查看或修改调试断点（进程级共享）。 | `action*:string`, `path:string`, `line:integer`, `lines:array` |
| `debug_control` | 控制调试会话（continue/next/step_in/step_out/pause）。 | `task_id:string`, `script_id:string`, `command*:string`, `thread_id:integer` |
| `debug_state` | 查询调试会话（session/threads/stack/variables/evaluate）。 | `task_id*:string`, `script_id:string`, `kind:string`, `thread_id:integer`, `frame_id:integer`, `expression:string` |

## 运行时与任务

| 工具 | 说明 | 参数 |
|---|---|---|
| `runtime_list_tasks` | 列出脚本运行时任务，可按状态过滤。 | `state:string`, `limit:integer` |
| `runtime_list_processes` | 列出本应用相关进程（pid/角色/槽位等）。 | — |
| `runtime_get_memory` | 读取各进程 PSS/堆/线程/文件描述符及系统内存摘要。 | — |
| `runtime_cancel` | 停止/取消一个脚本任务（排队直接取消，运行中三级停止）。 | `script_id*:string` |
| `runtime_get_resources` | 按任务查询资源（运行 current；结束 before/after）。 | `task_id*:string` |
| `runtime_get_diagnostics` | 运行时诊断快照（槽位/任务/队列 + 进程内存）。 | — |

## 事件与触发器

| 工具 | 说明 | 参数 |
|---|---|---|
| `events_recent` | 读取最近事件（屏幕/充电/网络/通知/前台应用/触发器）。 | `limit:integer`, `type:string` |
| `events_wait` | 等待下一个事件（阻塞到超时）。 | `type:string`, `timeout_ms:integer`, `since_seq:integer` |
| `events_emit` | 手动发一个事件（调试/自测）。 | `type*:string`, `data:object` |
| `events_status` | 事件与触发器状态（通知监听授权、启用触发器数量）。 | — |
| `trigger_list` | 列出定时/事件触发器。 | — |
| `trigger_add` | 新增或更新触发器（interval/daily/event）。 | `script*:string`, `type*:string`, `value*:string`, `id:string`, `enabled:boolean`, `event_filter:string` |
| `trigger_remove` | 删除触发器。 | `id*:string` |
| `trigger_clear` | 清空所有触发器。 | — |
| `trigger_run` | 立即执行一次触发器（不影响下次计划）。 | `id*:string` |

## 虚拟屏 UI 调试

| 工具 | 说明 | 参数 |
|---|---|---|
| `vdisplay_run` | 运行/重启 .ui.py 界面脚本（mode=float/virtual）。 | `path*:string`, `debug:boolean`, `mode:string`, `width:integer`, `height:integer`, `dpi:integer` |
| `vdisplay_stop` | 停止当前 UI 调试会话并关闭窗口/预览。 | — |
| `vdisplay_status` | 查看 UI 调试会话状态。 | — |
| `vdisplay_tree` | dump 虚拟屏 wumin.ui View 树 JSON。 | `maxDepth:integer` |
| `vdisplay_click` | 对虚拟屏控件执行 performClick（path/text:/id:）。 | `target*:string` |
| `vdisplay_capture` | 抓取当前 UI 画面保存 PNG，返回路径。 | — |
| `vdisplay_action` | 执行一条虚拟屏调试命令（tree/tap/settext/resize/back 等）。 | `command*:string` |

## 设备特权通道（Shizuku）

| 工具 | 说明 | 参数 |
|---|---|---|
| `shizuku_status` | 查看 Shizuku 安装/运行/授权/版本/uid 状态。 | — |
| `shizuku_exec` | 以 Shizuku shell/root 身份执行命令（pm grant、settings、am、screencap 等）。 | `command*:string`, `timeout_ms:integer` |
| `logcat_tail` | 通过 Shizuku 读取 logcat 末尾或 crash buffer（crash_only）。 | `lines:integer`, `filter:string`, `crash_only:boolean`, `timeout_ms:integer` |

> `app_state` 的 `mcp.audit` 返回最近 20 条 `app_action` / `shizuku_exec` / `logcat_tail` / `media_projection_*` 等审计记录，
> 也可用 `logs_read tag="McpAudit"` 读取 App 日志中的同一批记录。
