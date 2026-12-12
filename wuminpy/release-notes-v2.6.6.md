WuminPy v2.6.6

紧急修复版：v2.6.4 / v2.6.5 的正式包在部分设备上打不开 UI 示例（`wumin_ui` / `wumin_ui2` 一导入就崩）。

修复

· **UI 框架在正式包里失联**：Python 通过类名反射调用 AndroidX，R8 把没有被 Java 静态引用的类裁掉了，
  报错 `ImportError: Java Class not found: androidx.lifecycle.DefaultLifecycleObserver`。
  已关闭 R8（`isMinifyEnabled = false`），`proguard-rules.pro` 的 keep 规则留作以后重新开启时的底稿。
· **用户脚本界面被 App 配色带歪**：脚本页跑在 `:ui_script` / `:ui2_script` 进程，早先跟着 App 的日/夜与背景档走深浅，
  夜间模式下被刷成深底，脚本里写死的深色文字直接看不见。现在脚本界面固定浅色基准，与 App 选什么主色/背景档无关；
  App 自己的页面照旧跟随日/夜 + 配色。

变化

· 安装包体积从 52.5 MB 增加到 67.3 MB：关闭 R8 后不再裁剪代码，属预期。

文档

· 页面外壳规范补充基类钩子表（`followsAppPalette` / `paintsPageBackground` / `reloadsOnThemeChange` 等）与脚本界面的浅色约定。
· 主题移交文档补充「用户脚本界面固定浅色」一节和对应踩坑记录。
