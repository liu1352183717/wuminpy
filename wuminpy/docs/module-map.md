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
- `wumin_ui`: common UI script helpers.
- `wumin_auto`: template-safe accessibility operation API.
- `wumin_auto_inspector`: host-only inspector API.
- `wumin_ai`: host-only AI package.

### `:python-bridge`

Shared Java bridge API used by host app, script processes, UI scripts, and
standalone template.

Key classes:

- `PythonRunner`
- `PythonUIActivity`
- `PythonSubclassFactory`
- `FixedMethodMatcher`
- `DexLoader`
- `PythonUI2ControlRegistry` + `BuiltinUi2Controls` (shared built-in control creation for UI2 renderer and batch builder)

### `:runtime-shared`

Shared infrastructure used by host and template-safe modules: context,
threading, logging, `ServiceRegistry` (register/get/unregister), and
`NotificationFacade` (notification channel + builder compatibility).

### `:host-config`

Host-only app configuration and theme resources. It owns `AppConfig`, host
permission/network helper utilities, and `Theme.Wuminpy` resources used by host
UI modules. The standalone template must not depend on this module.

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

## Boundary Rule

The host app may depend on all feature modules. The standalone template may
depend only on template-safe runtime modules. Python packages follow the same
policy through `bridge_packages.json`.
