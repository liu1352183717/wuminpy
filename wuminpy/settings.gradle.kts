pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }

        maven("https://maven.aliyun.com/repository/public/")
        maven("https://maven.aliyun.com/repository/google/")
        maven("https://maven.aliyun.com/repository/gradle-plugin/")

        // 备用镜像源
        maven("https://mirrors.huaweicloud.com/repository/maven/")

        mavenCentral()
        gradlePluginPortal()

        maven("https://jitpack.io")

    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
//    repositoriesMode.set(RepositoriesMode.PREFER_PROJECT) // 允许子项目添加仓库

    // 将 FAIL_ON_PROJECT_REPOS 改为下面这一行
//    repositoriesMode.set(RepositoriesMode.PREFER_SETTINGS)
    repositories {

        // JitPack 必须先于国内镜像：镜像对 com.github.* 会返回残缺 POM（artifact 仍 404），
        // 一旦被镜像"认领"，Gradle 不会再回退到后面的仓库，导致 :python-bridge 等模块编译失败。
        maven("https://jitpack.io") {
            content { includeGroupByRegex("com\\.github\\..*") }
        }

        maven("https://maven.aliyun.com/repository/public/")
        maven("https://maven.aliyun.com/repository/google/")
        maven("https://maven.aliyun.com/repository/gradle-plugin/")

        // 备用镜像源
        maven("https://mirrors.huaweicloud.com/repository/maven/")

        google()
        mavenCentral()

    }
}

rootProject.name = "wuminpy"

// ============================================================================
// 模块分组
// ----------------------------------------------------------------------------
// 磁盘按「层」组织到 modules/<layer>/，但 Gradle 模块路径保持扁平（:模块名），
// 用 projectDir 重定向实现 —— 好处是所有 project(":xxx") 引用一个字都不用改。
//
// 分层（上层可依赖下层，反向禁止）：
//   api/      契约层  —— 纯接口/数据类，零实现
//   base/     基础层  —— 共享工具与宿主配置
//   runtime/  能力层  —— 插件运行时、自动化引擎
//   bridge/   桥接层  —— Java 桥接、插件开发 SDK
//   feature/  功能层  —— 面向用户功能的模块
//
// 留在仓库根目录的模块及原因：
//   :app                主应用（Gradle 惯例，也是唯一聚合全部模块者）
//   :python             CPython 宿主 —— build.gradle.kts 第 14、84 行用
//                       "../.." 依赖目录深度，移动会改变 inSourceTree 判定，
//                       留到阶段 5（拆 python）时一并改成 rootProject 相对路径
//   :plugins:*          插件示例，本身已是独立子目录结构
//   :standalone-template 独立打包模板（不依赖 app，产物要单独出）
// ============================================================================

/** 声明一个移入 modules/<层>/ 的模块：模块路径不变，只重定向磁盘目录。 */
fun relocated(name: String, dir: String) {
    include(":$name")
    project(":$name").projectDir = file(dir)
}

// ---- api/ 契约层 ----
relocated("core-api",   "modules/api/core-api")
relocated("ai-api",     "modules/api/ai-api")
relocated("plugin-api", "modules/api/plugin-api")
relocated("python-api", "modules/api/python-api")

// ---- base/ 基础层 ----
relocated("runtime-shared", "modules/base/runtime-shared")
relocated("host-config",    "modules/base/host-config")
relocated("ui-kit",         "modules/base/ui-kit")

// ---- runtime/ 能力层 ----
relocated("plugin-runtime", "modules/runtime/plugin-runtime")
relocated("automation",     "modules/runtime/automation")

relocated("ai-core",        "modules/runtime/ai-core")

// ---- bridge/ 桥接与 SDK ----
relocated("python-bridge", "modules/bridge/python-bridge")
relocated("plugin-sdk",    "modules/bridge/plugin-sdk")

// ---- feature/ 功能层 ----
relocated("ai",               "modules/feature/ai")
relocated("codeeditor",       "modules/feature/codeeditor")
relocated("merminal",         "modules/feature/merminal")
relocated("terminal",         "modules/feature/terminal")
relocated("apk-builder-core", "modules/feature/apk-builder-core")
relocated("git",              "modules/feature/git")
relocated("debug",            "modules/feature/debug")
relocated("shizuku",          "modules/feature/shizuku")

// ---- 根目录模块 ----
include(":app")
include(":python")
include(":standalone-template")

// ---- 插件示例（自有子目录结构）----
include(":plugins:local-apk-hello")
include(":plugins:installed-apk-hello")
include(":plugins:sysinfo")
include(":plugins:clipboard-native")
include(":plugins:network-tool")
