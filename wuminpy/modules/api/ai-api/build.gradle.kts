plugins {
    alias(libs.plugins.androidLibrary)
}

android {
    namespace = "com.wumin.ai.contract"
    compileSdk = 36

    defaultConfig {
        minSdk = 24
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
}

dependencies {
    api(project(":core-api"))
    api(libs.lifecycle.livedata.ktx)
}
