plugins {
    alias(libs.plugins.androidLibrary)
    alias(libs.plugins.kotlinAndroid)
}

// AI 运行时核心：任务队列桥、长期记忆、向量库、任务推送。
//
// 从 :ai（UI 模块）拆出（阶段 4）。动机：:python 的 PythonAIAgentService
// 只需要 AIAgentBridge，却不得不依赖整个 :ai —— 那是个含 ChatContentView(1716)、
// AIConfigActivity(1385) 等 4701 行 UI 的模块。拆出后 :python → :ai-core，
// 依赖面和编译时间都降下来，也不会因为 UI 改动触发 runtime 重编。
//
// **包名保持 com.wumin.ai 不变**：Python 侧按全限定名取类
//   JavaClass("com.wumin.ai.AIAgentBridge")
//   JavaClass("com.wumin.ai.AIMemoryStore")
// 所以本模块与 :ai 同包（包分裂在 Android 上合法，不用 JPMS）。
//
// 留在 :ai 的：UI 类（ChatContentView/AIConfigActivity/...）、
// AITerminalBridge 与 WebSearchBridge（依赖 merminal/网络，且只被 Python
// 字符串引用，运行时由 app 的 classpath 保证）、
// ChatHistoryManager + ChatMessage（ChatMessage 带 android.view.View 字段，属 UI 状态）。

android {
    namespace = "com.wumin.ai.core"
    compileSdk = 36

    defaultConfig {
        minSdk = 24
        targetSdk = 36
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlinOptions {
        jvmTarget = "1.8"
    }
}

dependencies {
    // AITaskPusher / ChatEvent 等契约
    api(project(":ai-api"))
    // AppConfig（Kotlin）
    implementation(project(":host-config"))
    // AppContext / LogManager
    implementation(project(":runtime-shared"))

    testImplementation(libs.junit)
}
