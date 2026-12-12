plugins {
    alias(libs.plugins.androidLibrary)
}

android {
    namespace = "com.wumin.python.bridge"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
}

dependencies {
    testImplementation(libs.junit)
    androidTestImplementation(libs.ext.junit)
    androidTestImplementation("androidx.test:runner:1.5.2")
    api(project(":runtime-shared"))
    implementation(project(":host-config"))
    api(project(":ui-kit"))

    implementation("com.github.getActivity:XXPermissions:28.0")
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.core)
    implementation(libs.recyclerview)
    implementation(libs.lifecycle.livedata.ktx)
    implementation(libs.dexmaker)
}
