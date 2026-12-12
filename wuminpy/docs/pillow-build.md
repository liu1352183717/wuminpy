# 在 Wumin.Py 里从源码编译 Pillow（Android / cp314）

结论：可以编，但要越过 4 个坑。本文记录实际验证过的完整步骤（Pillow 13.0.0，Android 16，aarch64）。

## 为什么 `pip install pillow` 默认会失败

### 坑 1：Pillow 找不到 zlib

Pillow 的 `setup.py` 用 `compiler.include_dirs` 判断头文件是否存在，
而 `CFLAGS="-I..."` **不会** 进入这个列表；setuptools/distutils 只会从
`CPATH`、`LIBRARY_PATH`、`INCLUDE`、`LIB` 等环境变量补充。

所以必须设：

```bash
SYS=$HOME/ndk/android-ndk-r29/toolchains/llvm/prebuilt/linux-arm64/sysroot
export CPATH=$SYS/usr/include
export LIBRARY_PATH=$SYS/usr/lib/aarch64-linux-android/24
```

`.bashrc` 的 NDK 自动探测块已经会设置这两个变量。

### 坑 2：JPEG 是硬依赖，而 NDK sysroot 没有 libjpeg

源码编译 Pillow 时 jpeg 不是可选项（会报
`The headers or library files could not be found for jpeg`）。

先编一个静态 libjpeg-turbo：

```bash
cd $HOME
python3 -c "import urllib.request;urllib.request.urlretrieve(
 'https://ghproxy.net/https://github.com/libjpeg-turbo/libjpeg-turbo/archive/refs/tags/3.0.4.tar.gz','lj.tar.gz')"
tar -xzf lj.tar.gz && cd libjpeg-turbo-3.0.4 && mkdir build && cd build
cmake .. -G Ninja -DCMAKE_INSTALL_PREFIX=$HOME/jpeg \
  -DENABLE_SHARED=OFF -DWITH_TURBOJPEG=OFF -DCMAKE_POSITION_INDEPENDENT_CODE=ON
ninja install
```

### 坑 3：链接时找不到 `-lpython3.14`

嵌入式 Python 的 `libpython3.14.so` 在 APK 的 native 库目录里
（`/data/app/*/com.wumin.wuminpy-*/lib/arm64`），不在 `usr/lib`。

把该目录加进 `LDFLAGS` / `LIBRARY_PATH`：

```bash
NATIVELIB=$(echo "$PATH" | tr ':' '\n' | grep '/lib/arm64$' | head -1)
export LDFLAGS="-L$HOME/jpeg/lib -L$NATIVELIB"
```

### 坑 4：`multiprocessing.Pool` 在这个 Python 里不可用

会报 `cannot import name 'Lock' from 'multiprocessing.synchronize'`
（缺 `_multiprocessing` 扩展）。Pillow 用 Pool 并行编译，关掉即可：

```bash
export MAX_CONCURRENCY=1
```

## 一键脚本

```bash
#!/bin/bash
NDK=$HOME/ndk/android-ndk-r29/toolchains/llvm/prebuilt/linux-arm64
SYS=$NDK/sysroot
NATIVELIB=$(echo "$PATH" | tr ':' '\n' | grep '/lib/arm64$' | head -1)

export CC=$NDK/bin/clang
export CPATH=$HOME/jpeg/include:$SYS/usr/include
export LIBRARY_PATH=$HOME/jpeg/lib:$SYS/usr/lib/aarch64-linux-android/24:$NATIVELIB
export LDFLAGS="-L$HOME/jpeg/lib -L$NATIVELIB"
export MAX_CONCURRENCY=1

python3 -m pip install pillow --no-binary pillow --no-build-isolation
```

耗时约 6~10 分钟（8 核，单线程构建）。

## 实测效果

- PNG 解码：`Image.open(...).convert("RGB")` 1080×2376 约 **80 ms**，
  比内置纯 Python 解码（约 2.6 s）快 30 倍；
- `wumin_ml.read_image()` 会自动优先使用 Pillow，没有 Pillow 时回退内置解码器。

## 注意

- 大包编译请用 `setsid nohup bash -lc "..." &` 起独立进程，
  否则 App 进程变动会中断构建；
- Pillow 只依赖 jpeg + zlib；webp/tiff 等可选依赖不装也能正常用。
