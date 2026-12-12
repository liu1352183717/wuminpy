# WuminPy R8 rules are intentionally conservative. Python scripts, JNI,
# DexClassLoader plugins and AIDL all call into Java by stable names.

# Keep useful crash traces while still allowing obfuscation elsewhere.
-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses,EnclosingMethod
-renamesourcefileattribute SourceFile

# ===== Android entry points =====
-keep class com.wumin.wuminpy.App { *; }
# Python 侧通过 wumin.android 的 JavaClass 反查的 androidx 类型（R8 会改名，必须保留）
-keep class androidx.core.app.ActivityCompat { *; }
# Python 框架通过 JavaClass("androidx...") 反查的类型：只保留这几族，其余继续混淆。
# 必须按包保留，否则 DrawerLayout$LayoutParams 这类嵌套类会被剥掉。
-keep class androidx.drawerlayout.widget.** { *; }
-keep class androidx.recyclerview.widget.** { *; }
-keep class androidx.lifecycle.** { *; }
-keep class androidx.core.content.ContextCompat { *; }
-keep class androidx.core.content.FileProvider { *; }
-keep class androidx.core.view.ViewCompat { *; }
-keep class androidx.core.view.WindowInsetsCompat { *; }
-keep class androidx.core.app.NotificationCompat { *; }
-keep class androidx.core.app.NotificationManagerCompat { *; }
-keep class com.wumin.wuminpy.MainActivity { *; }
-keep class com.wumin.wuminpy.**Activity { *; }
-keep class com.wumin.**.*Service { *; }
-keep class com.wumin.**.*Receiver { *; }
-keep class com.wumin.**.*Provider { *; }
-keep class com.wumin.ui.PythonUIActivity { *; }

# ===== JNI / native bridge =====
-keepclasseswithmembernames class * {
    native <methods>;
}
-keep class com.wumin.python.PythonRunner { *; }
-keep class com.wumin.python.DexLoader { *; }
-keep class com.wumin.python.PythonSubclassFactory { *; }
-keep class com.wumin.python.FixedMethodMatcher { *; }

# ===== Python-visible Java bridge =====
# Python code uses JavaClass("..."), reflection and JNI helpers. Keep names.
-keep class com.wumin.python.** { *; }
-keep class com.wumin.ui.** { *; }
-keep class com.wumin.core.AppContext { *; }
-keep class com.wumin.core.ServiceRegistry { *; }
-keep class com.wumin.core.UiUtils { *; }
-keep class com.wumin.core.util.** { *; }
-keep class com.wumin.logger.** { *; }
-keep class com.wumin.auto.** { *; }
-keep class com.wumin.git.GitBridge { *; }
-keep class com.wumin.merminal.TerminalNavigationImpl { *; }
-keep class com.wumin.merminal.TerminalService { *; }
-keep class com.wumin.terminal.TerminalTcpBridge { *; }
-keep class com.wumin.debug.** { *; }

# ===== AI bridge classes called from Python/tools =====
-keep class com.wumin.ai.AIAgentBridge { *; }
-keep class com.wumin.ai.AIMemoryStore { *; }
-keep class com.wumin.ai.AITerminalBridge { *; }
-keep class com.wumin.ai.WebSearchBridge { *; }
-keep class com.wumin.ai.VectorStore { *; }
-keep class com.wumin.core.ai.** { *; }
-keep class com.wumin.ai.api.** { *; }

# ===== ApkBuilder / packaging classes =====
# Keep stable because builder internals edit manifests, sign APKs and may be
# reached from UI/profile JSON by exact class names during development.
-keep class com.wumin.wuminpy.apkbuilder.** { *; }
-keep class com.wumin.wuminpy.apkbuilder.**$* { *; }
-dontwarn com.wumin.wuminpy.apkbuilder.**

# ===== Plugin system / AIDL =====
-keep class com.wumin.wuminpy.plugin.** { *; }
-keep class com.wumin.core.plugin.** { *; }
-keep class com.wumin.plugin.sdk.** { *; }
-keep interface com.wumin.plugin.sdk.** { *; }
-keep class * extends android.os.Binder { *; }
-keep class * implements android.os.IInterface { *; }
-keep class * implements android.os.Parcelable {
    public static final android.os.Parcelable$Creator *;
}
-keepclassmembers class * implements android.os.Parcelable {
    public static final android.os.Parcelable$Creator CREATOR;
}

# Local and merged plugins are instantiated reflectively by class name and
# optional setters are invoked by name.
-keep class * implements com.wumin.plugin.sdk.IPluginHost { *; }
-keep class * extends com.wumin.plugin.sdk.AbstractPluginService { *; }
-keepclassmembers class * {
    public void setHostCallback(com.wumin.plugin.sdk.IPluginCallback);
    public void setAppContext(android.content.Context);
    public <init>();
}

# ===== WebView JavaScript bridges =====
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# ===== Reflection helpers =====
-keepclassmembers class com.wumin.python.** {
    public <init>(...);
    public *;
}
-keepclassmembers class com.wumin.ai.** {
    public <init>(...);
    public *;
}

# ===== DexMaker / runtime proxy generation =====
-dontwarn com.android.dx.**
-dontwarn com.linkedin.dexmaker.**
-keep class com.android.dx.** { *; }
-keep class com.linkedin.dexmaker.** { *; }

# ===== Third-party optional classes =====
-dontwarn org.eclipse.jgit.**
-dontwarn org.slf4j.**
-dontwarn org.bouncycastle.**
-dontwarn org.apache.commons.compress.**
-dontwarn org.tukaani.xz.**


# ===== keep all own code (added when minify was enabled 2026-12-11) =====
# Python calls Java by class name via JavaClass("com.wumin.xxx"); renaming or removal breaks it.
-keep class com.wumin.** { *; }
-keep class com.wumin.**$* { *; }
-dontwarn com.wumin.**
