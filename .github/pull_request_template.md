<!--
  使用说明：本模板对应 wuminpy/docs/code-review-standard.md
  - 标题格式：type(scope): 描述，例如 fix(theme): 修复夜间模式白底浅字
  - 描述里的"验证方式"必须是可复现的证据，不接受"本地跑通了"
  - 自检项未全部勾选，审查者可直接退回
-->

## 变更内容

<!-- 一句话说清改了什么。涉及多模块请按模块列点。 -->

## 动机

<!-- 为什么现在要改：修复什么问题 / 支撑什么需求 / 消除什么风险。关联 issue：#___ -->

## 验证方式

<!-- 贴证据：命令输出、测试结果、截图（UI 改动需含夜间模式前后对比）、日志片段 -->

- [ ] `./gradlew :app:assembleDebug` 通过
- [ ] `./gradlew checkRuntimeModularization` 通过
- [ ] 新增/修改逻辑的测试或验证记录：（链接/粘贴）

## 风险与回滚

| 项 | 内容 |
| --- | --- |
| 风险等级 | 高 / 中 / 低（判定依据见标准 §4） |
| 影响面 | 涉及模块、是否动到契约 / 打包 / 签名 / 预编译产物 |
| 回滚方式 | revert 本提交即可 / 需额外步骤：___ |

## 自检表

- [ ] 改动只做一件事，有效 diff ≤ 400 行（超限已拆分或说明理由）
- [ ] 无硬编码绝对路径，无 Windows-only 假设（`cmd /c`、`gradlew.bat`、反斜杠）
- [ ] 无密钥 / 口令 / jks 路径进入代码、日志或提交
- [ ] 无空 `catch`、无 `runCatching` 后当成功用、无 `!!`
- [ ] 改了 `python/src/main/c/` → 已同步更新 `jniLibs/arm64-v8a/libwuminpy.so`，并说明 NDK / CPython 版本
- [ ] 改了 C 源码或替换 `libwuminpy.so` → 已贴 `python3 tests/bridge/verify.py --mode full` 真机报告（含 brutal）
- [ ] 改了 `standalone-template` → 已刷新 `app/src/main/assets/template.apk`
- [ ] 新增逻辑有测试，或已说明为何无法测试及替代验证手段
- [ ] 新增分发分支时已按 `code-review-standard.md` §12 决策表判断：注册化 / 说明理由
- [ ] 新增公共接口或注册表时已同步 `docs/module-map.md` / `docs/standalone-runtime-architecture.md`
- [ ] 触及 template-safe 模块（`python-bridge` / `runtime-shared` / `auto` 等）→ 已贴 `checkRuntimeModularization` 结果
- [ ] 修 bug 时附带了能复现该 bug 的测试
- [ ] 注释与代码一致，注释掉的代码已删除
- [ ] 无关改动已另开 issue，未混入本 PR

## 审查者填写

- 风险等级判定：高 / 中 / 低（可改判）
- 结论：`Approve` / `Request changes`
- 遗留项：S2 及以上未修复项必须在此登记 issue 链接
