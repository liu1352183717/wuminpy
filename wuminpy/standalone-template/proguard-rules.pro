# Standalone generated APK template. Keep names used by the manifest,
# JNI, Python JavaClass("..."), DexClassLoader plugins and AIDL.

-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses,EnclosingMethod
-renamesourcefileattribute SourceFile

# ===== Template application and activities =====
-keep class com.wumin.scriptapp.ApkOwnApp { *; }
-keep class com.wumin.scriptapp.ScriptLaunchActivity { *; }
-keep class com.wumin.scriptapp.ScriptTerminalActivity { *; }
-keep class com.wumin.scriptapp.ScriptUIActivity { *; }
-keep class com.wumin.scriptapp.CrashLogActivity { *; }
-keep class com.wumin.scriptapp.CrashHandler { *; }
-keep class com.wumin.scriptapp.PythonEnv { *; }

# ===== JNI / Python runtime bridge =====
-keepclasseswithmembernames class * {
    native <methods>;
}
-keep class com.wumin.python.** { *; }
-keep class com.wumin.ui.** { *; }

# ===== Shared runtime visible to Python/template code =====
-keep class com.wumin.core.AppContext { *; }
-keep class com.wumin.core.ServiceRegistry { *; }
-keep class com.wumin.core.UiUtils { *; }
-keep class com.wumin.core.util.** { *; }
-keep class com.wumin.logger.** { *; }

# ===== Template-safe automation runtime =====
-keep class com.wumin.auto.** { *; }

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

# Merged/local plugins may be instantiated reflectively by class name.
-keep class * implements com.wumin.plugin.sdk.IPluginHost { *; }
-keep class * extends com.wumin.plugin.sdk.AbstractPluginService { *; }
-keepclassmembers class * {
    public void setHostCallback(com.wumin.plugin.sdk.IPluginCallback);
    public void setAppContext(android.content.Context);
    public <init>();
}

# ===== Dynamic proxy generation =====
-dontwarn com.android.dx.**
-dontwarn com.linkedin.dexmaker.**
-keep class com.android.dx.** { *; }
-keep class com.linkedin.dexmaker.** { *; }

# Python 框架通过 JavaClass("androidx...") 反查的类型：只保留这几族，其余继续混淆。
# 必须按包保留，否则 DrawerLayout$LayoutParams 这类嵌套类会被剥掉。
-keep class androidx.drawerlayout.widget.** { *; }
-keep class androidx.recyclerview.widget.** { *; }
-keep class androidx.lifecycle.** { *; }
