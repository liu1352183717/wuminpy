# Refactor Roadmap

## Current Main App Graph

`app` is the full host application. It may include all developer-facing and
host-only features:

- `python`: Python runtime assets, native bridge integration, and host script
  runner.
- `standalone-template`: the single reusable packaged-app template APK.
- `apk-builder-core`: standalone APK build and packaging policy logic.
- `core-api`: host navigation contracts for Python, editor, terminal, and
  coder features.
- `host-config`: host-only `AppConfig`, permission/network helpers, and
  host UI theme resources.
- `ai` and `ai-api`: host-only AI floating window, agent runtime, chat
  contracts, and task pushing.
- `auto`: template-safe accessibility operation runtime and service.
- `auto-inspector`: host-only accessibility node floating inspector/debug UI.
- `plugin-api`, `plugin-sdk`, and `plugin-runtime`: plugin protocol,
  bridge contracts, discovery, activation, and RPC runtime.
- `merminal`, `codeeditor`, `git`, and `debug`: host development tools.

Shared base:

- `runtime-shared`: `AppContext`, thread pools, and shared logging.
- `runtime-shared`: also owns `ServiceRegistry`, so template-safe runtime
  modules do not need to depend on broad `core`.
- `python-bridge`: JNI/reflective bridge classes shared by host and template.

## Current Standalone Template Graph

There is one standalone template APK. It owns the former packaged script
runtime directly and depends only on template-safe runtime modules:

- `python-bridge`
- `runtime-shared`
- `plugin-api`
- `plugin-sdk`
- `plugin-runtime`
- `auto`

The template intentionally does not depend on:

- `core-api`
- `host-config`
- `ai`
- `ai-api`
- `auto-inspector`
- host editor, terminal, debug, or AI UI modules

This keeps generated APKs on a single template while excluding host-only
features. The template includes accessibility operation support, but not the
floating node inspector UI.

## Python Package Boundary

The Python package split mirrors the Java module boundary:

- `wumin_auto`: template-safe accessibility operation APIs.
- `wumin_auto_inspector`: host-only floating node inspector APIs.
- `wumin_auto.inspector`: legacy host-only import; standalone packaging must
  reject it.
- `wumin_ai`: host-only AI package; standalone packaging must reject it.

`bridge_packages.json` is the source of truth for package scope. The APK
builder resolves static imports and `# @require:` metadata through that policy.
Exact submodule entries win before parent entries, so `wumin_auto.inspector`
cannot be accidentally accepted as `wumin_auto`.

## Packaging Policy

Generated APKs use one fixed Java template and dynamic Python asset selection:

- Normal scripts can package template-safe Python modules.
- Scripts using `wumin_auto` can package accessibility operation APIs.
- Scripts importing `wumin_ai`, `wumin_auto_inspector`, or
  `wumin_auto.inspector` must fail during standalone packaging with a clear
  host-only error.
- Single-file packaging does not persist build JSON.
- Project packaging can reuse project-level build configuration.

## Verification

The root Gradle tasks guard the module and packaging boundaries:

- `checkPackagingPolicy`: verifies example scripts classify host-only and
  template-safe packages correctly.
- `checkTemplateRuntimeBoundary`: verifies the template includes `:auto` and
  excludes `:core`, `:core-api`, `:host-config`, `:ai`, `:ai-api`, and
  `:auto-inspector`.
- `checkRuntimeModularization`: runs the runtime boundary checks together.

Recommended checks after boundary changes:

```powershell
.\gradlew.bat checkRuntimeModularization
.\gradlew.bat :apk-builder-core:compileDebugJavaWithJavac
.\gradlew.bat :python:mergeDebugAssets
.\gradlew.bat :standalone-template:assembleDebug
.\gradlew.bat :app:mergeDebugAssets
```

## Future Work

- Keep host-only UI and debug helpers out of template-safe modules.
- Keep consumers on `:runtime-shared`, `:core-api`, `:host-config`, or
  feature modules directly; do not reintroduce broad shared host modules.
- Add new shared functionality first to the narrowest common module that both
  host and template genuinely need.
- Add host-only functionality to a feature or contract module that the template
  does not depend on.
- Keep `bridge_packages.json` and `checkPackagingPolicy` updated whenever a new
  Python package is added.
