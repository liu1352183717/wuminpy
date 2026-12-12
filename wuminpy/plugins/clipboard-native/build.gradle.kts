plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.example.plugin.clipboard"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.example.plugin.clipboard"
        minSdk = 26
        versionCode = 1
        versionName = "1.0.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
}

dependencies {
    // implementation (not compileOnly) — installed APK plugins run in their
    // own process and MUST bundle the SDK classes.
    implementation(project(":plugin-sdk"))
}
