# Standalone APK Builder

The builder UI lives in the host app and the packaging logic lives in
`apk-builder-core`.

## Entry Points

- UI: `app/src/main/java/com/wumin/wuminpy/apkbuilder/BuildApkActivity.java`
- Core: `apk-builder-core/src/main/java/com/wumin/wuminpy/apkbuilder/ApkBuilder.java`

## Build Flow

```text
BuildApkActivity
  -> ApkBuilder.scanDependencies(scriptPath)
  -> user selects permissions, Python packages, and plugins
  -> ApkBuilder.build()
  -> TemplateInflater.inflate()
  -> ApkSigner.sign()
  -> output APK
```

## Single Template Policy

The project uses one standalone template APK. The Java side of the template
contains only template-safe runtimes:

- Python bridge and UI script runtime
- plugin bridge/runtime
- accessibility operation runtime from `:auto`
- logging, crash display, and startup helpers

The template must not contain:

- `:ai` or `:ai-api`
- `:auto-inspector`
- host editor, debug, settings, or builder UI

Python package copying remains dynamic. A generated APK receives only the Python
modules selected by dependency analysis, user selection, or full-runtime mode.

## Dependency Scan

`ApkBuilder.scanDependencies()` combines:

1. core standard-library modules
2. `bridge_packages.json` entries with `always_include=true`
3. static imports
4. `from ... import ...` submodule imports
5. script header declarations such as `# @require: requests, wumin_auto`
6. literal dynamic imports:

```python
importlib.import_module("pkg.name")
__import__("pkg.name")
```

`PythonDependencyResolver` then resolves the selected modules into a package
closure and native-extension set.

## Dynamic Imports

Literal dynamic imports are supported:

```python
import importlib

importlib.import_module("requests")
```

Non-literal dynamic imports cannot be resolved safely:

```python
name = input()
importlib.import_module(name)
```

In that case the builder may recommend manual package selection or full Python
runtime packaging.

## Package Policy

`app/src/main/assets/bridge_packages.json` is the source of truth.

Template-safe:

- `wumin`
- `wumin_ui`
- `wumin_auto`
- `wumin_plugin`

Host-only and rejected for standalone builds:

- `wumin_ai`
- `wumin_auto_inspector`
- `wumin_auto.inspector`

Exact submodule policy entries win before parent modules, so
`wumin_auto.inspector` is rejected even though `wumin_auto` is allowed.

## Python Package Selection

After scanning, `BuildApkActivity` displays the Python package selection UI.

Rules:

- `alwaysIncludeModules`, `requireModules`, and `literalDynamicModules` are
  force-added.
- The user may select additional top-level Python packages.
- Single-file builds do not persist build JSON.
- Project builds can reuse project-level build configuration.
- Full Python runtime packaging is allowed, but host-only packages are still
  excluded or rejected according to policy.

## Template Inflation

`TemplateInflater.inflate()`:

1. extracts `template.apk`
2. removes old `assets/script/` and `assets/python/`
3. edits `AndroidManifest.xml`
4. injects:

```text
assets/script/main.py
assets/script/script-info.json
```

5. injects selected Python modules under:

```text
assets/python/lib/python3.14/...
```

6. injects `cacert.pem`
7. injects selected plugins:

```text
assets/plugins/*
assets/plugins/plugin-index.json
```

8. rebuilds the ZIP while preserving alignment and storage mode requirements
   for `resources.arsc`, `.so`, and `.dex` entries.

## Signing And Output

`ApkSigner.sign()` uses:

```text
context.filesDir/apkbuilder.keystore
```

Preferred output:

```text
/sdcard/WuminPy
```

Fallback output:

```text
context.filesDir/built_apks
```

## Template Refresh

```powershell
.\gradlew.bat refreshTemplateApk
```

This builds:

```text
:standalone-template:assembleDebug
  -> app/src/main/assets/template.apk
```

The host app build depends on this refresh task, so Android Studio Run uses the
current template APK.
