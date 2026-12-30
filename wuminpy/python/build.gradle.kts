import com.android.build.api.variant.*
import java.security.MessageDigest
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
// 全部 Python 都按源码打包（assets/python）；唯一的二进制是原生桥接 libwuminpy.so。
// Cython 模块（wumin.bridge / proxy / jtypes / javaError）编在 .so 里，没有 .py。
val frameworkSourceDir = file("$projectDir/src/main/assets/python")
val frameworkDir = frameworkSourceDir
val frameworkPrebuilt = false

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
    // aapt 默认会忽略以下划线开头的资源目录，这里只关掉 .git 的忽略；
    // wumin.util.adapt.py / wumin.util.images.py 现在是普通源码，随 assets 一起发布。
    aaptOptions.ignoreAssetsPattern = "!.git:__pycache__:*.pyc.bak"

    sourceSets.getByName("main") {
        assets.excludes.addAll(
            listOf(
                "python/wumin/**",
                "python/lib/libc++_shared.so",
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
    implementation(libs.androidx.swiperefreshlayout)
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
        // These packages live under python/lib/python3.14; drop the duplicate source-tree copies.
        delete(File(mergedPythonDir, "wumin"))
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
                    exclude("**/__pycache__/**")
                    exclude("**/*.pyc.bak")
                    if (frameworkPrebuilt) {
                        // 发布形态：目录里只有 .pyc + 数据文件，不存在源码可泄露
                        include("**/*.pyc")
                        include("**/*.json")
                        include("**/*.typed")
                        include("**/*.txt")
                    }
                }
                if (frameworkPrebuilt) {
                    // 除桥接框架内置模块外的 wumin* 包按正常源码公开（不编译成 pyc）。
                    from(frameworkSourceDir) {
                        include("wumin/**")
                        exclude("**/__pycache__/**")
                        exclude("**/*.pyc.bak")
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
