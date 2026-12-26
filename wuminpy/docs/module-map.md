# Module Map

## Application Shell

### `:app`

Main host app. Owns the launcher, script/project browser, editor entry,
builder UI, plugin UI, settings, host manifest, and host assets.

Composition root: `FeatureBootstrap.init()` delegates to `AppServiceInstaller`,
which installs navigation / runtime / plugin services in a fixed order.
Other registries: `DrawerSwitchAction` table (drawer switches), `BuildApkTask`
(background task template) and `PrefsStore`-backed settings readers. The MCP
tool registry (`AgentToolRegistry`) lives in `:automation` (`tool/`), not in `:app`.

Important assets:

- `app/src/main/assets/bridge_packages.json`
- `app/src/main/assets/template.apk`

宿主独有的虚拟屏 Python UI 调试在 `com.wumin.virtualui.*`（`app` 模块，不进模板）：
`VirtualUiBackend` 抽象虚拟屏来源（当前只有应用内 `DisplayManagerBackend`，ADB/Shizuku 以后
实现同一接口并 `VirtualUiBackends.register`）；`VirtualUiSession` 组合 VirtualDisplay +
Presentation + `VirtualUiWindow`（给 `wumin.ui` 的 ContextThemeWrapper 门面）+ 系统悬浮预览 +
`:ui_virtual` 进程的 `VirtualUiDebugService`/调试 socket（127.0.0.1:17891）。跨模块入口是
core-api 的 `VirtualUiDebug`（编辑器、MCP 工具 `vdisplay_*` 共用）。
交互主入口另有一个**悬浮 Activity 宿主**：`:ui_script` 进程的 `FloatingUiDebugService` +
`FloatingUiHost` + `FloatingPythonUiActivity`（继承 `PythonUIActivity`、清单套对话框主题
`Theme.Wuminpy.FloatingUi`）——真 Activity token，原生弹窗/输入法可用，可拖动/缩放；与虚拟屏
共用调试 socket/`UiDebugTarget`/MCP 工具（vdisplay_run 的 mode=float|virtual）。详见
[虚拟屏调试](virtual-ui-debug.md)。

### `:standalone-template`

Single generated-APK template. It owns packaged script startup, template
activities, crash UI, manifest shell, default resources, and template native
library inputs.

It depends on template-safe runtime modules only:

- `:python-bridge`
- `:runtime-shared`
- `:plugin-api`
- `:plugin-sdk`
- `:plugin-runtime`
- `:automation`

It must not depend on `:core`, `:ai`, `:ai-api`, or `:terminal` (template already ships its own terminal support).
It also must not depend on host-only configuration modules such as `:core-api` or `:host-config`.

Known exception: automation implementation uses the python host runtime (Python UI activities, script process
pool, inline sessions), so the template build transitively includes `:python` classes and its manifest. The
template manifest therefore declares `tools:replace="android:theme"` on the two `PythonUIActivity` entries to
keep its own theme, and hosts the single canonical `PythonPluginBridge` from `:python` instead of a copy.

## Python Runtime

### `:python`

Owns CPython assets, native bridge build, host script services, host AI agent
service, and Python source packages under `python/src/main/assets/python`.

Key packages:

- `wumin`: common bridge/context helpers.
- `wumin.ui`: common UI script helpers.
- `wumin.float`: 系统悬浮窗宿主（TYPE_APPLICATION_OVERLAY）；只托管用户写的 wumin.ui Widget，不加内置 chrome。
- `wumin.auto`: template-safe accessibility operation API.
- `wumin.auto_inspector`: host-only inspector API.
- `wumin.ai`: host-only AI package.

