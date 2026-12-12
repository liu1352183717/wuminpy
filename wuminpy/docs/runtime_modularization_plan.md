# WuminPy runtime modularization plan

## Goal

Restructure the project so the main app and standalone template share only the
runtime pieces they both need. AI, accessibility automation, editor/debug tools,
and host-only screens must be independently attachable and must not leak into
template APKs by accident.

The desired result:

- Main app can depend on all host features: editor, builder, AI, accessibility,
  plugin management, debug tools.
- Single template APK contains script execution, Python bridge, UI script
  runtime, permissions, logging, crash display, plugin bridge, and
  accessibility operation runtime.
- AI is never packaged into the template by default.
- Accessibility automation is packageable for templates, but it must be split:
  template APKs may include node operation/query capabilities, while the node
  floating display, visual inspector, overlay controls, and debug panels stay
  host-only.
- Python packages and Java/Kotlin modules follow the same feature split.
- Shared behavior is implemented once and consumed by both sides.
- Main app theme and template theme remain separate, with shared tokens only
  where useful.

## Current Problems

1. Historical problem: `script-runtime` was too broad for a template runtime.
   It depended on `core`, `python-bridge`, `plugin-runtime`, `runtime-shared`,
   AppCompat, Material, lifecycle service, and DexMaker. The merged
   `standalone-template` now depends only on template-safe runtime modules.

2. Historical problem: `core` mixed unrelated concepts:
   - navigation interfaces for host UI
   - script runtime abstractions
   - AI runtime interface and AI chat models
   - plugin descriptor/manager contracts
   - general utilities

3. Python assets are grouped by folders, but feature inclusion is controlled by
   convention and dependency scanning instead of a strict feature manifest:
   - `wumin` should be common.
   - `wumin_ui` should be common for UI scripts.
   - `wumin_auto` should be optional.
   - `wumin_ai` should be host-only.
   - `wumin_plugin` should be optional/template plugin feature.

4. `bridge_packages.json` describes bridge packages, but it does not yet fully
   express which packages are `common`, `template_optional`, or `host_only`.

5. Main app and template themes are intentionally different, but resources are
   not organized by responsibility. This makes future shared UI changes risky.

## Target Module Layout

### Keep / Refine Existing Modules

- `:app`
  - Main host app only.
  - Owns file browser, editor entry, builder UI, AI UI entry, accessibility UI
    entry, settings, drawer, host manifest, host permissions.

- `:standalone-template`
  - Template APK runtime module.
  - Owns app id, manifest shell, app icon/name defaults, native lib copy,
    template activities, template resources, crash UI, and template startup.
  - Absorbs the current `:script-runtime` module.
  - Does not become a dependency of the main app.

- `:python`
  - Owns CPython native build and generated Python assets.
  - Must not decide host/template feature policy by itself beyond generating
    all source Python assets into the main runtime.

- `:python-bridge`
  - Common Java/Python bridge only.
  - Contains `PythonRunner`, bridge object/proxy support, `PermissionUtils`,
    and native bridge-facing utilities.
  - No AI, no accessibility, no host UI.

- `:runtime-shared`
  - Pure shared contracts/utilities with minimal Android dependencies.
  - Keep only things both host/template or feature modules can safely depend on.

### New Modules

1. `:plugin-api`
   - Shared plugin DTOs and interfaces currently mixed into `:core`:
     - `PluginDescriptor`
     - `IPluginManager`
     - `IHostServiceProvider`
   - Used by plugin runtime, builder, host app, optional template plugin bridge.

2. `:core-api`
   - Host-only app contracts:
     - `PythonNavigation`
     - `TerminalNavigation`
     - `CoderNavigation`
   - Used by `:app`, `:ai`, editor/debug modules.

3. `:host-config`
   - Host-only app configuration, permission/network helpers, and host theme
     resources:
     - `AppConfig`
     - `BackgroundPermissionHelper`
     - `NetUtil`
     - `Theme.Wuminpy`
   - Used by host UI modules only. Template must not depend on it.

4. `:ai-api`
   - Only AI interfaces/events shared by host UI and AI implementation:
     - `AIAgentRuntime`
     - `ChatEvent`
     - `AINavigation`, `AITaskPusher` if needed outside `:ai`
   - Host-only. Template must not depend on it.

