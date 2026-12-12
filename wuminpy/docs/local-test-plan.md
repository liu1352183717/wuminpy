# WuminPy Local Test And Optimization Plan

## Goal

Keep every change testable on a connected Android phone without relying on
manual UI operations. The local plan is built around:

- deterministic Debug build
- ADB-based remote bridge
- scripted smoke tests
- automated APK/permission audits
- a repeatable quality gate

## Test Environment

- Package: `com.wumin.wuminpy`
- Debug remote port: `127.0.0.1:8080`
- Script directory: `/storage/emulated/0/PYScripts`
- Primary device requirement: Android 8+ and `arm64-v8a`
- Host requirements: `adb`, Python 3, Android SDK, Gradle wrapper

## Phases

### Phase 0: Device Check

- Confirm exactly one ADB device is attached.
- Record model, Android version, ABI.
- Verify package is installed or install it.
- Forward `tcp:8080` and launch MainActivity.

### Phase 1: Static Quality

- Compile Python helper scripts.
- Run `:app:compileDebugJavaWithJavac`.
- Run `:app:assembleDebug`.
- Run packaging policy checks.
- Audit source Manifest permissions.
- Generate APK report.

### Phase 2: Remote Smoke

- `ping`
- `list_scripts`
- `push` a known safe example
- `run` the pushed script
- `logs` and assert `SMOKE_BASIC_OK`
- `device`

### Phase 3: Accessibility And UI

- Enable WuminPy accessibility service through ADB.
- Dump the UI tree to a JSON file.
- Optionally run `click`, `swipe`, and `back` smoke checks.

### Phase 4: APK And Permission Audit

- Measure APK file size and download size.
- Report top ZIP entries and native libraries.
- Report declared permission count and high-risk groups.
- Compare host Manifest against standalone-template policy.

### Phase 5: Optimization Targets

1. Remove unused or unobtainable permissions.
2. Keep debug-only `invoke` remote API disabled in release.
3. Raise `targetSdk` only after storage/runtime permission migration.
4. Enable R8/shrinking for release with explicit keep rules.
5. Make `versionCode` deterministic or CI-injected.
6. Remove duplicate/generated native bridge sources and build artifacts.
7. Add real unit tests for packaging policy, bridge, and process lifecycle.
8. Fix the currently stale `check_packaging_policy.py` fixture paths. **Done.**
9. Fix script state cleanup when finish broadcasts are missed. **Done.**

## Commands

```powershell
python tools\wuminpy_test_runner.py plan
python tools\wuminpy_test_runner.py device-check
python tools\wuminpy_test_runner.py build-install
python tools\wuminpy_test_runner.py prepare
python tools\wuminpy_test_runner.py smoke
python tools\wuminpy_test_runner.py examples
python tools\wuminpy_test_runner.py extended
python tools\wuminpy_test_runner.py optional
python tools\wuminpy_test_runner.py ui
python tools\wuminpy_test_runner.py regression
python tools\wuminpy_test_runner.py full

python tools\wuminpy_permission_audit.py
python tools\wuminpy_apk_report.py
python tools\wuminpy_script_inventory.py
python tools\wuminpy_quality_gate.py all
```

## Success Criteria

- Debug APK installs and launches on the connected phone.
- Remote ping/list/push/run/logs all return `ok: true`.
- Smoke script logs end with `SMOKE_BASIC_OK`.
- UI tree dump succeeds when accessibility is enabled.
- APK and permission reports are generated under `build/reports`.
- Quality gate exits non-zero when a real regression is found.

## Design Pattern Regression Checklist

Use after any change to a registry, builder, template method, facade, or composition root.

```bash
cd d:/Android_Project/pydroid/wuminpy
./gradlew.bat checkRuntimeModularization
./gradlew.bat :app:testDebugUnitTest
./gradlew.bat :python-bridge:testDebugUnitTest
./gradlew.bat :auto:testDebugUnitTest
./gradlew.bat :apk-builder-core:test
./gradlew.bat :app:assembleDebug
python tools/quality_gate.py --changed
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

On-device MCP checks (token is the first line of `.agent-token`; the second line is the port):

1. Forward `tcp:18099` to `tcp:8099` and call `tools/list`; compare byte-for-byte with
   `tests/mcp/tools-list.snapshot.json` (78 tools must stay in the same order).
2. Call `app_status` and assert `accessibility: true` when the service is enabled.
3. Call `ui_text` and `ui_scroll`, `mcp_server`, `models_list`, `job_list`, `plugins_list`.
4. Run `10_ui_controls.ui.py` and `50_ui2_controls.ui2.py` from the Examples tab;
   confirm text, input, buttons, checkbox, switch, slider, progress and divider render.
5. Remove the temporary port forward when finished.
