# WuminPy

Write Python directly on Android.

Bundled CPython 3.14 runtime, a terminal emulator, a code editor, debugging and automation
tools, and the unified declarative Python UI toolkit `wumin.ui` — a few lines of Python give
you a real UI on the phone, and scripts can be packaged into standalone APKs.

<p align="left">
  <a href="https://github.com/liu1352183717/wuminpy/releases/latest"><img src="https://img.shields.io/github/v/release/liu1352183717/wuminpy?style=flat-square&label=release" alt="Release"></a>
  <a href="https://github.com/liu1352183717/wuminpy/releases"><img src="https://img.shields.io/github/downloads/liu1352183717/wuminpy/total?style=flat-square&label=downloads" alt="Downloads"></a>
  <a href="https://github.com/liu1352183717/wuminpy/stargazers"><img src="https://img.shields.io/github/stars/liu1352183717/wuminpy?style=flat-square&label=stars" alt="Stars"></a>
  <a href="LICENSE"><img src="https://img.shields.io/github/license/liu1352183717/wuminpy?style=flat-square" alt="License"></a>
  <img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 8.0+">
  <img src="https://img.shields.io/badge/CPython-3.14-3776AB?style=flat-square&logo=python&logoColor=white" alt="CPython 3.14">
</p>

- Source version [3.1.0](wuminpy/app/build.gradle.kts) · Package `com.wumin.wuminpy`
- **Requirements**: Android 8.0 (API 26)+, **arm64-v8a only**
- **License**: [MIT](LICENSE)

