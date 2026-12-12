plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.example.plugin.installedhello"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.example.plugin.installedhello"
        minSdk = 26
        targetSdk = 34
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
    implementation(project(":plugin-sdk"))
}
