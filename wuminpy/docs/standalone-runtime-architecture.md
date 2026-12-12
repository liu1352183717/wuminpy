# Standalone Runtime Architecture

This project separates host-app behavior from packaged-script behavior so new
features can be added without repeatedly editing `standalone-template`.

## Module Roles

- `runtime-shared`: pure shared Android infrastructure. Keep package names stable
  for compatibility, currently `com.wumin.core.*` and `com.wumin.logger.*`.
  `ServiceRegistry` owns service registration and `NotificationFacade` owns
  notification channel/builder compatibility.
  Do not put host UI, template UI, Python assets, or native loading here.
- `core`: **已移除**。历史上它是宿主共享契约的集合，并通过
  `api(project(":runtime-shared"))` 重新导出 `runtime-shared`。现在 `settings.gradle.kts`
  里已没有 `:core`，也没有模块依赖它；它原来的内容拆到了 `runtime-shared`、`core-api`、
  `host-config`、`ai-api`。拆分过程见 `docs/架构演进.md`。
- `python-bridge`: JNI-facing bridge classes shared by the host app and
  standalone runtime: `PythonRunner`, `DexLoader`, `FixedMethodMatcher`,
  `PythonSubclassFactory`, `PythonUIActivity`, and the shared built-in UI control
  registry (`PythonUI2ControlRegistry` / `BuiltinUi2Controls`). Native libraries and Python
  assets are still supplied by `python` or by the standalone APK shell.
- `python`: owns the native/JNI Python bridge, Python assets, services, and
  host-side Python execution features.
- `standalone-template`: owns the packaged APK runtime: `ApkOwnApp`, Python
  environment bootstrap for packaged scripts, terminal/UI activities, crash
  viewing, manifest, app metadata, default script assets, template resources,
  and template native libs. The old `script-runtime` module has been merged into
  this module.
- `auto`: reusable template-safe automation runtime. Hosts and the single
  template can use `AutoRuntime`; host-only inspector/debug UI belongs in
  `auto-inspector`. Consumers obtain capabilities through `AccessibilityBridge`
  from `ServiceRegistry`; `PythonAccessibilityService` registers it on connect.
- `plugin-sdk`: shared plugin protocol/API.
- `plugin-runtime`: shared plugin host runtime. It can load bundled `apk_local`
  plugins from `assets/plugins`, activate them, route RPC/events, and expose host
  services.

## Where To Add New Features

- Packaged script app behavior: add it to `standalone-template`.
- Behavior shared by the host app and packaged script app, with no native/Python
  asset ownership: add it to `runtime-shared`.
- Host app UI, navigation, plugin management, APK builder UI: keep it in `app`
  or the existing host feature module.
- Python JNI bridge API changes: add shared bridge classes to `python-bridge`.
  Host-only services and script process management stay in `python`.
- Automation operation behavior: add it to `auto` behind `AutoRuntime`.
  Inspector, overlay, and debug UI behavior belongs in `auto-inspector` and must
  stay host-only.
- Bundled plugin behavior: add plugin discovery/loading to `plugin-runtime`.
  The generated APK should include a plugin manifest index and selected plugin
  artifacts under assets, while the single template stays generic.

## Bundled Plugins

The builder can package selected `apk_local` plugin APKs into generated APKs:

- plugin APKs are written to `assets/plugins/*.apk`.
- `assets/plugins/plugin-index.json` records file, id, type, version, and entry.
- `plugin-runtime` copies bundled plugins into the app's internal plugin
  directory, updates them when the bundled version is newer, and standalone
  runtime auto-activates local plugins unless `autoActivate` is false.
- `apk_native` plugins are not silently installed. Keep them as external
  dependencies or convert them to local/runtime code when they must be bundled.

The builder can also merge selected `.wmpkg` plugins into generated APKs:

- `pluginType` must be `merged`.
- the package may contain only `plugin.json`, `classes.dex`, `assets/**`, and
  `lib/<abi>/*.so`.
- plugin dex is appended as `classesN.dex`, plugin assets are isolated under
  `assets/merged_plugins/<pluginId>/`, and metadata is written to the same
  `assets/plugins/plugin-index.json`.
- `plugin-runtime` discovers merged plugins from the index and loads the entry
  class from the generated APK classpath.
- standalone runtime auto-activates merged plugins unless `autoActivate` is
  false.

See `docs/plugin-merge-protocol.md` for the exact package contract.

## Packaged Python Dependency Strategy

Generated APKs normally include only the Python modules required by the script.
The builder now runs a staged dependency flow:

1. scan the script and available runtime packages
2. create a package selection
3. resolve the selected packages into a dependency closure
4. pass the final module set to the template inflater

`BuildApkActivity` exposes this as a two-step UI flow: opening the build screen
starts the scan, then the user can keep the recommended set, manually select
top-level Python packages, or force a full runtime package. Required bridge,
script `@require`, and literal dynamic-import modules are always re-added even
if the manual selection omits them. The final build then resolves related
imports from the selected package source files before inflating the template.

The recommended selection combines:

- modulefinder analysis for normal imports
- `# @require: package_name` annotations in the script header
- literal dynamic imports such as `importlib.import_module("pkg.name")` and
  `__import__("pkg.name")`
- a second pass over selected package source files to discover additional
  top-level package dependencies

If the script uses dynamic imports with non-literal arguments, the builder falls
back to a full runtime package. This increases APK size, but avoids generating a
minimal APK that works in the host app and then fails after packaging because a
dynamic dependency was missed.

## Current Native Boundary

`python-bridge` declares the Java classes and native methods that `libwuminpy`
looks up by package name. The native library itself is still produced by
`python` for the host app and copied into `standalone-template` for packaged
script APKs through `:python:syncDebugNativeLibsForTemplate`. Keep this
ownership split: bridge API in `python-bridge`, native build and Python assets
in `python` or the generated standalone APK.
