// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.androidLibrary) apply false
    alias(libs.plugins.kotlinAndroid) apply false
    id("io.gitlab.arturbosch.detekt") version "1.23.8"
}

// 静态检查（标准 §11 T4/M1）：单一入口扫描全部模块源码，不依赖各模块 Kotlin 插件，
// 关闭类型解析以保持速度；存量违规由 baseline 冻结，新增违规才失败。
detekt {
    buildUponDefaultConfig = true
    config.setFrom(files("config/detekt/detekt.yml"))
    baseline = file("config/detekt/baseline.xml")
    parallel = true
    source.setFrom(
        fileTree(projectDir) {
            include("**/src/main/java/**/*.kt", "**/src/main/kotlin/**/*.kt", "tools/**/*.kts")
            exclude("**/build/**")
        }
    )
}

val andResGuardCli by configurations.creating

dependencies {
    andResGuardCli("com.tencent.mm:AndResGuard-gradle-plugin:1.2.21")
    // 格式类规则（原 ktlint 能力）：随 detekt 一起跑，可被 baseline 冻结
    detektPlugins("io.gitlab.arturbosch.detekt:detekt-formatting:1.23.8")
}

val compileResGuardRunner = tasks.register<JavaCompile>("compileResGuardRunner") {
    group = "apkbuilder"
    description = "Compile the local AndResGuard runner wrapper."

    source = fileTree(layout.projectDirectory.dir("tools/resguard-runner/src/main/java")) {
        include("**/*.java")
    }
    classpath = andResGuardCli
    destinationDirectory.set(layout.buildDirectory.dir("resguard-runner/classes"))
    sourceCompatibility = JavaVersion.VERSION_1_8.toString()
    targetCompatibility = JavaVersion.VERSION_1_8.toString()
}

abstract class CheckTemplateRuntimeBoundaryTask : DefaultTask() {
    @get:javax.inject.Inject
    abstract val execOperations: org.gradle.process.ExecOperations

    @TaskAction
    fun check() {
        // host-config 是基础配置模块（模板经 :automation/:plugin-api 的公共面使用它），
        // 不属于宿主运行时，故不列入禁止项；真正要守的是 :ai/:python/:core/:auto-inspector 这些宿主实现。
        val forbidden = setOf(
            "project :ai",
            "project :ai-api",
            "project :auto-inspector",
            "project :python",
            "project :core",
            "project :core-api"
        )
        val allowed = "project :automation"
        val output = java.io.ByteArrayOutputStream()
        // 跨平台：Windows 用 gradlew.bat（Gradle 会自行经 cmd 执行批处理），其余用 sh gradlew
        val isWindows = System.getProperty("os.name").orEmpty().lowercase().contains("win")
        // 用 compileClasspath 而非 runtimeClasspath：implementation 依赖在运行时必然传递进来
        // （模板确实要打包 :python-bridge 及其依赖），真正要守的是**编译期契约不泄漏宿主模块**。
        // 用 runtimeClasspath 会让本检查恒定失败，等于没有门禁。
        val configName = "debugCompileClasspath"
        execOperations.exec {
            workingDir(project.rootProject.projectDir)
            if (isWindows) {
                // 批处理必须经 cmd 执行，且用绝对路径：直接 commandLine("gradlew.bat")
                // 在 Windows 上 CreateProcess 会因 blocked executable 策略恒失败；
                // 而 cmd /c gradlew.bat 依赖当前目录搜索，NoDefaultCurrentDirectoryInExePath=1
                // 的环境里同样找不到（EXIT=1），门禁等于没有。
                val gradlew = java.io.File(project.rootProject.projectDir, "gradlew.bat").absolutePath
                commandLine("cmd", "/c", gradlew, ":standalone-template:dependencies",
                    "--configuration", configName, "--console=plain")
            } else {
                commandLine("sh", "gradlew", ":standalone-template:dependencies",
                    "--configuration", configName, "--console=plain")
            }
            standardOutput = output
        }
        val raw = output.toString(Charsets.UTF_8.name())
        // 去掉 "> Configure project :python" 这类进度行：它们不是依赖边，
        // 却含子串 "project :python"，会把门禁判成假阳性。
        val text = raw.lineSequence().filterNot { it.trimStart().startsWith(">") }.joinToString("\n")
        val hits = forbidden.filter { module ->
            Regex("""(?m)(^|\s)${Regex.escape(module)}(\s|$)""").containsMatchIn(text)
        }
        if (hits.isNotEmpty()) {
            throw GradleException("standalone template must not depend on: ${hits.joinToString()}")
        }
        if (!text.contains(allowed)) {
            throw GradleException("standalone template must include accessibility operation runtime: $allowed")
        }
    }
}

