# WuminPy 项目文档

本目录记录当前项目的架构、模块职责、Python 运行时、独立 APK 打包流程和开发维护规则。

## 阅读顺序

1. [项目总览](project-overview.md)
2. [模块地图](module-map.md)
3. [架构演进（v1.0 → 2.6.4）](架构演进.md)
4. [Python 运行时架构](python-runtime.md)
5. [独立 APK 打包流程](apk-builder.md)
6. [Python API 与 wumin_ui](python-api.md)
7. [开发维护指南](development-guide.md)
8. [代码审查标准（含 §12 模式决策表）](code-review-standard.md)
9. [设计模式实施计划](design-patterns-plan.md)

## 业务域重构（2026-12，一次性收敛）

- [业务域重构设计（8 域 + 边界门禁 + tools 索引）](superpowers/specs/2026-12-10-business-domain-refactor-design.md)
- [重构实施计划](superpowers/plans/2026-12-10-business-domain-refactor.md)
- [重构审查与验证报告](review-restructure/README.md)（合并了标准审查、规格比对、构建/真机验证三份子报告）
- 门禁基线：config/gate/business-boundary-allow.txt（边界例外白名单，加白必须写明理由）
## 面向使用者

- [使用手册](使用手册.md)
- [版本历史](版本历史.md)
- [操作录制](操作录制.md)
- [性能基线](性能基线.md)

## 已有专题文档

- [架构演进（v1.0 → 2.6.4）](架构演进.md)
- [界面设计规范 v0.1（token / 组件 / 页面改造顺序）](design-system.md)
- [编辑器文件抽屉 → BottomSheet 改造方案](editor-drawer-bottomsheet-plan.md)
- [界面效果系统（玻璃 / 可扩展主题效果）设计方案](effect-system-plan.md)
- [独立运行时架构](standalone-runtime-architecture.md)
- [重构路线图](refactor-roadmap.md)
- [设计模式实施计划](design-patterns-plan.md)
- [后续优化计划（第二轮）](optimization-plan-phase2.md)
- [运行时模块化方案](runtime_modularization_plan.md)
- [插件开发](PLUGIN_DEVELOPMENT.md)
- [插件合并协议](plugin-merge-protocol.md)
- [桥接框架梳理报告](bridge-architecture-report.md)

## 常用命令

```powershell
.\gradlew.bat :app:assembleDebug
.\gradlew.bat refreshTemplateApk
```

`app` 构建前会自动依赖 `refreshTemplateApk`，正常开发通常只需要运行 `:app:assembleDebug`。

> `aapt2` 覆盖路径与机器相关，不要写进入库的 `gradle.properties`。需要覆盖的机器配置到
> `~/.gradle/gradle.properties`，或用 `-Pandroid.aapt2FromMavenOverride=/path/to/aapt2` 单次传入。

## 离线文档站

```bash
python3 tools/build_docs.py   # 生成 docs/site/index.html（单文件，无依赖）
```
复制到手机后用浏览器打开即可。