5. `:auto-inspector`
   - Host-only accessibility visualization/debug layer:
     - floating node display
     - overlay controls
     - visual tree inspector UI
     - node highlight rendering
     - debugging panels.
   - Depends on `:auto`.
   - Main app may depend on it.
   - Template must not depend on it.

6. `:theme-common`
   - Optional resource-only Android library for shared colors/dimens/style
     tokens.
   - Must not define final app themes.
   - Main app keeps `Theme.Wuminpy`; template keeps `Theme.ScriptApp`.

## Python Package Policy

Define feature ownership in `app/src/main/assets/bridge_packages.json`:

- `wumin`
  - `scope`: `common`
  - Always included in main runtime and template packages.
  - Contains Java bridge, context, android/device/files/intent/clipboard helpers.

- `wumin_ui`
  - `scope`: `common_ui`
  - Included for UI scripts and available in main app runtime.
  - Template includes it when script is UI or imports `wumin_ui`.

- `wumin_plugin`
  - `scope`: `template_optional`
  - Include only when build option enables plugin packaging or script imports it.

- `wumin_auto`
  - `scope`: `template_optional`
  - Include only when build option enables accessibility automation or script
    imports it with explicit `@require: wumin_auto`.
  - Template support includes selectors, node query, wait, click, gesture, input,
    scroll, and other operation APIs.
  - Template support must exclude host-only inspector UI, floating node display,
    node overlay rendering, and debug visualization APIs.
  - If current Python package mixes both groups, split it into:
    - `wumin_auto`: template-safe operation API.
    - `wumin_auto_inspector`: host-only node floating display / debug API.
  - Builder must reject host-only inspector imports. Java `:auto` operation
    runtime is already present in the single template.

- `wumin_ai`
  - `scope`: `host_only`
  - Never included in template packages.
  - Main app can run it from host runtime.
  - If a user script imports `wumin_ai` during APK packaging, builder should
    fail with a clear message: "AI package is host-only and cannot be packaged
    into standalone APK."

## Template Feature Matrix

Single template:

- Include:
  - CPython native libs
  - minimal stdlib detected by analyzer
  - `wumin`
  - `wumin_ui` only for UI scripts
  - Java Python bridge
  - permission helper
  - terminal/UI activities
  - crash log screen
  - plugin Java bridge
  - accessibility operation Java runtime (`:auto`)
  - generated manifest permissions selected by user

- Exclude:
  - AI Java module
  - `wumin_ai`
  - accessibility floating inspector / node visualization UI
  - editor
  - debug tools
  - git tools
  - builder UI
  - host drawer/settings screens

Template Python feature inclusion:

- `plugin`
  - Java bridge is already present in the single template.
  - Copy `wumin_plugin` Python assets only when script imports/requires it.

- `accessibility`
  - Java operation runtime is already present in the single template.
  - Copy template-safe `wumin_auto` Python assets only when script
    imports/requires it.
  - Include only operation runtime: node query, selector matching, wait,
    click/gesture/input/scroll actions, and service IPC needed by scripts.
  - Exclude node floating display, visual inspector, overlay controls, and host
    debug UI.

## Build System Changes

1. Add new modules to `settings.gradle.kts`.

2. Keep Gradle dependencies according to the implemented layout:
   - `standalone-template -> python-bridge + runtime-shared + plugin-runtime + auto`
   - `app -> standalone-template + core-api + host-config + ai + ai-api + auto + auto-inspector + editor + builder`

3. Migrate current `:script-runtime` source/resources into
   `:standalone-template`, then remove `:script-runtime`.

4. Remove the old `script-runtime` dependency on broad `:core`.

5. Split `:core` into narrower modules:
   - `runtime-shared`
   - `plugin-api`
   - `core-api`
   - `host-config`
   - `ai-api`
   Done. `:core` has been removed from the Gradle module graph.

6. Keep one template APK only:
   - Include all template-safe Java runtime capabilities in that APK.
   - Exclude AI and accessibility inspector/debug UI.
   - Keep Python package copying dynamic so unused Python packages stay out of
     the packaged APK.