/**
 * 业务层边界门禁：feature 模块只许依赖 api 面（core-api/host-config/python-api/ai-api/plugin-api/ui-kit），
 * 不得依赖 runtime/实现模块或其它域的实现。存量违规登记在 config/gate/business-boundary-allow.txt，
 * 迁移阶段逐条删除；新增违规立即失败。
 */
abstract class CheckBusinessLayerBoundaryTask : DefaultTask() {
    private val allowedApis = setOf("core-api", "host-config", "python-api", "ai-api", "plugin-api", "automation", "ui-kit")

    @TaskAction
    fun check() {
        val allowFile = project.file("config/gate/business-boundary-allow.txt")
        val allowList = if (allowFile.exists()) {
            allowFile.readLines()
                .map { it.substringBefore('#').trim() }
                .filter { it.isNotEmpty() }
                .toSet()
        } else {
            emptySet()
        }

        val violations = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        project.subprojects
            .filter { it.projectDir.parentFile?.name == "feature" }
            .sortedBy { it.name }
            .forEach { p ->
                // 读实际声明，覆盖变体、compileOnly、runtimeOnly 和版本目录别名。
                p.configurations.asSequence()
                    .filterNot { it.name.contains("test", ignoreCase = true) }
                    .flatMap { it.dependencies.withType(ProjectDependency::class.java).asSequence() }
                    .map { it.path.removePrefix(":") }
                    .filterNot { it in allowedApis || it == p.name }
                    .distinct()
                    .forEach { target ->
                        val edge = "${p.name} -> $target"
                        seen += edge
                        if (edge !in allowList) {
                            violations += "${p.path} 违规依赖 :$target（${p.buildFile.relativeTo(project.projectDir)}）"
                        }
                    }
                // 第二条规则：feature 源码不得直接 import Python 实现类，只能经 api 面。
                val directImport = Regex("""(?m)^\s*import\s+com\.wumin\.python\.ScriptManager\b""")
                p.projectDir.resolve("src").walkTopDown()
                    .filter { it.isFile && (it.extension == "java" || it.extension == "kt") }
                    .forEach { f ->
                        if (directImport.containsMatchIn(f.readText())) {
                            violations += "${f.relativeTo(project.projectDir)} 直接 import com.wumin.python.ScriptManager" +
                                "（应改用 com.wumin.python.api.PythonExec + AppServices）"
                        }
                    }
            }

        if (violations.isNotEmpty()) {
            throw GradleException(
                "业务层边界违规：feature 只许依赖 api 面（${allowedApis.joinToString("/")}）\n" +
                    violations.joinToString("\n") +
                    "\n存量违规请登记到 config/gate/business-boundary-allow.txt，并在迁移中逐步消除。"
            )
        }
        val stale = allowList - seen
        if (stale.isNotEmpty()) {
            logger.warn("业务层基线已过期（可从 allow 文件删除）：${stale.joinToString(", ")}")
        }
    }
}

/**
 * 宿主页面统一继承 BaseHostActivity，插件与独立 APK 使用自己的页面体系。
 * 页面自行修改系统栏颜色会覆盖效果层的渐变背景。
 */
abstract class CheckPageShellTask : DefaultTask() {
    private val activityParent = Regex(
        """\bclass\s+(\w+)\s*(?:\([^{};]*?\)\s*)?(?:extends\s+|:\s*)(?:[\w.]+\.)?(\w*Activity)\b"""
    )

