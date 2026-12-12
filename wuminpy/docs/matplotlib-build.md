# App 内编译 matplotlib（bionic，2026-11 实测成功）

`pip install matplotlib` 在 App 里会走源码编译，默认失败在两个点：
**freetype 下载超时** 和 **BusyBox patch 不支持 `-l`**。

## 成功步骤

1. **GNU patch**（不要覆盖 `usr/bin/patch`！它是 busybox 的符号链接，
   直接 cp 会写坏 busybox）：
   ```bash
   mkdir -p ~/gpatch && cp gnu-patch ~/gpatch/patch && chmod +x ~/gpatch/patch
   export PATH="$HOME/gpatch:$PATH"
   ```
2. **预置所有 meson 子项目源码**（避免构建时下载超时）：
   `matplotlib-3.11.2/subprojects/packagecache/` 下放
   `freetype-2.14.3.tar.xz / harfbuzz-14.1.0.tar.xz / libraqm-0.10.5.tar.gz /
   qhull-8.0.2.tgz / sheenbidi-3.0.0.tar.gz`（哈希需与 wrap 文件一致）。
3. **pkg-config 替身**：Android Python 没有 `.pc`，meson 找不到 python 依赖。
   在 `usr/bin/pkg-config` 写一个最小 shim，应答 `--exists/--cflags/--libs/--modversion`。
4. **修复 shebang**：子项目和 `tools/*.py` 里 `#!/usr/bin/env python3` 在 Android
   不可用，批量改为 `#!/data/user/0/.../usr/bin/python3`。
5. **补构建依赖**：`meson-python meson pybind11 cppy setuptools-scm`
6. 编译：
   ```bash
   export CC=$NDK/bin/clang CXX=$NDK/bin/clang++
   export CFLAGS="--target=aarch64-linux-android24 --sysroot=$NDK/sysroot"
   export LDFLAGS="$CFLAGS -L$PREFIX/usr/lib -L<APK>/lib/arm64"
   pip wheel . --no-deps --no-build-isolation -w wheelhouse
   ```
7. 安装 wheel 与运行时依赖：`contourpy`、`kiwisolver` 同样需要按上面的方式
   源码编译（`cppy` 是 kiwisolver 的构建依赖）。

## 实测

- matplotlib **3.11.2**，Agg 后端，出图正常（`sin/cos` 测试图 600×360）；
- 首次 import + 出图约 1.0s；
- 产物：`matplotlib-3.11.2-cp314-android_24_arm64_v8a.whl`（9.0MB）。

## 注意

- 无显示环境必须 `matplotlib.use("Agg")`；
- 中文字体需要额外配置（系统字体在 `/system/fonts`，matplotlib 默认不扫描）；
- 这次修复过程中曾误把 GNU patch 覆盖到 busybox 上，导致 `sed/grep/patch`
  全部异常；已从 APK 资产恢复（`assets/bin/arm64-v8a/busybox`）。