Python 命名空间（2026-12-23 全量迁移）：所有顶层 `wumin_*` 包已并入 `wumin/` 下——
`wumin.ui`（原 wumin_ui）、`wumin.util`（原 wumin_std，含 adapt/images）、`wumin.auto`（原
wumin_auto，另含 wumin.auto.inspector 的 host-only 守卫）、`wumin.auto_inspector`（原
wumin_auto_inspector）、`wumin.ai`、`wumin.agent`、`wumin.plugin`、`wumin.components`、
`wumin.vision`、`wumin.ml`、`wumin.ocr`、`wumin.cv`。底层 bridge 仍保留在
`wumin.bridge`/`wumin.proxy`/`wumin.jtypes`/`wumin.javaerror`（Cython，`libwuminpy.so`）。
没有保留旧顶层包名的 shim；`EnvironmentBootstrapper.FRAMEWORK_PACKAGES` 只同步 `wumin`，
`bridge_packages.json` 的 key 改成点号名（`wumin.ui` 等）。

### `:python-bridge`

Shared Java bridge API used by host app, script processes, UI scripts, and
standalone template.

Key classes:

- `PythonRunner`
- `PythonUIActivity`
- `PythonSubclassFactory`
- `FixedMethodMatcher`
- `DexLoader`
- `UiBatchBuilder` / UI2 renderer removed; unified UI now uses `com.wumin.ui.PythonUIActivity` + Python `wumin.ui` (View wrappers + XML router)

### `:runtime-shared`

Shared infrastructure used by host and template-safe modules: context,
threading, logging, `ServiceRegistry` (register/get/unregister), and
`NotificationFacade` (notification channel + builder compatibility).

### `:host-config`

Host-only app configuration and theme resources. It owns `AppConfig`, host
permission/network helper utilities, and `Theme.Wuminpy` resources used by host
UI modules. The standalone template must not depend on this module.

### `:ui-kit`

Base UI kit shared by host pages: theme runtime (`ThemeRuntime`),
`ThemedContext`, accent/background presets, and `BaseHostActivity` (the
required superclass for new page activities). It only depends on
`:host-config`; feature modules may depend on it (it is on the allowed API
surface for the business-layer boundary).

## Packaging

### `:apk-builder-core`

Standalone APK build logic:

- script import scanning
- `# @require:` parsing
- bridge package policy
- Python package dependency resolution
- template inflation
- binary manifest editing
- APK signing
- `ApkBuildOptions.builder()` for immutable build parameters

## Feature and Contract Modules

| Module | Purpose |
| --- | --- |
| `:core-api` | Host navigation contracts for Python, terminal, and coder features. |
| `:host-config` | Host-only app settings, permission/network utilities, and shared host theme resources. |
| `:ai-api` | Host-only AI contracts/events/navigation. |
| `:ai` | Host-only AI UI, agent bridge, and runtime. |
| `:ai-core` | Host-only AI runtime core: streaming hub, token budget, model routing, context management. Required by `:ai`. |
| `:python-api` | Python runtime contracts (`PythonExec`, `PythonHost`). Feature modules depend on this instead of `:python`. |
| `:automation` | Accessibility platform and automation runtime (service, bridges, event center, gesture, screen capture, recording, IPC, node inspector) plus the merged agent tool registry (`tool/`) and scheduled triggers (`scheduler/`). Consumers use `AccessibilityBridge` via `ServiceRegistry`; inspector is `com.wumin.automation.InspectorManager`; triggers use `com.wumin.automation.scheduler.TriggerScheduler`. |
| `:terminal` | Shared terminal implementation (remote protocol, TCP bridge interface, ABI detection) used by `:merminal` and `:automation`. |
| `:plugin-api` | Plugin DTOs and host-service contracts. |
| `:plugin-sdk` | Plugin AIDL/SDK protocol. |
| `:plugin-runtime` | Plugin loading, activation, RPC, and bundled plugin support. |
| `:codeeditor` | Editor and log UI. |
| `:merminal` | Terminal UI and native terminal support. |
| `:git` | Git integration. |
| `:debug` | Debug server utilities. |
| `:shizuku` | Shizuku bridge: permission state, UserService shell execution and interactive shells for the built-in terminal. |

## Boundary Rule

The host app may depend on all feature modules. The standalone template may
depend only on template-safe runtime modules. Python packages follow the same
policy through `bridge_packages.json`.
