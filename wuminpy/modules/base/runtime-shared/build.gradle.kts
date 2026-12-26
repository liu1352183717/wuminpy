plugins {
    alias(libs.plugins.androidLibrary)
    // TerminalTcpBridge 是 Kotlin；本模块现在也承载它
    alias(libs.plugins.kotlinAndroid)
}

android {
    namespace = "com.wumin.runtime.shared"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    kotlinOptions {
        // 与 Java target 保持一致：不显式设置会默认 21，报 Unknown Kotlin JVM target
        jvmTarget = "1.8"
    }
}

dependencies {
    testImplementation(libs.junit)
    testImplementation("org.json:json:20240303")
    implementation(project(":core-api"))
    api(libs.lifecycle.livedata.ktx)
    // NotificationFacade / ServiceNotificationCenter 要用 NotificationCompat 和主题属性取色
    implementation(libs.appcompat)
}