    @TaskAction
    fun check() {
        val violations = mutableListOf<String>()

        // 状态栏/导航栏颜色只许 ui-kit 基类与效果层写；页面里再自己 set 一次，
        // 两个来源就会互相覆盖，「同色不接缝」随执行顺序漂移。
        val shellOwners = setOf("BaseHostActivity.java", "EffectManager.java")
        val barWrite = Regex("""set(Status|Navigation)BarColor""")
        project.rootDir.walkTopDown()
            .filter { it.isFile && (it.extension == "java" || it.extension == "kt") }
            .filter { it.path.replace('\\', '/').contains("/src/main/") }
            .filter { !it.path.replace('\\', '/').contains("/build/") }
            .sortedBy { it.path }
            .forEach { f ->
                val path = f.relativeTo(project.rootDir).invariantSeparatorsPath
                val source = f.readText()
                if (path.startsWith("app/") || path.startsWith("modules/")) {
                    for (match in activityParent.findAll(source)) {
                        val (name, parent) = match.destructured
                        // PythonUIActivity 本身继承 BaseHostActivity；只放行宿主悬浮调试那个
                        // 只换清单主题、不加页面行为的子类（按路径收紧，不开放给其它页面）。
                        val allowedHostBase = parent == "BaseHostActivity" ||
                            (parent == "PythonUIActivity" &&
                                path == "app/src/main/java/com/wumin/virtualui/FloatingPythonUiActivity.java")
                        if (!allowedHostBase &&
                            path != "modules/base/ui-kit/src/main/java/com/wumin/core/ui/BaseHostActivity.java"
                        ) {
                            violations += "$path 中 $name 直接继承 $parent，请继承 BaseHostActivity"
                        }
                    }
                }
                if (f.name !in shellOwners && barWrite.containsMatchIn(source)) {
                    violations += "${f.relativeTo(project.rootDir)} 自己改状态栏/导航栏颜色" +
                        "（只许 com.wumin.core.ui.BaseHostActivity 统一处理）"
                }
            }
        if (violations.isNotEmpty()) {
            throw GradleException(
                "页面外壳违规：Activity 继承 / 状态栏着色\n" +
                    violations.joinToString("\n") +
                    "\n新页面请继承 BaseHostActivity（:ui-kit），见 docs/page-shell.md。"
            )
        }
    }
}

val checkPageShell = tasks.register<CheckPageShellTask>("checkPageShell") {
    group = "verification"
    description = "Check host Activity parents and system bar colors."
}

/**
 * 颜色门禁：界面颜色只许来自 res/values/palette.xml（及 values-night），
 * 源码里再直写 Color.parseColor("#...") / 0xFF...... 就会和主题色脱钩。
 * 存量登记在 config/gate/hardcoded-colors-allow.txt（路径 + 字面量），迁移中逐条删除。
 */
abstract class CheckNoHardcodedColorsTask : DefaultTask() {
    private val literal = Regex("""Color\.parseColor\("#[0-9A-Fa-f]{6,8}"\)|0x[0-9A-Fa-f]{8}""")

    @TaskAction
    fun check() {
        val allowFile = project.file("config/gate/hardcoded-colors-allow.txt")
        val allow = if (allowFile.exists()) {
            allowFile.readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.toSet()
        } else emptySet()
        val violations = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        project.rootDir.walkTopDown()
            .filter { it.isFile && (it.extension == "java" || it.extension == "kt") }
            .filter { it.path.replace('\\', '/').contains("/src/main/") }
            .filter { !it.path.replace('\\', '/').contains("/build/") }
            .filter { !it.path.replace('\\', '/').contains("/plugins/") }
            .sortedBy { it.path }
            .forEach { f ->
                val rel = f.relativeTo(project.rootDir).path.replace('\\', '/')
                literal.findAll(f.readText()).map { it.value }.forEach { v ->
                    val key = "$rel\t$v"
                    seen += key
                    if (key !in allow) violations += "$rel 直写颜色 $v"
                }
            }
        if (violations.isNotEmpty()) {
            throw GradleException(
                "颜色违规：界面颜色请用 @color/palette_*（res/values/palette.xml）\n" +
                    violations.joinToString("\n") +
                    "\n存量请登记到 config/gate/hardcoded-colors-allow.txt 并逐步消除。"
            )
        }
        val stale = allow - seen
        if (stale.isNotEmpty()) {
            logger.warn("颜色基线已过期（可从 allow 文件删除）：${stale.take(5).joinToString(", ")} ...")
        }
    }
}

