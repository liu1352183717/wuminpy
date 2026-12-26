# 用 NDK 交叉编译 libwuminpy.so（arm64-v8a），配置对齐 python/src/main/c/CMakeLists.txt
#
# 说明：Gradle 不编译 C++，改过 python/src/main/c/ 之后必须重编本库。
# 本脚本用于在 Windows 主机上用 NDK 交叉编译；设备/ Linux 上请按
# docs/archive/java-py-bridge.md 用 cmake 构建。
#
# 用法：
#   powershell -File tools/build_native_so.ps1
#   powershell -File tools/build_native_so.ps1 -SourceDir D:\tmp\preA_src -Install:$false
#
# 参数 -SourceDir 可指向另一份源码目录（用于 A/B 对比：把某次提交的
# python/src/main/c 导出到临时目录再编译）。
param(
    [string]$SourceDir,                                  # 默认用仓库内的 python/src/main/c
    [string]$OutputSo,                                   # 默认输出到 jniLibs
    [string]$PythonInclude,                              # 默认 ../prefix/include/python3.14
    [string]$PythonLibDir,                               # 默认 standalone-template/jniLibs/arm64-v8a
    [string]$Ndk,                                        # 默认读 ANDROID_NDK_HOME 或自动探测
    [switch]$NoStrip,
    [switch]$Release,                                   # 不编译 diag_*/stats_*/set_gil_release 诊断入口
    [switch]$Install                                     # 显式指定才写回 jniLibs
)

$ErrorActionPreference = 'Stop'

$Root = Resolve-Path (Join-Path $PSScriptRoot '..')
$Src  = if ($SourceDir) { (Resolve-Path $SourceDir).Path } else { Join-Path $Root 'python\src\main\c' }
if (-not $PythonInclude) { $PythonInclude = Join-Path (Split-Path $Root -Parent) '..\prefix\include\python3.14' }
if (-not $PythonLibDir) { $PythonLibDir = Join-Path $Root 'standalone-template\jniLibs\arm64-v8a' }

if (-not $Ndk) {
    $Ndk = $env:ANDROID_NDK_HOME
    if (-not $Ndk -or -not (Test-Path $Ndk)) {
        $sdk = if ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else { $env:ANDROID_HOME }
        if ($sdk -and (Test-Path (Join-Path $sdk 'ndk'))) {
            $Ndk = (Get-ChildItem (Join-Path $sdk 'ndk') -Directory | Sort-Object Name -Descending |
                    Select-Object -First 1).FullName
        }
    }
}
if (-not $Ndk -or -not (Test-Path $Ndk)) { throw "找不到 NDK，请设置 ANDROID_NDK_HOME 或传 -Ndk" }
if (-not (Test-Path $PythonInclude)) { throw "找不到 Python 头文件目录: $PythonInclude" }
if (-not (Test-Path $PythonLibDir)) { throw "找不到 libpython 目录: $PythonLibDir" }

$Bin     = Join-Path $Ndk 'toolchains\llvm\prebuilt\windows-x86_64\bin'
$clang   = Join-Path $Bin 'clang.exe'
$clangPP = Join-Path $Bin 'clang++.exe'
$stripExe = Join-Path $Bin 'llvm-strip.exe'

# 与 CMakeLists.txt 保持一致
$Target = '--target=aarch64-linux-android24'
# 源码按子系统分子目录，头文件搜这些目录，源文件里的 #include "common.h"
# 等保持原样（与 CMakeLists.txt 的 include_directories 对齐）。
$Includes = @('-I', $Src)
foreach ($sub in @('core', 'convert', 'invoke', 'javabridge', 'runtime')) {
    $Includes += @('-I', (Join-Path $Src $sub))
}
$MapFile = Join-Path $Src 'wuminpy.map'
if (-not (Test-Path $MapFile)) {
    $MapFile = Join-Path $Root 'python\src\main\c\wuminpy.map'
}
if (-not (Test-Path $MapFile)) { throw "找不到导出符号表: $MapFile" }
$Flags  = @($Target, '-O3', '-flto=full', '-fPIC', '-fvisibility=hidden',
            '-g0', '-fno-ident', '-ffunction-sections', '-fdata-sections',
            "-ffile-prefix-map=$Src=wuminpy",
            "-ffile-prefix-map=$PythonInclude=python",
            '-D_FORTIFY_SOURCE=2', '-fstack-protector-strong',
            '-Wformat', '-Wformat-security', '-I', $PythonInclude) + $Includes
if (-not $Release) {
    $Flags += '-DWUMIN_BRIDGE_DIAG=1'
}
Write-Host ("诊断接口: " + $(if ($Release) { "OFF (Release)" } else { "ON (Debug)" }))

$OutDir = Join-Path $env:TEMP ('wuminpy_so_' + (Get-Date -Format 'HHmmss'))
New-Item -ItemType Directory -Force -Path $OutDir | Out-Null

