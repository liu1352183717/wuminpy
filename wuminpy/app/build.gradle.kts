import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlinAndroid)
}

android {
    namespace = "com.wumin.wuminpy"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.wumin.wuminpy"
        minSdk = 26
        targetSdk = 36
        // auto-increment per build；本地验证更新链路时可用 -PtestVersionCode=xxx 压到更低
        versionCode = (project.findProperty("testVersionCode") as String?)?.toInt()
            ?: (System.currentTimeMillis() / 1000 / 60).toInt()
        versionName = "3.1.0"

        // Runtime resources are copied according to these versions.
        // RUNTIME_BUNDLE_VERSION: Python stdlib, headers, coreutils, shell runtime.
        // ASSET_BUNDLE_VERSION: wumin packages, examples, certs, AI tools, skills.
        buildConfigField("int", "RUNTIME_BUNDLE_VERSION", "1")
        buildConfigField("int", "ASSET_BUNDLE_VERSION", "293")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            abiFilters += "arm64-v8a"
        }

    }

    // 1. 读取 local.properties 文件
    val localProperties = Properties().apply {
        val localPropsFile = rootProject.file("local.properties")
        if (localPropsFile.exists()) {
            load(localPropsFile.inputStream())
        }
    }

    // 2. 从 Properties 中提取值 (注意：给变量加了 prop 前缀，防止与内部属性名冲突)
    val propKeystoreFilePath = localProperties.getProperty("KEYSTORE_FILE_PATH") ?: "debug.keystore"
    val propKeystorePassword = localProperties.getProperty("KEYSTORE_PASSWORD") ?: "android"
    val propKeyAlias = localProperties.getProperty("KEY_ALIAS") ?: "AndroidDebugKey"
    val propKeyPassword = localProperties.getProperty("KEY_PASSWORD") ?: "android"

    // 3. 配置签名
    signingConfigs {
        // debug 配置默认已存在，使用 getByName 获取并覆盖配置
        getByName("debug") {
            if (localProperties.containsKey("KEYSTORE_FILE_PATH") || rootProject.file(propKeystoreFilePath).isFile) {
                storeFile = rootProject.file(propKeystoreFilePath)
                storePassword = propKeystorePassword
                keyAlias = propKeyAlias
                keyPassword = propKeyPassword
            }
            enableV1Signing = true
            enableV2Signing = true
        }

        // 如果你需要增加 release 签名配置，可以使用 create
        create("release") {
            storeFile = rootProject.file(propKeystoreFilePath)
            storePassword = propKeystorePassword
            keyAlias = propKeyAlias
            keyPassword = propKeyPassword
            enableV1Signing = true
            enableV2Signing = true
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = false
            isShrinkResources = false
        }
        // 基准/性能验证专用：release 的优化口径 + debug 签名（可覆盖安装），
        // 但 debuggable=false —— ART 对 debuggable 进程默认开 CheckJNI，
        // 实测会让 JNI 往返多出 15~20%，用它测桥接会得到偏慢的假数据。
        create("benchmark") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            isDebuggable = false
            isMinifyEnabled = false
            isShrinkResources = false
            matchingFallbacks += listOf("release")
        }
        release {
            signingConfig = signingConfigs.getByName("release")
            // 关闭 R8：Python 通过反射按类名调用 Java/AndroidX，裁剪会把
            // 没有被静态引用的类剥掉（2.6.4 的 wumin.ui 就是这样挂掉的）。
            // proguard-rules.pro 里的 keep 规则留作以后重新开启时的底稿。
            isMinifyEnabled = false
            isShrinkResources = false
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    resourcePrefix="app_"

    aaptOptions.ignoreAssetsPattern = ".git:__pycache__:*.pyc.bak"

    kotlinOptions {
        jvmTarget = "1.8"
    }

    compileOptions {
        sourceCompatibility =  JavaVersion.VERSION_1_8
        targetCompatibility =  JavaVersion.VERSION_1_8
    }
    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    lint {
        disable += "ResourceName"
        // 存量问题由 baseline 冻结（标准 §11 T4）：新增问题才失败，存量逐模块治理
        baseline = file("lint-baseline.xml")
        abortOnError = true
        warningsAsErrors = false
        checkReleaseBuilds = false
    }
}

dependencies {

    // 设备兼容框架：https://github.com/getActivity/DeviceCompat
    implementation("com.github.getActivity:DeviceCompat:2.3")
// 权限请求框架：https://github.com/getActivity/XXPermissions
    implementation("com.github.getActivity:XXPermissions:28.0")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")

    implementation(project(":python"))
    implementation(project(":python-bridge"))
    implementation(project(":merminal"))
    implementation(project(":terminal"))
    implementation(project(":codeeditor"))
    implementation(project(":core-api"))
    implementation(project(":python-api"))
    implementation(project(":host-config"))
    implementation(project(":ui-kit"))
    implementation(project(":runtime-shared"))
    implementation(project(":ai-api"))
    implementation(project(":automation"))
    
    implementation(project(":git"))
    implementation(project(":debug"))
    implementation(project(":shizuku"))
    implementation(project(":ai"))
    implementation(project(":plugin-sdk"))
    implementation(project(":plugin-api"))
    implementation(project(":plugin-runtime"))
    implementation(project(":apk-builder-core"))
// Source: https://mvnrepository.com/artifact/androidx.core/core
//    runtimeOnly("androidx.core:core:1.17.0")
    implementation(libs.appcompat)
    implementation(libs.material)
    implementation(libs.recyclerview)
    implementation(libs.constraintlayout)
    implementation(libs.lifecycle.livedata.ktx)
    implementation(libs.lifecycle.viewmodel.ktx)
    implementation(libs.navigation.fragment)
    implementation(libs.navigation.ui)
    implementation(libs.androidx.core)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.core.animation)
//    implementation(libs.androidx.swiperefreshlayout)
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    testImplementation(libs.junit)
    androidTestImplementation(libs.ext.junit)
    androidTestImplementation(libs.espresso.core)

//    androidTestImplementation(libs.espresso.core)
}