val checkNoHardcodedColors = tasks.register<CheckNoHardcodedColorsTask>("checkNoHardcodedColors") {
    group = "verification"
    description = "Verify UI colors come from palette resources instead of literals."
}
val checkStructure = tasks.register<Exec>("checkStructure") {
    group = "verification"
    description = "Verify module dependencies, Python packaging, UI exports and regression suites."
    commandLine("python", "-B", "tools/structure_gate.py")
}
val checkBusinessLayerBoundary = tasks.register<CheckBusinessLayerBoundaryTask>("checkBusinessLayerBoundary") {
    group = "verification"
    description = "Verify feature modules depend only on api-layer modules."
}

val checkPackagingPolicy = tasks.register<Exec>("checkPackagingPolicy") {
    group = "verification"
    description = "Verify standalone packaging policy examples reject host-only packages."
    commandLine("python", "tools/check_packaging_policy.py")
}

val checkTemplateRuntimeBoundary = tasks.register<CheckTemplateRuntimeBoundaryTask>("checkTemplateRuntimeBoundary") {
    group = "verification"
    description = "Verify the single template includes :auto but excludes host-only runtimes."
}

val checkReleasePolicy = tasks.register("checkReleasePolicy") {
    group = "verification"
    description = "Keep release builds compatible with Python class-name reflection."
    doLast {
        for (path in listOf(":app", ":standalone-template")) {
            val android = project(path).extensions.getByType<com.android.build.api.dsl.ApplicationExtension>()
            check(!android.buildTypes.getByName("release").isMinifyEnabled) {
                "$path release 必须关闭 R8，Python 按原始类名加载 Android 类"
            }
        }
    }
}

val checkDesign = tasks.register("checkDesign") {
    group = "verification"
    description = "Verify architecture, page and theme rules, packaging and release policy."
    dependsOn(checkPackagingPolicy, checkTemplateRuntimeBoundary, checkBusinessLayerBoundary, checkPageShell,
        checkNoHardcodedColors, checkStructure, checkReleasePolicy)
}

tasks.register("checkRuntimeModularization") {
    group = "verification"
    description = "Compatibility entry point for the project design checks."
    dependsOn(checkDesign)
}

val checkUiHost = tasks.register<Exec>("checkUiHost") {
    group = "verification"
    commandLine("python", "-B", "-m", "unittest", "discover", "-s", "tests/ui", "-p", "test_*.py")
}

val checkPythonEntry = tasks.register<Exec>("checkPythonEntry") {
    group = "verification"
    description = "Check embedded Python entry, cancellation and exit semantics on the host."
    commandLine("python", "-B", "tests/runtime/test_entry.py")
}

val checkHostRegression = tasks.register<Exec>("checkHostRegression") {
    group = "verification"
    description = "Run host-only UI and gate regression tests."
    dependsOn(checkUiHost, checkPythonEntry)
    commandLine("python", "-B", "tools/test_development_gates.py")
}

val checkWorkingChanges = tasks.register<Exec>("checkWorkingChanges") {
    group = "verification"
    commandLine("python", "-B", "tools/quality_gate.py", "--changed")
}

val checkSourceQuality = tasks.register<Exec>("checkSourceQuality") {
    group = "verification"
    description = "Check production Kotlin in all modules and run the full source quality gate."
    dependsOn(tasks.named("detekt"))
    commandLine("python", "-B", "tools/quality_gate.py", "--all")
}

tasks.register("checkDevelopment") {
    group = "verification"
    description = "Check working changes, host tests and project design before review."
    dependsOn(checkDesign, checkHostRegression, checkSourceQuality, checkWorkingChanges)
}

allprojects {
    tasks.matching { it.name == "check" }.configureEach {
        dependsOn(checkDesign, checkHostRegression, checkSourceQuality)
    }
}

