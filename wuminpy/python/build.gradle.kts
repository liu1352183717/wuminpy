import com.android.build.api.variant.*
import kotlin.math.max
import com.android.build.api.variant.Variant  // 新增导入

import com.android.build.gradle.tasks.MergeSourceSetFolders

plugins {
    alias(libs.plugins.androidLibrary)
    alias(libs.plugins.kotlinAndroid)
}



val ANDROID_DIR = file("../..")
val PYTHON_DIR = ANDROID_DIR.parentFile!!
val PYTHON_CROSS_DIR = file("$PYTHON_DIR/cross-build")
val inSourceTree = (
        ANDROID_DIR.name == "Android" && file("$PYTHON_DIR/pyconfig.h.in").exists()
        )

val KNOWN_ABIS = mapOf(
    "aarch64-linux-android" to "arm64-v8a",
    "x86_64-linux-android" to "x86_64",
)

// Discover prefixes.
val prefixes = ArrayList<File>()
if (inSourceTree) {
    for ((triplet, _) in KNOWN_ABIS.entries) {
        val prefix = file("$PYTHON_CROSS_DIR/$triplet/prefix")
        if (prefix.exists()) {
            prefixes.add(prefix)
        }
    }
} else {
    // Testbed is inside a release package.
    val prefix = file("$ANDROID_DIR/prefix")
    if (prefix.exists()) {
        prefixes.add(prefix)
    }
}
if (prefixes.isEmpty()) {
    throw GradleException(
        "No Android prefixes found: see README.md for testing instructions"
    )
}

// Detect Python versions and ABIs.
lateinit var pythonVersion: String
var abis = HashMap<File, String>()
for ((i, prefix) in prefixes.withIndex()) {
    val libDir = file("$prefix/lib")
    val version = run {
        for (filename in libDir.list()!!) {
            """python(\d+\.\d+[a-z]*)""".toRegex().matchEntire(filename)?.let {
                return@run it.groupValues[1]
            }
        }
        throw GradleException("Failed to find Python version in $libDir")
    }
    if (i == 0) {
        pythonVersion = version
    } else if (pythonVersion != version) {
        throw GradleException(
            "${prefixes[0]} is Python $pythonVersion, but $prefix is Python $version"
        )
    }

    val libPythonDir = file("$libDir/python$pythonVersion")
    val triplet = run {
        for (filename in libPythonDir.list()!!) {
            """_sysconfigdata_[a-z]*_android_(.+).py""".toRegex()
                .matchEntire(filename)?.let {
                    return@run it.groupValues[1]
                }
        }
        throw GradleException("Failed to find Python triplet in $libPythonDir")
    }
    abis[prefix] = KNOWN_ABIS[triplet]!!
}


// ---------- Python 框架（wumin* 包）的打包形态 ----------
// prebuilt：只打包 .pyc（无源码可泄露），发布/公开仓库用这个；
// source  ：直接打包 .py，仅本地调试用（-Ppython.framework=source）。
val frameworkPackages = listOf(
    "wumin", "wumin_ai", "wumin_auto", "wumin_auto_inspector", "wumin_plugin",
    "wumin_ui", "wumin_ui2", "wumin_vision", "wumin_ml", "wumin_components",
    "wumin_agent", "wumin_ocr", "wumin_cv"
)
val frameworkSourceDir = file("$projectDir/src/main/assets/python")
val frameworkPrebuiltDir = file("$projectDir/prebuilt/framework")
val frameworkMode = (findProperty("python.framework") as String?)?.lowercase()
    ?: if (frameworkPrebuiltDir.isDirectory) "prebuilt" else "source"
if (frameworkMode != "source" && frameworkMode != "prebuilt") {
    throw GradleException("python.framework 只能是 source 或 prebuilt，当前是 $frameworkMode")
}
val frameworkPrebuilt = frameworkMode == "prebuilt"
val frameworkDir = if (frameworkPrebuilt) frameworkPrebuiltDir else frameworkSourceDir
if (!frameworkDir.isDirectory) {
    throw GradleException(
        "找不到 Python 框架目录 $frameworkDir。" +
            (if (frameworkPrebuilt) "先运行 tools/build_python_framework.py 生成 prebuilt 产物。" else "")
    )
}
logger.lifecycle("Python 框架打包形态：$frameworkMode（$frameworkDir）")
if (frameworkPrebuilt) {
    val manifest = File(frameworkPrebuiltDir, "MANIFEST.json")
    if (!manifest.isFile) {
        throw GradleException("prebuilt 框架缺少 MANIFEST.json：$manifest")
    }
    // 私有开发仓里源码和 prebuilt 同时存在：源码更新后必须重新编译，避免发出旧字节码
    if (frameworkSourceDir.isDirectory) {
        val newestSource = frameworkPackages
            .map { File(frameworkSourceDir, it) }
            .filter { it.isDirectory }
            .maxOfOrNull { dir ->
                dir.walkTopDown().filter { it.isFile && it.extension == "py" }
                    .maxOfOrNull { it.lastModified() } ?: 0L
            } ?: 0L
        if (newestSource > manifest.lastModified()) {
            throw GradleException(
                "框架源码比 prebuilt 产物新，拒绝用旧字节码打包。\n" +
                    "  重新生成：python tools/build_python_framework.py\n" +
                    "  或走源码：-Ppython.framework=source"
            )
        }
    }
}

