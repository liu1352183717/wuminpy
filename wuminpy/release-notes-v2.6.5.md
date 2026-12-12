# WuminPy v2.6.5

修复 2.6.4 的一个严重问题：在 Android 上跑 Python UI（`wumin_ui` / `wumin_ui2`）会直接失败，报

```
ImportError: Java Class not found: androidx.lifecycle.DefaultLifecycleObserver
```

## 原因

框架的 Python 侧是按类名反查 Java/AndroidX 类型的（`JavaClass("androidx...")`），
这些类在 Java 代码里没有静态引用，release 构建开着 R8 时被当成无用代码裁掉了，
运行时自然找不到。

## 修复

- **release 关闭 R8**（`isMinifyEnabled=false`、`isShrinkResources=false`）。
  功能优先：先把 Python UI 跑通，混淆留到后面用 keep 规则逐步收敛。
- 更新流程：点「下载更新」跳到系统「安装未知应用」设置页后返回，
  会直接续接安装已经下载好的包，不用再下载一遍。

## 说明

- 因为不再裁剪，APK 从 52.5 MB 变成约 64 MB。
- 框架仍只发 `.pyc`，C 源码不随包发布，随包二进制已剥符号表。

## 安装

下载下面的 APK 覆盖安装即可（需同签名，旧版本数据保留）。

---

完整变更：<https://github.com/liu1352183717/wuminpy/commits/master>
