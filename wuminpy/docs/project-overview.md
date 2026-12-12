# Project Overview

WuminPy is an Android project for running Python scripts inside the host app
and building standalone APKs from those scripts.

## Goals

- Run normal Python scripts in Android service processes.
- Run `.ui.py` scripts in a dedicated Python UI activity.
- Package user scripts, selected Python packages, selected permissions, and
  optional plugins into a standalone APK.
- Keep the host app full-featured while keeping generated APKs free of host-only
  AI and debug tooling.

## Key Directories

| Path | Purpose |
| --- | --- |
| `app/` | Main host app, script list, editor entry, APK builder UI, plugin UI, and asset policy files. |
| `python/` | CPython runtime assets, native bridge ownership, script services, and Python packages. |
| `python-bridge/` | Java/Python bridge classes shared by host and standalone template. |
| `standalone-template/` | Single standalone APK template and packaged script runtime. |
| `apk-builder-core/` | Dependency scanning, package policy, template inflation, manifest editing, and signing. |
| `runtime-shared/` | Shared Android infrastructure such as context, service registry, thread pools, and logging. |
| `core-api/` | Host-only navigation contracts. |
| `host-config/` | Host-only app config, permission/network helpers, and shared host theme resources. |
| `ai-api/` | Host-only AI contracts. |
| `ai/` | Host-only AI agent, floating window, and AI bridge. |
| `auto/` | Template-safe accessibility operation runtime and service. |
| `auto-inspector/` | Host-only accessibility floating node inspector/debug UI. |
| `plugin-api/` | Plugin DTO and host-service contracts. |
| `plugin-sdk/` | Plugin AIDL and SDK protocol. |
| `plugin-runtime/` | Plugin discovery, activation, RPC, and bundled plugin runtime. |
| `codeeditor/` | Editor, logs, and language-service related UI. |
| `merminal/` | Terminal UI and native terminal support. |
| `git/` | Git integration. |
| `debug/` | VS Code/debug server utilities. |

## Runtime Flow

Normal script:

```text
MainActivity/Fragment
  -> ScriptManager.runScript()
  -> PythonNavigationImpl.startPythonScriptService()
  -> ScriptProcessPool
  -> PythonScriptService
  -> PythonRunner.runFileNative()
  -> native CPython
  -> wumin/build_script.py wraps and runs the user script
```

UI script:

```text
ScriptManager.runScript()
  -> detect .ui.py
  -> PythonNavigationImpl.startPythonUIActivity()
  -> PythonUIActivity
  -> PythonRunner.runFileNative(context = Activity)
  -> Python script gets Activity through wumin.context / wumin_ui
```

Standalone packaging:

```text
BuildApkActivity
  -> ApkBuilder.scanDependencies()
  -> user selects Python packages, permissions, and plugins
  -> ApkBuilder.build()
  -> TemplateInflater.inflate()
  -> ApkSigner.sign()
  -> output generated APK
```

## Template Policy

The project uses one standalone template APK. The template includes
template-safe Java runtimes such as Python bridge, plugin bridge, and
accessibility operation runtime. Python package copying remains dynamic.

Host-only code must not enter the template:

- `ai`, `ai-api`, and `wumin_ai`
- `auto-inspector`, `wumin_auto_inspector`, and legacy `wumin_auto.inspector`
- `core`, `core-api`, `host-config`, and host editor/debug/settings screens

## Build Relationship

The root Gradle build refreshes `app/src/main/assets/template.apk` from
`:standalone-template:assembleDebug` before the main app asset merge. Android
Studio Run for the host app therefore uses the current template APK.

Boundary checks:

```powershell
.\gradlew.bat checkRuntimeModularization
```