## APK Builder Changes

1. Keep the single Java template fixed:
   - Plugin Java runtime is template-safe and already present.
   - Accessibility operation Java runtime is template-safe and already present.
   - Accessibility inspector and AI runtime must stay unsupported for template.

2. Extend `bridge_packages.json` schema:
   - `scope`
   - `template_feature`
   - `host_only`
   - `requires_java_modules`
   - `packaging_error`

3. Update `ScriptAnalyzer`:
   - Parse imports and `@require`.
   - Reject `host_only` packages for standalone build.
   - Include Python packages only when:
     - script imports them,
     - `@require` asks for them,
     - or build option enables the feature.
   - Reject host-only auto inspector modules/classes for standalone builds.

4. Update `TemplateInflater`:
   - Use the single template APK.
   - Keep the template free of AI and accessibility inspector/debug UI.
   - Accessibility operation Java runtime is already present.
   - Include Python package directories according to analyzer result and feature
     policy.

5. Update builder UI:
   - Keep "AI runtime" unavailable for standalone build.
   - Show accessibility operation package selection when `wumin_auto` is
     detected or selected.
   - Do not expose "include node floating inspector" for template builds.
   - Show plugin Python package selection when `wumin_plugin` is detected or
     selected. The Java plugin runtime is already present in the single
     template.
   - Show warnings when detected imports require a host-only feature.

## Theme Plan

1. Keep separate app themes:
   - Main: `Theme.Wuminpy`
   - Template: `Theme.ScriptApp`

2. Create `:theme-common` only for shared tokens:
   - colors that are semantic rather than brand-specific
   - dimensions
   - common text appearances if truly shared

3. Keep template runtime resources under `standalone-template`:
   - `script_` prefix for all colors/layouts/drawables/strings.

4. Keep main app resources under `app_` prefix.

5. Avoid making template depend on main app theme resources.

## Migration Steps

### Phase 0: Baseline

1. Run and record baseline builds:
   - `.\gradlew.bat :app:assembleDebug`
   - `.\gradlew.bat :standalone-template:assembleDebug`
   - `.\gradlew.bat :python:mergeDebugAssets`

2. Record current template APK size and class list.

3. Add a small documentation file for package scopes.

### Phase 1: Classify Python Packages

1. Update `bridge_packages.json` with `scope` and `template_feature`.

2. Update analyzer to reject `wumin_ai` for standalone.

3. Ensure default packaging never includes `wumin_ai`.

4. Add tests or smoke scripts:
   - normal script using `wumin`
   - UI script using `wumin_ui`
   - script importing `wumin_ai` should fail during standalone build
   - script requiring `wumin_auto` should demand accessibility feature
   - script importing `wumin_auto_inspector` should fail during standalone build
   - script using `from wumin_auto import inspector` should fail during
     standalone build

### Phase 2: Split Contracts From `core`

Status: complete.

1. Create `:plugin-api`. Done.

2. Move plugin DTO/interfaces from `core` to `plugin-api`. Done.

3. Create `:ai-api`. Done.

4. Move AI DTO/interfaces from `core` to `ai-api`. Done for
   `AIAgentRuntime`, `ChatEvent`, `AINavigation`, and `AITaskPusher`.
   `ChatMessage` stayed in `:ai` because it owns Android `View` UI state and is
   not a cross-module contract.

5. Create `:core-api`. Done.

6. Move host navigation interfaces from `core` to `core-api`. Done for
   `PythonNavigation`, `TerminalNavigation`, and `CoderNavigation`.

7. Leave temporary deprecated wrappers in `core` only if needed to avoid a large
   single-step break. No wrappers were needed because package names were kept
   stable while source ownership moved to the narrower modules.

8. Create `:host-config`. Done.

9. Move host configuration/utilities/theme resources from `core` to
   `host-config`. Done for `AppConfig`, `BackgroundPermissionHelper`,
   `NetUtil`, and `Theme.Wuminpy`.

10. Remove `:core` from `settings.gradle.kts` after consumers point at the
    narrower modules. Done.

### Phase 3: Merge Template Runtime

Status: complete.