tasks.register<JavaExec>("resguardAppRelease") {
    group = "apkbuilder"
    description = "Obfuscate app release APK resources with AndResGuard CLI."
    dependsOn(":app:assembleRelease", compileResGuardRunner)

    classpath = files(compileResGuardRunner.flatMap { it.destinationDirectory }) + andResGuardCli
    mainClass.set("com.wumin.tools.ResGuardRunner")
    args(
        layout.projectDirectory.file("app/build/outputs/apk/release/app-release-unsigned.apk").asFile.absolutePath,
        layout.projectDirectory.dir("app/build/outputs/resguard/release").asFile.absolutePath
    )
}

tasks.register("printAndResGuardClasspath") {
    group = "apkbuilder"
    description = "Print resolved AndResGuard classpath for diagnostics."
    doLast {
        andResGuardCli.resolve().forEach { println(it.absolutePath) }
    }
}

val copyTemplateApk = tasks.register<Copy>("copyTemplateApk") {
    group = "apkbuilder"
    description = "Copy the latest standalone-template APK into app assets for local packing."
    dependsOn(":standalone-template:assembleRelease")

    from(layout.projectDirectory.file("standalone-template/build/outputs/apk/release/standalone-template-release.apk"))
    into(layout.projectDirectory.dir("app/src/main/assets"))
    rename { "template.apk" }
}

tasks.register("refreshTemplateApk") {
    group = "apkbuilder"
    description = "Build standalone-template and copy the latest APK into app assets for local packing."
    dependsOn(copyTemplateApk)
}

tasks.register("ensureTemplateApk") {
    group = "apkbuilder"
    description = "Generate template.apk only when it is missing (avoids rebuilding it on every build)."
    onlyIf {
        !rootProject.layout.projectDirectory
            .file("app/src/main/assets/template.apk").asFile.exists()
    }
    dependsOn(copyTemplateApk)
}

project(":app") {
    plugins.withId("com.android.application") {
        tasks.named("preBuild") {
            dependsOn(rootProject.tasks.named("ensureTemplateApk"))
        }
        afterEvaluate {
            tasks.matching { it.name.matches(Regex("merge.*Assets")) }.configureEach {
                dependsOn(rootProject.tasks.named("refreshTemplateApk"))
                doLast {
                    val variantName = name
                        .removePrefix("merge")
                        .removeSuffix("Assets")
                        .replaceFirstChar(Char::lowercase)
                    val mergedPythonDir = layout.buildDirectory
                        .dir("intermediates/assets/$variantName/$name/python")
                        .get()
                        .asFile

                    // Wumin packages are shipped under python/lib/python3.14/wumin only.
                    delete(file("$mergedPythonDir/wumin"))
                    // Inspect merged assets, including examples supplied by library modules.
                    val stray = fileTree(mergedPythonDir.parentFile) {
                        include("**/__pycache__/**", "example/**/*.pyc", "**/*.pyc.bak")
                    }.files.firstOrNull()
                    check(stray == null) { "Desktop Python cache leaked into Android assets: $stray" }
                }
            }
        }
    }
}

// ===== 桥接基准 / 压力测试（需要设备在线且 App 的 MCP 服务已开启）=====
// ./gradlew benchBridge         跑一轮微基准，写到 tests/bridge/.bench/last.json
// ./gradlew benchBridgeCheck    跑基准 + 与签入基线比对（回归门禁）
// ./gradlew stressBridge        并发回调 + STRONG 压力
val bridgePython: String = (project.findProperty("bridgePython") as String?) ?: "python"

tasks.register<Exec>("benchBridge") {
    group = "verification"
    description = "桥接微基准（下发到 App 内嵌解释器，需 adb 设备 + MCP）"
    workingDir = file("tests/bridge")
    commandLine(bridgePython, "run_bench.py")
}

tasks.register<Exec>("benchBridgeCheck") {
    group = "verification"
    dependsOn("benchBridge")
    description = "桥接基准回归门禁：与 tests/bridge/bench_baseline.json 比较"
    workingDir = file("tests/bridge")
    commandLine(bridgePython, "check_bench_regression.py",
            "--current", ".bench/last.json")
}

tasks.register<Exec>("stressBridge") {
    group = "verification"
    description = "桥接压力：10 万次并发回调 + 5000 个 JNI 原生引用"
    workingDir = file("tests/bridge")
    commandLine(bridgePython, "run_stress.py")
}