$cppFiles = @('core/common.cpp',
              'convert/type_converter.cpp','convert/type_converter_primitive.cpp',
              'convert/type_converter_array.cpp','convert/type_converter_collection.cpp',
              'core/exception_handler.cpp','core/method_resolver.cpp',
              'invoke/fast_invoke.cpp','invoke/fast_invoke_args.cpp',
              'core/jni_ref.cpp','core/bound_call.cpp',
              'javabridge/javabridge_module.cpp','javabridge/javabridge_call.cpp',
              'javabridge/javabridge_field.cpp','javabridge/javabridge_bind.cpp',
              'javabridge/javabridge_subclass.cpp','javabridge/javabridge_introspect.cpp',
              'javabridge/javabridge_batch.cpp','javabridge/javabridge_array.cpp',
              'javabridge/javabridge_diag.cpp','javabridge/javabridge_callback.cpp',
              'runtime/wuminpy.cpp','runtime/wuminpy_vm.cpp','runtime/wuminpy_runner.cpp','runtime/wuminpy_stdio.cpp',
              'runtime/wuminpy_security.cpp','runtime/wuminpy_scripts.cpp')
$cFiles   = @('bridge.c','jtypes.c','proxy.c','javaerror.c','runtime.c','_debugger.c','java_imports.c')

Write-Host "源码: $Src"
Write-Host "NDK : $Ndk"
$objs = @(); $fail = 0

Write-Host '=== [1/3] C++ ==='
foreach ($f in $cppFiles) {
    # 源文件带子目录，对象名把路径分隔符换成 _，避免 Join-Path 到不存在的子目录
    $o = Join-Path $OutDir (($f -replace '[/\\]', '_') -replace '\.cpp$', '.o')
    & $clangPP @Flags -std=c++17 -w -c (Join-Path $Src $f) -o $o 2>&1 | Out-Null
    if ($LASTEXITCODE -ne 0) { Write-Host "  FAIL $f"; $fail++ } else { Write-Host "  OK   $f"; $objs += $o }
}

Write-Host '=== [2/3] Cython 生成物 (C) ==='
foreach ($f in $cFiles) {
    $o = Join-Path $OutDir (($f -replace '\.c$', '.o'))
    & $clang @Flags -std=c11 -w -c (Join-Path $Src "wumin\$f") -o $o 2>&1 | Out-Null
    if ($LASTEXITCODE -ne 0) { Write-Host "  FAIL $f"; $fail++ } else { Write-Host "  OK   $f"; $objs += $o }
}

if ($fail) { throw "$fail 个编译单元失败" }

Write-Host '=== [3/3] 链接 + strip ==='
$so = Join-Path $OutDir 'libwuminpy.so'
$linkFlags = @($Target, '-O3', '-flto=full', '-fPIC', '-shared', '-o', $so) + $objs + @(
    '-L', $PythonLibDir, '-lpython3.14', '-llog', '-ldl', '-lm',
    '-Wl,-z,relro', '-Wl,-z,now', '-Wl,-z,noexecstack',
    '-Wl,--gc-sections', '-Wl,--exclude-libs,ALL', '-Wl,--build-id=none',
    "-Wl,--version-script=$MapFile",
    '-Wl,--no-undefined', '-Wl,-soname,libwuminpy.so')
$out = & $clangPP @linkFlags 2>&1
if ($LASTEXITCODE -ne 0) {
    $out | Select-Object -First 20 | ForEach-Object { Write-Host "  $_" }
    throw '链接失败'
}
Write-Host ("  链接 OK: {0:N0} bytes" -f (Get-Item $so).Length)

if (-not $NoStrip -and (Test-Path $stripExe)) {
    & $stripExe --strip-unneeded --remove-section=.comment $so
    Write-Host ("  strip 后: {0:N0} bytes" -f (Get-Item $so).Length)
}

if ($OutputSo) {
    $destDir = Split-Path $OutputSo -Parent
    if ($destDir -and -not (Test-Path $destDir)) { New-Item -ItemType Directory -Force -Path $destDir | Out-Null }
    Copy-Item $so $OutputSo -Force
    Write-Host "已输出到: $OutputSo"
} elseif ($Install) {
    $dest = Join-Path $Root 'python\src\main\jniLibs\arm64-v8a\libwuminpy.so'
    Copy-Item $dest "$dest.bak_$(Get-Date -Format 'yyyyMMdd_HHmmss')" -Force
    Copy-Item $so $dest -Force
    Write-Host "已安装到: $dest（原文件已备份 .bak_*）"
    Write-Host '下一步: 重打 APK 并安装，或按 docs/archive/java-py-bridge.md 在设备上构建'
} else {
    Write-Host ""
    Write-Host "产物: $so"
    Write-Host "（未写回 jniLibs；加 -Install 或 -OutputSo 才会落盘）"
}
