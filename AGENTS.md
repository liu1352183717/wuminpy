
### 页面外壳（page shell）

新加的 Activity 一律继承 `com.wumin.core.ui.BasePageActivity`（`:ui-kit`）；终端 `ScriptTerminalActivity`、脚本宿主 `PythonUIActivity` / `PythonUI2Activity` 仍继承 `BasePageActivity`，但必须覆写 `paintsPageBackground()` 返回 false（自己画满屏）。
门禁：`./gradlew checkPageShell`（已接入 `check`）。`BaseEffectActivity` 已于 2026-12-12 并入 `BasePageActivity` 并删除。详见 [wuminpy/docs/page-shell.md](wuminpy/docs/page-shell.md)。