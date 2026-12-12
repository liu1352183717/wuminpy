plugins {

    id("com.android.application")
}

android {
    namespace = "com.wumin.scriptapp"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.wumin.script"
        minSdk = 26
        // Keep standalone script runtime behavior aligned with the host app.
        @Suppress("ExpiredTargetSdkVersion")
        targetSdk = 28
        versionCode = (System.currentTimeMillis() / 1000 / 60).toInt()
        versionName = "1.0"

        ndk {
            abiFilters += "arm64-v8a"
        }
    }


    // Template runtime lives here: manifest, app metadata, default script,
    // runtime activities/resources. Native Python libraries are injected by
    // ApkBuilder from the host APK when producing the final standalone APK.
    androidResources {
        additionalParameters += listOf("--auto-add-overlay")
    }



    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            // The template is only an intermediate APK. ApkBuilder re-signs the
            // final generated app after injecting script assets.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }

}

dependencies {
    implementation(project(":plugin-api"))
    implementation(project(":python-bridge"))
    implementation(project(":host-config"))
    implementation(project(":plugin-runtime"))
    implementation(project(":runtime-shared"))
    implementation(project(":automation"))
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.core)
    implementation(libs.recyclerview)
    implementation(libs.material)
}