1. Move current `:script-runtime` Java sources into `:standalone-template`.
   Done.

2. Move current `:script-runtime` resources into `:standalone-template`.
   Done.

3. Merge `:script-runtime` manifest declarations into
   `standalone-template/src/main/AndroidManifest.xml`.
   Done.

4. Move `:script-runtime` dependencies into `:standalone-template`.
   Done.

5. Remove `implementation(project(":script-runtime"))` from
   `standalone-template`.
   Done.

6. Remove `include(":script-runtime")` after the merged template builds.
   Done.

7. Do not recreate `:script-runtime` or a template runtime wrapper module.
   Shared behavior should move to existing narrow modules such as
   `:runtime-shared`, `:python-bridge`, or `:plugin-api`.

### Phase 4: Plugin Runtime Boundary

1. Keep template-safe plugin loading in `:plugin-runtime`.

2. Keep host plugin management UI in `:app`, not in the template.

3. Keep plugin Python package inclusion dynamic through builder policy.

### Phase 5: Accessibility Runtime Split

Status: partially complete.

1. Split current `:auto` into operation core and inspector/debug UI.
   First split done: `:auto` remains the operation/service runtime, and
   `:auto-inspector` now owns `InspectorManager`.

2. Create `:auto-contract` if shared DTOs are needed.

3. Keep `:auto` as the template-safe functionality module:
   - accessibility service
   - selector matching
   - node query/tree dump needed by scripts
   - click/gesture/input/scroll/wait operations
   - IPC protocol needed by Python APIs.

4. Create `:auto-inspector` for host-only functionality:
   - floating node display
   - overlay/debug UI
   - visual node highlighting
   - node analysis panels.
   Done for the current floating node inspector implementation. Main app
   depends on `:auto-inspector`; template must not.

5. Keep accessibility service manifest/resource in `:auto`, which the single
   template already depends on.

6. Keep APK builder Python package selection dynamic when script uses
   `wumin_auto`.

7. Update APK builder to reject inspector-only APIs/classes for template builds.

### Phase 6: AI Host-only Runtime

1. Keep `:ai` host-only.

2. Move shared AI DTO/interfaces to `:ai-api`.

3. Ensure no template module depends on `:ai` or `:ai-api`.

4. Ensure `wumin_ai` is excluded from all template package paths.
   Done through package policy checks.

### Phase 7: Theme Cleanup

1. Create `:theme-common` only if duplicated tokens justify it.

2. Move template resources out of old `script-runtime` into
   `standalone-template`.

3. Keep main app theme independent.

4. Validate no template resource references `Theme.Wuminpy`.

### Phase 8: Final Verification

Run:

```powershell
.\gradlew.bat checkRuntimeModularization
.\gradlew.bat :python:mergeDebugAssets
.\gradlew.bat :standalone-template:assembleDebug
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :apk-builder-core:compileDebugJavaWithJavac
```

Manual checks:

- Main app still runs scripts.
- Main app AI floating window still runs.
- Main app accessibility automation and node floating inspector still work.
- Default packaged UI script opens without AI classes and without host-only
  accessibility inspector classes.
- Default packaged normal script opens without splash regressions.
- `wumin_ai` import in standalone build fails with a clear builder error.
- `wumin_auto` import in standalone build includes the Python operation package;
  the Java accessibility operation runtime is already present in the single
  template.
- Packaged template with accessibility can operate nodes but does not include
  node floating display or visual inspector UI.

Automated checks:

- `checkPackagingPolicy` validates example scripts classify AI and inspector
  imports as host-only while allowed packaging imports remain clean.
- `checkTemplateRuntimeBoundary` validates the single template contains
  `:auto` and does not depend on `:core`, `:core-api`, `:host-config`, `:ai`,
  `:ai-api`, or `:auto-inspector`.
- `checkRuntimeModularization` runs both checks.

## Implementation Rules

- Do not move many files and change behavior in the same step.
- After every phase, run the smallest relevant Gradle build.
- Keep package names stable unless there is a concrete reason to change them.
- Prefer compatibility wrappers during migration, then remove them after the
  dependency graph is clean.
- Keep generated build outputs out of source.
- Template default must stay minimal.