**English** | [简体中文](README.md) · [Online docs](https://liu1352183717.github.io/wuminpy/) · [User guide (Chinese)](wuminpy/docs/使用手册.md) · [Developer docs (Chinese)](wuminpy/docs/README.md)

<p align="center">
  <img src="wuminpy/docs/screenshots/demo-controls.gif" width="72%" alt="Writing an Android UI in Python">
</p>

## Download

| Platform | Link |
| --- | --- |
| GitHub | <https://github.com/liu1352183717/wuminpy/releases/latest> |
| Gitee (China) | <https://gitee.com/liu1352183717/wuminpy/releases/latest> |

Every release ships `app-release.apk` — install it and you are done, nothing else is needed.
The CPython runtime (`prefix-python3.14-arm64-v8a.zip`) is attached only when the runtime
changes (currently the `v2.6.4` release) and is needed only when building from source.

## Quick start

1. Download and install `app-release.apk` ([GitHub](https://github.com/liu1352183717/wuminpy/releases/latest) / [Gitee](https://gitee.com/liu1352183717/wuminpy/releases/latest)).
2. Open "Examples" in the app and run a sample script or `.ui.py` page.
3. To control other apps, enable the WuminPy accessibility service in Android settings.

Full walkthrough: [User manual](wuminpy/docs/使用手册.md) (Chinese).

## What it does

- **Run Python directly**: interactive interpreter, script files, full standard library,
  `pip` works for pure-Python packages.
- **Build UIs**: the unified `wumin.ui` provides theme tokens, Material controls, lazy layouts,
  navigation, transitions, XML include/merge, batched updates and page-state restoration.
- **System overlays**: `from wumin import floaty` gives ordinary scripts and UI pages one entry
  point for draggable/snap-to-edge windows, show/hide and multiple windows, with automatic cleanup
  when the script ends.
- **Terminal and editor**: merminal (a real PTY with coreutils), a code editor, LSP completion
  and DAP breakpoint debugging, plus Shizuku-backed terminal command delegation.
- **Automation and MCP**: tap, swipe and find widgets through Android accessibility; built-in MCP
  tools for AI/automation clients, Agent tools and floating/virtual-screen UI debugging, plus an
  on-screen node inspector.
- **Debugging and resource insights**: editor and MCP share debug sessions/breakpoints;
  `runtime_get_resources` reports live resource counters and post-cleanup snapshots.
- **Offline learning docs**: built-in learning tracks from first Python to `wumin.ui`
  (8 Python basics and 10 Wumin UI chapters), product overview, screenshots and bridge API docs —
  fully offline and theme-aware.
- **Component packages**: install prebuilt Python packages such as Pillow, NumPy, OpenCV and
  ONNX Runtime from the Components page, with progress, pause/resume and resume support.
- **Interface polish**: glass HUD floating ball, launch screen and Android 12+ SplashScreen handoff.
- **Package as APK**: bundle a script together with the runtime into a standalone APK.
- **Plugins**: the host supports plugin extensions (`wuminpy/plugins/` has samples).

## Why WuminPy

| What you want | What WuminPy combines |
| --- | --- |
| A full Python workflow on a phone | CPython 3.14, editor, terminal, LSP completion and DAP debugging |
| Native UI without writing Android code | Declarative `wumin.ui`: themes, controls, lazy lists, navigation and transitions |
| Let Python control the phone | Accessibility automation, on-screen node inspector, events and MCP tools |
| Offline learning and reference | Built-in Python/UI guides, product overview and bridge API docs |
| Share with others | Package a script and the runtime into a standalone APK |

Made for Python learners, automation script authors, and developers who want to turn scripts into phone apps.

## Screenshots

<p align="center">
  <img src="wuminpy/docs/screenshots/01-home.png" width="24%" alt="Home">
  <img src="wuminpy/docs/screenshots/07-terminal.png" width="24%" alt="Terminal">
  <img src="wuminpy/docs/screenshots/04-editor.png" width="24%" alt="Code editor">
  <img src="wuminpy/docs/screenshots/08-theme.png" width="24%" alt="Theme presets">
</p>

<p align="center">
  <img src="wuminpy/docs/screenshots/demo-controls.gif" width="32%" alt="UI written in Python">
  <img src="wuminpy/docs/screenshots/03-night-home.png" width="32%" alt="Night mode">
  <img src="wuminpy/docs/screenshots/05-dashboard.png" width="32%" alt="Reading device info from Python">
</p>

All screenshots are from a real device (PKR110 / Android 16); the originals live in
`wuminpy/docs/screenshots/`. More runnable examples are in the app's "Examples" tab,
with sources under `wuminpy/python/src/main/assets/example/`.

## Python → Java performance

Typical call timings measured on a Redmi Note 7 Pro (Android 10 / arm64-v8a) with the Benchmark build:

| Case | Per call |
| --- | --- |
| Static method, no arguments | ~1.3 µs |
| Static method, 2 ints | ~1.2 µs |
| Instance method, no arguments | ~1.6 µs |
| Construct a Java object | ~3.8 µs |
| Return a Java object | ~3.3 µs |
| 8-call batch (`wumin.batch`) | ~10.5 µs (~1.3 µs/call) |

These are Benchmark-build (non-debuggable) numbers; Debug builds are slower because of ART CheckJNI, and values vary by device and OS version.

## Building from source

### 1. Requirements

- **JDK 17+** (required by AGP 8.11; Gradle 8.14.3 is downloaded by the wrapper)
- **Android SDK**, via `ANDROID_HOME` or `sdk.dir` in `wuminpy/local.properties`
- **Python 3.10+**, to run the scripts in `wuminpy/tools/` (runtime fetch, quality gate, packaging)

### 2. Fetch the CPython runtime

`prefix/` is far too large for Git, so run this once before the first build:

```bash
python wuminpy/tools/fetch_prefix.py            # download and extract into prefix/
python wuminpy/tools/fetch_prefix.py --check    # verify local copy only
python wuminpy/tools/fetch_prefix.py --force    # re-download even if present
```

The script verifies `sha256` / `size` against `wuminpy/tools/prefix.lock` and fails
immediately on a mismatch, so you never end up with a half-extracted runtime.

### 3. Build

```bash
cd wuminpy
./gradlew :app:assembleDebug        # debug build
./gradlew :app:assembleRelease      # release build (signing config required, see below)
```

Artifacts land in `wuminpy/app/build/outputs/apk/`.

Release signing: keep the keystore outside the repository and configure
`storeFile` / `storePassword` / `keyAlias` / `keyPassword` in
`wuminpy/local.properties`.
**Never commit `*.jks` or `local.properties`.**

### 4. Gates and tests

```bash
cd wuminpy
./gradlew check
python tools/quality_gate.py
```

`quality_gate.py` additionally checks module dependency boundaries, byte-for-byte equality
between the `.so` files in the standalone template and `jniLibs`, and that shipped
binaries have their symbols stripped.

### 5. Note: the Python framework ships as source

The framework files under `python/src/main/assets/python/` go directly into the APK; only the
low-level bridge is compiled into `libwuminpy.so`. The public repository includes the native
libraries needed for ordinary Debug/Release builds, so rebuilding native code is not required.
After modifying ordinary Python sources, increment `ASSET_BUNDLE_VERSION` in `app/build.gradle.kts`.

## Layout

```
pydroid/
├── wuminpy/
│   ├── app/                  ← host app (activities, theme, update check…)
│   ├── modules/              ← domain modules: api / base / bridge / runtime / feature
│   │   └── feature/merminal/ ← terminal; prebuilt/assets holds the binary runtime
│   ├── python/               ← Python framework and native bridge
│   │   ├── src/main/assets/python/  ← all wumin.* Python sources, examples and skills
│   │   ├── src/main/jniLibs/        ← prebuilt libwuminpy.so
│   │   └── src/main/assets/bin/     ← prebuilt tools such as python3
│   ├── standalone-template/  ← template project used to package APKs
│   ├── plugins/              ← bundled plugin samples
│   ├── tests/ tools/ scripts/
│   └── docs/                 ← project docs
├── prefix/                   ← CPython runtime (downloaded, not committed)
├── android.py / android-env.sh  ← CPython's official Android build scripts
└── README.md
```

## Version and updates

- Check manually via "About → Check for updates"; the app also checks silently at startup
  and **only shows a dialog when a newer version exists**.
- The dialog lists the changelog and APK size and can download and install in place;
  choosing "skip this version" remembers it until an even higher version appears.
- Both Gitee and GitHub are queried and the higher version wins (the two may publish at
  different times).
- Current release records are in [CHANGELOG](wuminpy/CHANGELOG.md); per-version details are in
  the repository's `release-notes-v*.md` files.

## Support the project

If WuminPy helps you, please consider starring the [GitHub repository](https://github.com/liu1352183717/wuminpy) or opening an issue with feedback and suggestions.

## Feedback

- **Issues**: [GitHub Issues](https://github.com/liu1352183717/wuminpy/issues) /
  [Gitee Issues](https://gitee.com/liu1352183717/wuminpy/issues)
- **QQ group**: 674341803 (Wumin.Py users); inside the app, the group name on the
  "Open source notice" / "Sponsor" pages opens the group directly
- **Email**: 1352183717@qq.com

## Third party

The CPython runtime comes from CPython's official Android build and is covered by the PSF
license; AndroidX / Material Components and friends are Apache-2.0; the full list is in
the app under "About → Open source notice".

## License

[MIT](LICENSE)
