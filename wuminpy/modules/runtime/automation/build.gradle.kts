plugins {
    alias(libs.plugins.androidLibrary)
    alias(libs.plugins.kotlinAndroid)
}


android {
    namespace = "com.wumin.automation"
    compileSdk = 36

    defaultConfig {
//        applicationId = "com.wumin.auto"
        minSdk = 26
//        versionCode = 1
//        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlinOptions {
        jvmTarget = "1.8"
    }

    sourceSets {
        getByName("main") {
            res.setSrcDirs(listOf("src/main/res-runtime"))
        }
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
//    compileOptions {
//        sourceCompatibility = JavaVersion.VERSION_1_8
//        targetCompatibility = JavaVersion.VERSION_1_8
//    }
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.1"
    }


}

dependencies {
    implementation(libs.material)
    implementation(project(":ui-kit"))
    implementation(project(":host-config"))
    implementation(project(":runtime-shared"))
    // —— 以下为原 :agent / :trigger 的依赖（P3 合并后并入本模块）——
    implementation(project(":core-api"))
    implementation(project(":ai-api"))
    implementation(project(":plugin-api"))
    implementation(project(":python-api"))
    implementation(project(":terminal"))
    // 平台特例：automation 承载 agent 运行时，需要 python 宿主（py_ui 双端对齐、ScriptProcessPool、inline session）
    implementation(project(":python"))
    // AgentServer 用 NanoHTTPD 暴露本机 MCP 端口
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    testImplementation(libs.junit)
    // 单测里 org.json 是 android.jar stub，需真实实现才能测 JSON 逻辑
    testImplementation("org.json:json:20240303")
    androidTestImplementation(libs.ext.junit)
    androidTestImplementation(libs.espresso.core)
}
