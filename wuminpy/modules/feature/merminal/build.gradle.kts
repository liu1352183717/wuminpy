import com.android.build.gradle.tasks.MergeSourceSetFolders

plugins {
    alias(libs.plugins.androidLibrary)
    alias(libs.plugins.kotlinAndroid)
}


android {
    namespace = "com.wumin.merminal"
    compileSdk = 36

    defaultConfig {
        minSdk = 24

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
//        externalNativeBuild {
//            cmake {
//                cppFlags += "arm64-v8a"
//            }
//        }
        ndk {
//            abiFilters.add("x86_64")
            abiFilters.add("arm64-v8a")
        }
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
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    kotlinOptions {
        jvmTarget = "1.8"
    }
    buildFeatures {
        compose = true
    }
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.1"
    }

    sourceSets.getByName("main") {
        // 终端运行时包（busybox 全家桶 + 字体 + share）体量大且是预编译产物，
        // 放在 prebuilt/ 下受版本管理；src/main/assets 只留给本地临时产物，
        // 这样公开仓 clone 下来就能构建，也不会出现"被 gitignore 挡掉的二进制"。
        assets.setSrcDirs(listOf("prebuilt/assets"))
        assets.excludes.addAll(
            listOf(
                "**/__pycache__/**",
                "**/*.pyc",
                "**/*.pyo",
                "coreutils/share/**",
                "share/cmake-*/Help/**",
                "share/vim/**",
                "share/emacs/**",
                "share/bash-completion/**",
                "share/aclocal/**"
            )
        )
    }

}

tasks.withType<MergeSourceSetFolders>().configureEach {
    doLast {
        val variantName = name
            .removePrefix("merge")
            .removeSuffix("Assets")
            .replaceFirstChar(Char::lowercase)
        val mergedAssetsDir = layout.buildDirectory
            .dir("intermediates/assets/$variantName/$name")
            .get()
            .asFile

        delete(
            File(mergedAssetsDir, "coreutils/share"),
            File(mergedAssetsDir, "share/cmake-4.3/Help"),
            File(mergedAssetsDir, "share/vim"),
            File(mergedAssetsDir, "share/emacs"),
            File(mergedAssetsDir, "share/bash-completion"),
            File(mergedAssetsDir, "share/aclocal")
        )
    }
}


dependencies {
    implementation(project(":host-config"))
    api(project(":ui-kit"))
    implementation(project(":core-api"))
    implementation(project(":runtime-shared"))
    implementation(project(":terminal"))

    implementation(libs.androidx.material.icons.core)

    implementation(libs.core.ktx)
    implementation(libs.lifecycle.runtime.ktx)
    implementation(libs.activity.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.ui)
    implementation(libs.ui.graphics)
    implementation(libs.ui.tooling.preview)
    implementation(libs.material3)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.ui.test.junit4)
    debugImplementation(libs.ui.tooling)
    debugImplementation(libs.ui.test.manifest)
}
