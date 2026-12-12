# wuminpy MCP 工具全表（自动生成）

带 `*` 的参数必填。接入方式见 [mcp.md](mcp.md)，共 **48** 个工具。

## 设备、应用与日志

| 工具 | 说明 | 参数 |
|---|---|---|
| `app_launch` | 按包名拉起应用。 | `package*:string` |
| `app_status` | 查看 App 与设备状态：前台包名、无障碍是否可用、系统版本、屏幕尺寸、版本号。 | — |
| `logs_clear` | 清空 App 日志（crash 日志默认保留）。 | `kind:string` |
| `logs_read` | 读取 App 日志，可按分类/时间/关键字筛选。 | `kind:string`, `n:integer`, `since_ms:integer`, `tag:string`, `error_only:boolean` |
| `mcp_server` | MCP 服务信息与控制：查看地址/局域网开关。 | `action:string` |
| `plugin_toggle` | 启用/停用插件。 | `id*:string`, `activate:boolean` |
| `plugins_list` | 列出插件与状态。 | — |

## 界面自动化（无障碍）

| 工具 | 说明 | 参数 |
|---|---|---|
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

## 屏幕、OCR 与视觉

| 工具 | 说明 | 参数 |
|---|---|---|
| `ocr_image` | OCR 识别图片文字（dbnet 检测 + crnn 识别，纯 Python）。 | `image*:string`, `det_thresh:number`, `min_score:number`, `text_only:boolean`, `upright:boolean` |
| `ocr_screen` | 截屏并 OCR 识别屏幕文字。 | `min_score:number` |
| `screen_capture` | 截屏。支持裁剪区域与缩放，as_image=true 直接返回图像内容。 | `name:string`, `region:string`, `scale:number`, `as_image:boolean` |
| `vision_detect` | 用 ONNX 模型检测图片中的目标（自动读模型输入尺寸/类别名）。 | `image*:string`, `model:string`, `conf:number`, `iou:number`, `size:integer`, `labels:array`, `annotate:boolean`, `annotate_path:string`, `class_aware:boolean` |

## Python 与命令执行

| 工具 | 说明 | 参数 |
|---|---|---|
| `job_cancel` | 取消任务。 | `id*:string` |
| `job_list` | 列出所有任务。 | — |
| `job_start` | 启动后台任务（长命令、安装等），立即返回 jobId。 | `cmd*:string`, `name:string`, `timeout_ms:integer` |
| `job_status` | 查询任务状态与输出。 | `id*:string`, `tail:integer` |
| `python_eval` | 直接执行一段 Python 代码并返回输出（同步，限时）。 | `code*:string`, `timeout_ms:integer` |
| `python_run` | 运行手机目录下的 Python 脚本（异步，返回 scriptId）。 | `path*:string`, `debug:boolean` |
| `shell_exec` | 执行一条命令（一次性 shell，环境变量齐全，自动去掉启动横幅）。长命令用 async。 | `cmd*:string`, `cwd:string`, `env:object`, `timeout_ms:integer`, `async:boolean`, `clean:boolean` |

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
| `ml_eval` | 在数据集上评估模型准确率 | `model*:string`, `data_dir*:string` |
| `ml_predict` | 用小模型预测单张图片 | `model*:string`, `image*:string` |
| `ml_train` | 训练手机端小型图像分类模型（numpy，无需 torch） | `data_dir*:string`, `epochs:integer`, `lr:number`, `hidden:integer`, `out:string` |
| `models_list` | 列出可用的 ONNX 模型（含输入尺寸、类别数与 sidecar 标签）。 | `dir:string` |

## 持久终端

| 工具 | 说明 | 参数 |
|---|---|---|
| `term_close` | 关闭终端会话。 | `session*:string` |
| `term_list` | 列出终端会话。 | — |
| `term_read` | 读取会话新增输出（可等待）。 | `session*:string`, `wait_ms:integer`, `max_chars:integer` |
| `term_start` | 开一个持久终端会话（cd/export 会保留）。 | `cwd:string` |
| `term_write` | 向会话写入命令或文本。 | `session*:string`, `input*:string`, `newline:boolean` |

## 网络请求

| 工具 | 说明 | 参数 |
|---|---|---|
| `http_fetch` | 发起 HTTP 请求并返回文本（限时限量）。 | `url*:string`, `method:string`, `body:string`, `headers:object`, `timeout_ms:integer`, `max_bytes:integer` |

## 调试

| 工具 | 说明 | 参数 |
|---|---|---|
| `debug_info` | 调试信息：进程、内存、目录、Python 环境、组件数量。 | — |
| `demo_echo` | 示例工具 | `text:string` |
