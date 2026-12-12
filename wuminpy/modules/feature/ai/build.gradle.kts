plugins {
    alias(libs.plugins.androidLibrary)
    alias(libs.plugins.kotlinAndroid)
}

android {
    namespace = "com.wumin.ai"
    compileSdk = 36

    defaultConfig {
        minSdk = 24
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    kotlinOptions {
        jvmTarget = "1.8"
    }

    resourcePrefix = "ai_"
}

dependencies {
    implementation(project(":ui-kit"))
    api(project(":ai-api"))
    // 运行期核心（AIAgentBridge/AIMemoryStore/VectorStore）已拆到 :ai-core
    api(project(":ai-core"))
    implementation(project(":core-api"))
    implementation(project(":host-config"))
    implementation(project(":runtime-shared"))
    implementation(project(":merminal"))
    implementation(libs.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.recyclerview)
}
