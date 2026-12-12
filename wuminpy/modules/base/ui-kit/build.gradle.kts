plugins {
    alias(libs.plugins.androidLibrary)
}

android {
    namespace = "com.wumin.core.ui"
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
    api(project(":host-config"))
    implementation(libs.material)
    implementation(libs.core.ktx)
}