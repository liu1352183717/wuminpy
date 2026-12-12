import java.util.Properties

plugins {
    alias(libs.plugins.androidLibrary)
}

android {
    namespace = "com.wumin.wuminpy.apkbuilder.lib"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
}

/**
 * 定位本机 build-tools 里的 apksigner.jar。
 *
 * 解析顺序：
 *   1. APKSIGNER_JAR 环境变量（显式指定，优先级最高）
 *   2. ANDROID_HOME / ANDROID_SDK_ROOT / local.properties 里的 sdk.dir
 *      下的 build-tools，取版本最高且非预览版（排除 rc/beta/alpha）的那一份
 *
 * 不要在这里写死绝对路径：仓库会被多台机器（含手机 proot）共用。
 */
fun resolveApksignerJar(): File {
    System.getenv("APKSIGNER_JAR")?.takeIf { it.isNotBlank() }?.let { return file(it) }

    val sdkDir = sequenceOf(
        System.getenv("ANDROID_HOME"),
        System.getenv("ANDROID_SDK_ROOT"),
        rootProject.file("local.properties").takeIf { it.exists() }?.let { prop ->
            Properties().apply { prop.inputStream().use { load(it) } }.getProperty("sdk.dir")
        }
    )
        .filterNotNull()
        .map { File(it) }
        .firstOrNull { it.isDirectory }
        ?: error("找不到 Android SDK：请设置 ANDROID_HOME / ANDROID_SDK_ROOT，或在 local.properties 配置 sdk.dir")

    // 把 "36.0.0" 归一化成可字典序比较的定长串，避免 36.1.0 排到 36.0.0 前面
    fun versionKey(name: String): String {
        val parts = name.split('.').map { it.toIntOrNull() ?: 0 }
        return (parts + List(maxOf(0, 4 - parts.size)) { 0 })
            .take(4)
            .joinToString(".") { it.toString().padStart(3, '0') }
    }

    return sdkDir.resolve("build-tools").listFiles()
        ?.filter { it.isDirectory && !it.name.contains('-') }
        ?.sortedWith(compareByDescending<File> { versionKey(it.name) })
        ?.map { it.resolve("lib/apksigner.jar") }
        ?.firstOrNull { it.exists() }
        ?: error(
            "在 ${sdkDir.resolve("build-tools")} 下找不到 lib/apksigner.jar；" +
                "请安装 build-tools，或用 APKSIGNER_JAR 环境变量指定路径"
        )
}

dependencies {
    testImplementation(libs.junit)
    implementation(project(":runtime-shared"))
    implementation(project(":plugin-api"))
    implementation(project(":python-bridge"))
    implementation("org.apache.commons:commons-compress:1.26.0")
    implementation("org.tukaani:xz:1.9")
    implementation("org.bouncycastle:bcpkix-jdk15to18:1.68")
    implementation("org.bouncycastle:bcprov-jdk15to18:1.68")
    // apksigner 从本机 Android build-tools 引用，路径在构建时解析（见 resolveApksignerJar）。
    implementation(files(resolveApksignerJar()))
}
