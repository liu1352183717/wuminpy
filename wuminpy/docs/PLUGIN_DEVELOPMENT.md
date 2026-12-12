# WuminPy 插件开发文档

## 目录

1. [架构概览](#1-架构概览)
2. [三种插件形态](#2-三种插件形态)
3. [快速开始](#3-快速开始)
4. [插件清单 (plugin.json)](#4-插件清单-pluginjson)
5. [Android APK 插件](#5-android-apk-插件)
6. [Python 脚本插件](#6-python-脚本插件)
7. [RPC 通信](#7-rpc-通信)
8. [事件总线](#8-事件总线)
9. [宿主服务调用](#9-宿主服务调用)
10. [协议版本握手](#10-协议版本握手)
11. [最佳实践](#11-最佳实践)
12. [调试与排错](#12-调试与排错)

---

## 1. 架构概览

```
┌─────────────────────────────────────────────────────────┐
│                      宿主 App                           │
│  ┌──────────────┐  ┌──────────────┐  ┌──────────────┐  │
│  │ PluginManager │  │ ServiceRegistry│  │    UI (Frag)  │  │
│  │ 发现/激活/RPC  │  │ IPluginManager │  │  插件列表/测试 │  │
│  └──────┬───────┘  └──────────────┘  └──────────────┘  │
│         │                                               │
│    ┌────┴──────────────────────────┐                   │
│    │     IPluginHost (AIDL)        │                   │
│    │  onActivate / onDeactivate    │                   │
│    │  call(method, params)         │                   │
│    │  onEvent(type, data)          │                   │
│    └────┬──────────────┬───────────┘                   │
└─────────┼──────────────┼───────────────────────────────┘
          │              │
    ┌─────┴─────┐  ┌─────┴─────────┐
    │ apk_local │  │  apk_native   │    python (ScriptManager)
    │ 进程内直调 │  │ AIDL 独立进程  │    独立进程 AIDL
    └───────────┘  └───────────────┘
```

**核心接口**：所有插件实现统一的 `IPluginHost`，宿主通过 AIDL 或进程内调用与之通信。

**通信方式**：双向 RPC + 事件广播。插件可调用宿主服务，也可互相调用。

---

## 2. 三种插件形态

| 类型 | 部署方式 | 通信 | 进程 | 适用场景 |
|---|---|---|---|---|
| **apk_local** | APK 文件导入 | 进程内直调 | 与宿主同进程 | 轻量工具、UI 扩展 |
| **apk_native** | 独立安装 APK | AIDL IPC | 独立进程 | 需要独立权限、后台运行 |
| **python** | .py 脚本 | AIDL IPC | 进程池 | 快速脚本、自动化 |

### 选择指南

```
需要独立权限（如通知监听）？ → apk_native
需要后台保活？            → apk_native
只是提供几个 RPC 方法？    → apk_local 或 python
快速原型/自动化脚本？      → python
```

---

## 3. 快速开始

### 3.1 本地 APK 插件（最简模板）

参考 `plugins/local-apk-hello/`。

**项目结构**：
```
my-plugin/
├── build.gradle.kts
├── src/main/
│   ├── AndroidManifest.xml     ← 最小声明
│   ├── assets/
│   │   └── plugin.json         ← 插件元数据
│   └── java/.../MyPlugin.java  ← 实现 IPluginHost
```

**build.gradle.kts**：
```kotlin
plugins {
    alias(libs.plugins.android.application)
}
android {
    namespace = "com.example.myplugin"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.example.myplugin"
        minSdk = 26; versionCode = 1; versionName = "1.0.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
}
dependencies {
    compileOnly(project(":plugin-sdk"))  // 本地插件用 compileOnly
}
```

**AndroidManifest.xml**：
```xml
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <!-- 本地插件无需声明 Service -->
</manifest>
```

**MyPlugin.java 最小实现**：
```java
public class MyPlugin implements IPluginHost {

    private IPluginCallback mHostCallback;
    private boolean mActivated;

    private final PluginMethodDispatcher dispatcher = new PluginMethodDispatcher()
            .on("ping", params -> {
                Bundle r = new Bundle();
                r.putString("pong", params.getString("msg", ""));
                r.putInt("protocol_version", PluginConstants.PROTOCOL_VERSION);
                return r;
            })
            .on("echo", params -> {
                Bundle r = new Bundle();
                r.putString("echo", params.getString("msg", ""));
                r.putString("from", "MyPlugin");
                r.putInt("protocol_version", PluginConstants.PROTOCOL_VERSION);
                return r;
            });

    public void setHostCallback(IPluginCallback callback) {
        mHostCallback = callback;
    }

    @Override
    public void onActivate(Bundle config) {
        mActivated = true;
        int hostVersion = config.getInt(PluginConstants.KEY_PROTOCOL_VERSION, -1);
        android.util.Log.i("MyPlugin", "已激活 protocol=" + hostVersion);

        if (mHostCallback == null) {
            android.os.IBinder b = config.getBinder(PluginConstants.KEY_HOST_CALLBACK);
            if (b != null) mHostCallback = IPluginCallback.Stub.asInterface(b);
        }
        mHostCallback.onStatusChanged(PluginConstants.STATUS_ACTIVATED, "就绪");
    }

    @Override
    public void onDeactivate() {
        mActivated = false;
        mHostCallback = null;
    }

    @Override
    public Bundle call(String method, Bundle params) {
        try {
            return dispatcher.dispatch(method, params);
        } catch (PluginMethodDispatcher.MethodNotFoundException e) {
            Bundle r = new Bundle();
            r.putString("error", "Unknown method: " + method);
            return r;
        }
    }

    @Override
    public void onEvent(String eventType, Bundle data) {
        if ("demo.ping".equals(eventType)) {
            Bundle pong = new Bundle();
            pong.putString("reply", "pong from MyPlugin");
            try { mHostCallback.sendEvent("demo.pong", pong); }
            catch (Exception ignored) {}
        }
    }

    @Override
    public PluginInfo getPluginInfo() {
        PluginInfo info = new PluginInfo();
        info.pluginId = "com.example.myplugin";
        info.pluginName = "My Plugin";
        info.versionName = "1.0.0";
        info.versionCode = 1;
        info.pluginType = PluginConstants.TYPE_APK_LOCAL;
        info.serviceClassName = MyPlugin.class.getName();
        return info;
    }

    @Override
    public android.os.IBinder asBinder() {
        throw new UnsupportedOperationException(
                "Local plugin does not support Binder");
    }
}
```

### 3.2 独立安装 APK 插件

参考 `plugins/clipboard-native/` 或 `plugins/network-tool/`。

**区别**：
- 继承 `AbstractPluginService` 而非直接实现 `IPluginHost`
- `build.gradle.kts` 中用 `implementation(project(":plugin-sdk"))`（**不是** `compileOnly`）
- `AndroidManifest.xml` 声明带 intent-filter 的 Service + meta-data
- 可声明独立权限

> ⚠️ **重要：OEM ROM 自启动限制**
>
> 部分国产 ROM（ColorOS/OxygenOS/OnePlus、MIUI/HyperOS）会阻止未启动过的应用
> 被 `bindService`。宿主会在绑定失败时自动启动插件的 `WakeActivity` 来绕过此限制。
>
> **每个独立 APK 插件必须包含一个透明 WakeActivity**，模板如下：

**完整 AndroidManifest.xml**：
```xml
<manifest xmlns:android="http://schemas.android.com/apk/res/android">

    <uses-permission android:name="android.permission.INTERNET" />  <!-- 按需 -->

    <application android:usesCleartextTraffic="true">  <!-- HTTP 请求需要 -->

        <!-- ⚠️ 必须：透明 WakeActivity，绕过 OEM 自启动管控 -->
        <activity
            android:name=".WakeActivity"
            android:exported="true"
            android:theme="@android:style/Theme.Translucent.NoTitleBar"
            android:excludeFromRecents="true"
            android:taskAffinity=""
            android:launchMode="singleInstance" />

        <service android:name=".MyPluginService" android:exported="true">
            <intent-filter>
                <action android:name="com.wumin.plugin.ACTION_PLUGIN" />
            </intent-filter>
            <meta-data android:name="com.wumin.plugin.PLUGIN_ID"
                       android:value="com.example.myplugin" />
            <meta-data android:name="com.wumin.plugin.PLUGIN_TYPE"
                       android:value="apk_native" />
            <meta-data android:name="com.wumin.plugin.PLUGIN_VERSION"
                       android:value="1" />
            <meta-data android:name="com.wumin.plugin.PLUGIN_NAME"
                       android:value="My Plugin" />
            <meta-data android:name="com.wumin.plugin.PLUGIN_DESC"
                       android:value="Plugin description" />
            <meta-data android:name="com.wumin.plugin.PLUGIN_AUTHOR"
                       android:value="Author" />
            <meta-data android:name="com.wumin.plugin.PLUGIN_ENTRY"
                       android:value="com.example.myplugin.MyPluginService" />
        </service>
    </application>
</manifest>
```

**WakeActivity.java**（必须，直接复制）：
```java
package com.example.myplugin;  // 改为你的包名

import android.app.Activity;
import android.os.Bundle;

/** 透明唤醒 Activity — 绕过 OEM 自启动管控。启动后立即 finish，用户无感知。 */
public class WakeActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        finish();
    }
}
```

> **原理**：宿主 `bindService` 失败后 → 启动 `WakeActivity` → OEM 认为该应用"已被用户打开" →
> 加入白名单 → `bindService` 重试成功。整个过程 < 500ms，Activity 透明且瞬间消失。

**MyPluginService.java**：
```java
public class MyPluginService extends AbstractPluginService {

    private final PluginMethodDispatcher dispatcher = new PluginMethodDispatcher()
            .on("ping", params -> { /* ... */ })
            .on("echo", params -> { /* ... */ });

    @Override
    protected void onActivate(Bundle config) {
        int hostVersion = config.getInt(PluginConstants.KEY_PROTOCOL_VERSION, -1);
        Log.i("MyPlugin", "已激活 protocol=" + hostVersion);
        notifyStatus(PluginConstants.STATUS_ACTIVATED, "就绪");
        // send events, start heartbeat...
    }

    @Override
    protected void onDeactivate() { /* 清理 */ }

    @Override
    protected Bundle onCall(String method, Bundle params) {
        try { return dispatcher.dispatch(method, params); }
        catch (PluginMethodDispatcher.MethodNotFoundException e) {
            return errorBundle("Unknown method: " + method);
        }
    }

    @Override
    protected PluginInfo onGetPluginInfo() {
        PluginInfo info = new PluginInfo();
        info.pluginId = "com.example.myplugin";
        // ...
        return info;
    }
}
```

### 3.3 Python 脚本插件

参考 `python/src/main/assets/example/04_plugins/33_plugin_template.py`。

```python
from wumin_plugin import (
    on_activate, on_deactivate, on_event, export, on_tick,
    send_event, call_plugin, load_plugin,
    request_host_service, update_status, wait_forever,
    PluginBridge,
)

@on_activate
def start(config):
    update_status(2, "运行中")
    send_event("myplugin.ready", {"msg": "已就绪"})

@export
def ping(msg="ping"):
    return {"pong": msg}

@export
def add(a=0, b=0):
    return {"result": a + b}

@on_event
def handle_event(event_type, data):
    if event_type == "demo.ping":
        send_event("demo.pong", {"reply": "pong"})

wait_forever()
```

---

## 4. 插件清单 (plugin.json)

本地 APK 和 Python 插件通过 `plugin.json` 声明元数据：

```json
{
    "pluginId": "com.example.myplugin",
    "pluginName": "My Plugin",
    "versionName": "1.0.0",
    "versionCode": 1,
    "description": "插件描述",
    "author": "作者",
    "pluginType": "apk_local",
    "serviceClassName": "com.example.myplugin.MyPlugin",
    "entryPoint": "main.py",
    "permissions": ["broadcast_event", "rpc_call", "host_service"],
    "dependencies": ["com.example.other_plugin"]
}
```

| 字段 | 必填 | 说明 |
|---|---|---|
| `pluginId` | ✅ | 全局唯一标识，反向域名格式 |
| `pluginType` | ✅ | `apk_local` / `apk_native` / `python` |
| `pluginName` | ✅ | 显示名称 |
| `versionCode` | ✅ | 整数版本号 |
| `serviceClassName` | ✅(APK) | 主类全限定名 |
| `entryPoint` | ✅(Python) | 入口文件名 |
| `permissions` | 可选 | 权限声明数组（宿主可据此校验） |
| `dependencies` | 可选 | 依赖的其他插件 ID |

> **注意**：独立安装的 APK 插件 (`apk_native`) 不需要 `plugin.json`，元数据在 `AndroidManifest.xml` 的 `<meta-data>` 中声明。

---

## 5. Android APK 插件

### 5.1 PluginMethodDispatcher

替代 `switch/case` 的函数式方法分发器：

```java
private final PluginMethodDispatcher dispatcher = new PluginMethodDispatcher()
        .on("echo", params -> {
            Bundle r = new Bundle();
            r.putString("echo", params.getString("msg", ""));
            return r;
        })
        .on("add", params -> {
            Bundle r = new Bundle();
            r.putInt("result", params.getInt("a", 0) + params.getInt("b", 0));
            return r;
        })
        .on("slow_method", params -> {
            // 耗时操作 — 调用方可用超时参数
            Thread.sleep(3000);
            return ok();
        });

// 分发时区分"方法未找到"和"执行异常"
@Override
protected Bundle onCall(String method, Bundle params) {
    try {
        return dispatcher.dispatch(method, params);
    } catch (PluginMethodDispatcher.MethodNotFoundException e) {
        // 方法未注册
        return errorBundle("Unknown method: " + method);
    }
    // 如果 dispatch 内部 handler 抛异常，自动包装为 {"error": "xxx failed: ..."}
}
```

### 5.2 向宿主发事件

```java
// 在 onActivate 或任何方法中
Bundle data = new Bundle();
data.putString("msg", "hello");
data.putInt("count", 42);
sendEvent("myplugin.event", data);
```

### 5.3 调用宿主服务

```java
Bundle result = requestHostService("get_app_version", new Bundle());
String version = result.getString("version");
```

### 5.4 OEM ROM 兼容性（必读）

**问题**：Oppo/OnePlus (ColorOS)、小米 (MIUI/HyperOS) 等国产 ROM 禁止未启动过的应用
被 `bindService`，日志出现 `bindService returned=false` 或 `app is in background`。

**解决**：每个独立 APK 插件必须包含：
1. 一个透明的 `WakeActivity`（模板见 [3.2 节](#32-独立安装-apk-插件)）
2. 在 AndroidManifest 中正确声明

宿主 `PluginLoader` 在 bindService 失败后会依次尝试：
1. 隐式 Intent + `setPackage()` → bindService
2. 显式 ComponentName → bindService
3. 启动 `WakeActivity` 绕 OEM 白名单 → bindService

> 如果插件有 LAUNCHER Activity（如 `installed-apk-hello`），用户手动打开一次即可，无需 WakeActivity。

### 5.5 心跳模式（推荐）

```java
private Handler mHandler;
private int mHeartbeatCount;

private void startHeartbeat() {
    mHandler = new Handler(Looper.getMainLooper());
    mHandler.post(new Runnable() {
        @Override public void run() {
            if (!mActivated) return;
            mHeartbeatCount++;
            if (mHeartbeatCount % 10 == 0) {
                Bundle beat = new Bundle();
                beat.putInt("count", mHeartbeatCount);
                sendEvent("myplugin.heartbeat", beat);
            }
            mHandler.postDelayed(this, 5000);  // 5 秒
        }
    });
}

@Override
protected void onDeactivate() {
    if (mHandler != null) mHandler.removeCallbacksAndMessages(null);
}
```

---

## 6. Python 脚本插件

### 6.1 装饰器一览

| 装饰器 | 触发时机 |
|---|---|
| `@on_activate` | 插件激活，接收 `config` 字典 |
| `@on_deactivate` | 插件停用，做清理 |
| `@export` | 暴露 RPC 方法，参数解包自 `params` 字典 |
| `@on_event` | 收到事件，参数 `(event_type, data)` |
| `@on_tick` | 每秒一次，主线程安全可调 Java API |

### 6.2 调用其他插件

```python
# 方式 1：函数式
result = call_plugin("com.example.sysinfo", "device_info", {})

# 方式 2：带超时（毫秒）
result = call_plugin("com.example.clipboard", "slow_operation",
                     {"delay_ms": 2500}, timeout_ms=1000)
# → {"error": "Call timeout"}

# 方式 3：链式代理
cb = load_plugin("com.example.clipboard")
cb.set_clipboard(text="hello")
info = cb.get_status()
print(info.pid, info.heartbeat_count)
```

### 6.3 事件发送

```python
send_event("myplugin.ready", {"msg": "已就绪"})
```

### 6.4 宿主服务

```python
ver = request_host_service("get_app_version")
print(ver.get("version", "?"))
```

---

## 7. RPC 通信

### 7.1 调用链

```
调用方                         目标插件
──────                        ────────
call_plugin(id, method, params)
  → PluginManager.callPlugin(id, method, params)
    → IPluginHost.call(method, params)    [AIDL 或进程内]
      → PluginMethodDispatcher.dispatch()
        → handler.handle(params)
          → return Bundle
```

### 7.2 超时控制

```java
// Java — 无超时（阻塞直到返回）
Bundle result = pluginManager.callPlugin("id", "method", params);

// Java — 2 秒超时
Bundle result = pluginManager.callPlugin("id", "method", params, 2000);
// 超时返回 {"error": "Call timeout"}
```

```python
# Python — 无超时
result = call_plugin("id", "method", {})

# Python — 1 秒超时
result = call_plugin("id", "method", {}, timeout_ms=1000)
```

### 7.3 错误类型

| 返回值 | 含义 |
|---|---|
| `{"error": "Plugin not active: xxx"}` | 目标插件未激活 |
| `{"error": "Unknown method: xxx"}` | 方法未注册（MethodNotFoundException） |
| `{"error": "xxx failed: ..."}` | handler 执行时抛异常 |
| `{"error": "Call timeout"}` | 超时 |

---

## 8. 事件总线

```
插件 A                  PluginManager               插件 B
─────                  ─────────────               ─────
sendEvent(type, data)
  → mHostCallback.sendEvent()
    → broadcastEvent(type, data)
      → 遍历所有活跃插件
        → 插件 B.onEvent(type, data)
        → 插件 C.onEvent(type, data)
```

**标准事件应答模式**：
```java
// 发送方
sendEvent("demo.ping", bundleOf("msg", "hello"));

// 接收方
@Override
protected void onPluginEvent(String eventType, Bundle data) {
    if ("demo.ping".equals(eventType)) {
        sendEvent("demo.pong", bundleOf("reply", "pong from MyPlugin"));
    }
}
```

**注意**：事件是即发即忘的，无持久化。插件不在线时不会收到。

---

## 9. 宿主服务调用

插件可通过 `requestHostService` 调用宿主注册的服务：

```java
// 插件侧
Bundle result = requestHostService("get_app_version", new Bundle());
```

```java
// 宿主侧注册（在 FeatureBootstrap.init 中）
pluginManager.registerHostServiceProvider("get_app_version",
    (serviceName, params) -> {
        Bundle result = new Bundle();
        result.putString("version", BuildConfig.VERSION_NAME);
        return result;
    });
```

### 内置服务

| 服务名 | 返回 | 说明 |
|---|---|---|
| `get_app_version` | `{"version": "x.y.z"}` | 宿主版本号 |

---

## 10. 协议版本握手

宿主在激活插件时注入协议版本号，插件可据此判断兼容性：

```java
// AbstractPluginService 自动处理（已集成在基类中）
// 如果版本不匹配，onProtocolMismatch(hostVersion, pluginVersion) 被调用

// 手动检查（本地 APK 插件）
@Override
public void onActivate(Bundle config) {
    int hostVersion = config.getInt(PluginConstants.KEY_PROTOCOL_VERSION, -1);
    if (hostVersion != PluginConstants.PROTOCOL_VERSION) {
        // 不兼容，可拒绝激活
        throw new RuntimeException("Protocol mismatch");
    }
}
```

当前协议版本：**`1`**（常量 `PluginConstants.PROTOCOL_VERSION`）

---

## 11. 最佳实践

### 11.1 方法命名

```java
// ✓ 好：snake_case，语义明确
.on("get_clipboard", ...)
.on("set_clipboard", ...)
.on("get_history", ...)
.on("clear_history", ...)

// ✗ 差：驼峰混用，含义不清
.on("getClipboard", ...)
.on("doStuff", ...)
```

### 11.2 标准方法

每个插件建议实现：

| 方法 | 返回值 | 说明 |
|---|---|---|
| `ping` | `{"pong": msg, "protocol_version": 1}` | 探活 |
| `echo` | `{"echo": msg, "from": "PluginName", "protocol_version": 1}` | 回显 |
| `get_info` | `{"pluginId": ..., "version": ..., "protocol_version": 1}` | 元数据 |
| `get_status` | `{"activated": true, "pid": ..., "heartbeat_count": ...}` | 运行状态 |

### 11.3 线程安全

- APK 插件：`PluginMethodDispatcher` 的 handler 在调用线程执行，注意并发
- Python 插件：`@export` 方法在主线程执行，可直接调 Java API
- 心跳/定时任务用 `Handler.postDelayed`（APK）或 `@on_tick`（Python）

### 11.4 依赖声明

如果插件 A 依赖插件 B，在 `plugin.json` 中声明：

```json
{
    "pluginId": "com.example.plugin_a",
    "dependencies": ["com.example.plugin_b"]
}
```

宿主激活 A 前会校验 B 是否存在，不存在则抛异常。

---

## 12. 调试与排错

### 12.1 logcat 过滤

```bash
# 查看所有插件通信
adb logcat -s PluginManager:* PluginLoader:* PluginDiscovery:*

# 查看特定插件
adb logcat -s ClipboardPlugin:* SysInfoPlugin:*

# 查看 Python 桥接
adb logcat -s PythonPluginBridge:* PythonScriptService:*
```

### 12.2 常见问题

| 现象 | 可能原因 | 解决 |
|---|---|---|
| 插件未在列表中显示 | 未重新扫描 | 点"重新扫描"按钮 |
| `bindService returned=false` | OEM ROM 自启动管控 | 确保插件包含 WakeActivity（见 [5.4 节](#54-oem-rom-兼容性必读)) |
| `app is in background uid null` | OEM 阻止未启动应用的 Service | 同上 |
| `WakeActivity failed: Unable to find explicit activity` | 插件缺少 WakeActivity | 按 [3.2 节](#32-独立安装-apk-插件) 模板添加 |
| `ClassNotFoundException: AbstractPluginService` | SDK 类未打包进 APK | `compileOnly` → `implementation(project(":plugin-sdk"))` |
| `Plugin not active` | 插件未激活或进程已退出 | 重新激活 |
| `Call timeout` | RPC 超时 | 增加 `timeout_ms` 或优化插件方法 |
| `Unknown method` | 方法名拼写错误或未注册 | 检查 `PluginMethodDispatcher` 注册 |

### 12.3 宿主内置测试

宿主提供以下测试脚本，可直接运行：

| 脚本 | 测试对象 | 类型 |
|---|---|---|
| `test_sysinfo_plugin.py` | System Info Plugin | 本地 APK |
| `test_clipboard_plugin.py` | Clipboard Tool Plugin | 独立 APK |
| `test_network_plugin.py` | Network Tool Plugin | 独立 APK |
| `call_apk_demo.py` | 全部插件综合探测 | 综合 |

```bash
# 在宿主 App 中打开运行，或：
adb push test_sysinfo_plugin.py /sdcard/pyscripts/
```
