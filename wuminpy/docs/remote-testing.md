# WuminPy Remote Testing

Debug 版 WuminPy 启动后会自动在手机本地 `127.0.0.1:8080` 开启现有
`VSCodeDebugServer` 的 ADB 模式。电脑端可通过 ADB 端口转发直接调用 App 的测试入口。

## 前置条件

1. 手机通过 USB 连接电脑，并已授权 ADB。
2. 安装 Debug APK：

   ```powershell
   .\gradlew.bat :app:assembleDebug
   adb install -r app\build\outputs\apk\debug\app-debug.apk
   ```

3. 启动一次 App，让 `MainActivity` 注册远程命令监听器并开启 8080。

## 常用命令

```powershell
python tools\wuminpy_remote.py --launch-app ping
python tools\wuminpy_remote.py list
python tools\wuminpy_remote.py list-examples
python tools\wuminpy_remote.py device
python tools\wuminpy_remote.py push .\demo.py demo.py
python tools\wuminpy_remote.py run demo.py
python tools\wuminpy_remote.py logs --lines 100
python tools\wuminpy_remote.py ui-tree
python tools\wuminpy_remote.py click 540 1200
python tools\wuminpy_remote.py swipe 500 1600 500 800 500
python tools\wuminpy_remote.py back
python tools\wuminpy_remote.py running
python tools\wuminpy_remote.py stop <script_id>
python tools\wuminpy_remote.py stop-all
python tools\wuminpy_test_runner.py examples
```

`push` 的远程路径以 App 的脚本目录为根目录，例如 `demo.py` 对应
`/sdcard/pyscripts/demo.py`。

如果 Android 16 上推送文件返回 `EPERM`，可先授予存储权限：

```powershell
adb shell pm grant com.wumin.wuminpy android.permission.READ_EXTERNAL_STORAGE
adb shell pm grant com.wumin.wuminpy android.permission.WRITE_EXTERNAL_STORAGE
```

`ui-tree`、`click`、`swipe`、`back` 依赖无障碍服务。测试时可先通过 ADB 启用：

```powershell
adb shell settings put secure enabled_accessibility_services com.wumin.wuminpy/com.wumin.auto.PythonAccessibilityService
adb shell settings put secure accessibility_enabled 1
```

## 协议

通用调用使用 `invoke` action：

```json
{
  "action": "invoke",
  "request_id": "client-request-id",
  "params": {
    "command": "ping"
  }
}
```

响应：

```json
{
  "type": "invoke_result",
  "request_id": "client-request-id",
  "ok": true,
  "data": {}
}
```

当前支持的命令：

- `ping`
- `list_scripts`
- `script_logs`
- `device_info`
- `run_script`
- `debug_script`
- `push_file`
- `dump_ui_tree`
- `gesture_click`
- `gesture_swipe`
- `gesture_back`
- `request_screen`
- `stop_screen`
- `start_terminal`
- `stop_terminal`