android {
    val androidEnvFile = file("../../android-env.sh").absoluteFile

    namespace = "com.wumin.python"
    compileSdk = 36

    defaultConfig {
//        applicationId = "org.python.testbed"

        //noinspection WrongGradleMethod
        minSdk = androidEnvFile.useLines {
            for (line in it) {
                """ANDROID_API_LEVEL:=(\d+)""".toRegex().find(line)?.let {
                    return@useLines it.groupValues[1].toInt()
                }
            }
            throw GradleException("Failed to find API level in $androidEnvFile")
        }

//        versionCode = 1
//        versionName = "1.0"

        ndk.abiFilters.addAll(abis.values)

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Set this property to something non-empty, otherwise it'll use the default
    // list, which ignores asset directories beginning with an underscore.
    // 框架根目录的单文件模块只发 .pyc：assets.excludes 对单文件不生效（AGP 按目录裁剪），
    // 这里用 aapt 的 ignoreAssetsPattern 按文件名挡掉源码。
    aaptOptions.ignoreAssetsPattern = "!.git:wumin_adapt.py:wumin_images.py"

    sourceSets.getByName("main") {
        assets.excludes.addAll(
            listOf(
                "python/wumin/**",
                "python/wumin_ai/**",
                "python/wumin_auto/**",
                "python/wumin_auto_inspector/**",
                "python/wumin_plugin/**",
                "python/wumin_ui/**",
                "python/wumin_ui2/**",
                "python/wumin_vision/**",
                "python/wumin_ml/**",
                "python/wumin_components/**",
                "python/wumin_agent/**",
                "python/wumin_ocr/**",
                "python/wumin_cv/**",
                "python/lib/libc++_shared.so",
                "**/wumin_adapt.py",
                "**/wumin_images.py",
                "**/__pycache__/**"
            )
        )
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    kotlinOptions {
        jvmTarget = "1.8"
    }

}

dependencies {

    implementation(project(":python-bridge"))
    implementation(libs.lifecycle.livedata.ktx)

    implementation(project(":runtime-shared"))
    implementation(project(":core-api"))
    implementation(project(":host-config"))
    implementation(project(":ai-api"))
    implementation(project(":python-api"))
    implementation(project(":plugin-api"))
    implementation(project(":plugin-sdk"))
    implementation(project(":ai-core"))
    implementation(libs.dexmaker)
    testImplementation(libs.junit)

    implementation(libs.androidx.appcompat)
    implementation(files("src/lib/javassist.jar"))
    implementation(libs.androidx.lifecycle.service)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.rules)
}


tasks.withType<MergeSourceSetFolders>().configureEach {
    doLast {
        val variantName = name
            .removePrefix("merge")
            .removeSuffix("Assets")
            .replaceFirstChar(Char::lowercase)
        val mergedPythonDir = layout.buildDirectory
            .dir("intermediates/assets/$variantName/$name/python")
            .get()
            .asFile
        delete(
            File(mergedPythonDir, "wumin"),
            File(mergedPythonDir, "wumin_ai"),
            File(mergedPythonDir, "wumin_auto"),
            File(mergedPythonDir, "wumin_auto_inspector"),
            File(mergedPythonDir, "wumin_plugin"),
            File(mergedPythonDir, "wumin_ui"),
            File(mergedPythonDir, "wumin_ui2"),
            File(mergedPythonDir, "wumin_vision"),
            File(mergedPythonDir, "wumin_ml"),
            File(mergedPythonDir, "wumin_components"),
            File(mergedPythonDir, "wumin_agent"),
            File(mergedPythonDir, "wumin_ocr"),
            File(mergedPythonDir, "wumin_cv"),
            File(mergedPythonDir, "lib/libc++_shared.so")
        )
    }
}

// Create some custom tasks to copy Python and its standard library from
// elsewhere in the repository.
androidComponents.onVariants { variant ->
    val pyPlusVer = "python$pythonVersion"
    generateTask(variant, variant.sources.assets!!) {
        into("python") {
            // Include files such as pyconfig.h are used by some of the tests.
            into("include/$pyPlusVer") {
                for (prefix in prefixes) {
                    from("$prefix/include/$pyPlusVer")
                }
                duplicatesStrategy = DuplicatesStrategy.EXCLUDE
            }

            into("lib/$pyPlusVer") {
                // To aid debugging, the source directory takes priority when
                // running inside a CPython source tree.
                if (inSourceTree) {
                    from("$PYTHON_DIR/Lib")
                }
                for (prefix in prefixes) {
                    from("$prefix/lib/$pyPlusVer")
                }

                from(frameworkDir) {
                    include("wumin/**")
                    include("wumin_ai/**")
                    include("wumin_auto/**")
                    include("wumin_auto_inspector/**")
                    include("wumin_plugin/**")
                    include("wumin_ui/**")
                    include("wumin_ui2/**")
                    include("wumin_vision/**")
                    include("wumin_ml/**")
                    include("wumin_components/**")
                    include("wumin_agent/**")
                    include("wumin_ocr/**")
                    include("wumin_cv/**")
                    exclude("**/__pycache__/**")
                    exclude("**/*.pyc.bak")
                    if (frameworkPrebuilt) {
                        // 发布形态：目录里只有 .pyc + 数据文件，不存在源码可泄露
                        include("**/*.pyc")
                        include("**/*.json")
                        include("**/*.pyi")
                        include("**/*.typed")
                        include("**/*.txt")
                    }
                }

                into("site-packages") {
                    from("$projectDir/src/main/python")

                    val sitePackages = findProperty("python.sitePackages") as String?
                    if (!sitePackages.isNullOrEmpty()) {
                        if (!file(sitePackages).exists()) {
                            throw GradleException("$sitePackages does not exist")
                        }
                        from(sitePackages)
                    }
                }

                duplicatesStrategy = DuplicatesStrategy.EXCLUDE
                exclude("**/__pycache__/**")
                exclude("ensurepip/**")
                exclude("idlelib/**")
                exclude("tkinter/**")
                exclude("turtledemo/**")
                exclude("lib-dynload/_test*.so")
                exclude("lib-dynload/_ctypes_test*.so")
                exclude("lib-dynload/_xxtestfuzz*.so")
                exclude("site-packages/yapftests/**")
                exclude("site-packages/**/tests/**")
                exclude("site-packages/**/test/**")
                exclude("site-packages/debugpy/**/*.pdb")
                exclude("site-packages/debugpy/**/*.exe")
                exclude("site-packages/debugpy/**/*.pyd")
                exclude("site-packages/debugpy/**/*.dll")
                exclude("site-packages/debugpy/**/*.dylib")
                exclude("site-packages/debugpy/**/*.c")
                exclude("site-packages/debugpy/**/*.cpp")
                exclude("site-packages/debugpy/**/*.h")
                exclude("site-packages/debugpy/**/*.hpp")
                exclude("site-packages/debugpy/**/*.pyx")
                exclude("site-packages/debugpy/**/*.pxd")
            }

            // 框架根目录的单文件模块（wumin_adapt / wumin_images）也只发字节码，
            // 源码在上面的 sourceSets.excludes 里挡掉，这里放 .pyc。
            from(frameworkDir) {
                include("wumin_*.pyc")
            }

            into("cwd") {
                val cwd = findProperty("python.cwd") as String?
                if (!cwd.isNullOrEmpty()) {
                    if (!file(cwd).exists()) {
                        throw GradleException("$cwd does not exist")
                    }
                    from(cwd)
                }
            }
        }
    }

    generateTask(variant, variant.sources.jniLibs!!) {
        for ((prefix, abi) in abis.entries) {
            into(abi) {
                from("$prefix/lib")
                include("libpython*.*.so")
                include("lib*_python.so")
            }
        }
    }
}

val syncReleaseNativeLibsForTemplate = tasks.register<Sync>("syncReleaseNativeLibsForTemplate") {
    group = "apkbuilder"
    description = "Expose release Python native libraries for standalone-template packaging."
    dependsOn("copyReleaseJniLibsProjectAndLocalJars")

    from(layout.buildDirectory.dir("intermediates/library_and_local_jars_jni/release/copyReleaseJniLibsProjectAndLocalJars/jni"))
    into(layout.buildDirectory.dir("templateJniLibs/release"))
}


fun generateTask(
    variant: Variant,   directories: SourceDirectories,
    configure: GenerateTask.() -> Unit
) {
    val taskName = "generate" +
            listOf(variant.name, "Python", directories.name)
                .map { it.replaceFirstChar(Char::uppercase) }
                .joinToString("")

    directories.addGeneratedSourceDirectory(
        tasks.register<GenerateTask>(taskName) {
            into(outputDir)
            configure()
        },
        GenerateTask::outputDir)
}


// addGeneratedSourceDirectory requires the task to have a DirectoryProperty.
abstract class GenerateTask: Sync() {
    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty
}
