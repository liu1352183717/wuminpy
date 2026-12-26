package com.wumin.core

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import java.io.File

/**
 * 全局配置管理类（单例）
 */
object AppConfig {

    private const val PREFS_NAME = "wuminpy_settings"
    private lateinit var prefs: SharedPreferences
    private lateinit var appContext: Context  // 保存应用上下文

    // 配置键名常量
    const val KEY_LSP_SERVER = "lsp_server"
    const val KEY_LSP_ENABLED = "lsp_enabled"
    const val KEY_LSP_PYCODESTYLE = "lsp_pycodestyle"
    const val KEY_LSP_PYFLAKES = "lsp_pyflakes"
    const val KEY_LSP_MCCABE = "lsp_mccabe"
    const val KEY_LSP_PYLINT = "lsp_pylint"
    const val KEY_LSP_AUTOPEP8 = "lsp_autopep8"
    const val KEY_LSP_YAPF = "lsp_yapf"
    const val KEY_LSP_BLACK = "lsp_black"
    const val KEY_PIP_MIRROR = "pip_mirror"
    const val KEY_LOG_MAX_COUNT = "log_max_count"
    const val KEY_LOG_FILE_SIZE = "log_file_size"
    const val KEY_LOG_FILE_COUNT = "log_file_count"
    const val KEY_LOG_FILE_PATH = "log_file_path"
    const val KEY_LOG_SHOW_INTERNAL = "log_show_internal"
    const val KEY_SCRIPT_PATH = "script_path"


    // ========== 权限与主题等配置 ==========
    const val KEY_PERMISSION_OVERLAY = "permission_overlay"
    const val KEY_PERMISSION_STORAGE = "permission_storage"
    const val KEY_PERMISSION_ACCESSI="permission_accessi"
    const val KEY_PERMISSION_FOREGROUND = "permission_foreground"
    const val KEY_FLOT_ENABLED = "flot_enabled"
    const val KEY_NOTIFI_ENABLED = "notifi_enabled"
    const val KEY_BATTERY_OPTIMIZATIONS = "battery_optimizations"
    const val KEY_BACKGROUND_POPUP = "background_popup"

    // 默认值
    private const val DEFAULT_LSP_SERVER = "ws://127.0.0.1:8765"
    private const val DEFAULT_LSP_ENABLED = false
    private const val DEFAULT_PIP_MIRROR = "https://pypi.org/simple"
    private const val DEFAULT_LOG_MAX_COUNT = 4000
    private const val DEFAULT_LOG_FILE_SIZE = 2048 // KB
    private const val DEFAULT_LOG_FILE_COUNT = 5
    private const val DEFAULT_LOG_FILE_PATH = "/sdcard/home"
    private const val DEFAULT_LOG_SHOW_INTERNAL = false
    private const val DEFAULT_SCRIPT_PATH = "/storage/emulated/0/PYScripts"

    //主题
    private val KEY_THEME_MODE = "theme_mode"
    private const val MODE_FOLLOW_SYSTEM: Int = -1 // 跟随系统
    private const val MODE_LIGHT: Int = 0 // 日间模式
    private const val MODE_DARK: Int = 1 // 夜间模式
    private const val DEFAULT_THEME_MODE: Int = MODE_FOLLOW_SYSTEM

    // 动态默认路径函数
    private fun getDefaultLogFilePath(): String = File(appContext.filesDir, "home").absolutePath

    /**
     * 初始化，在 Application 中调用
     */
    @JvmStatic
    fun init(context: Context) {
        appContext = context.applicationContext
        prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    var themeMode: Int
        get() = prefs.getInt(KEY_THEME_MODE, DEFAULT_THEME_MODE)
        set(value) = prefs.edit { putInt(KEY_THEME_MODE, value) }

    // 界面效果（玻璃等），见 docs/archive/effect-system-plan.md。
    // 效果与日夜正交：日夜走资源限定符，效果走 ThemeOverlay。
    private const val KEY_EFFECT_ID = "effect_id"
    private const val DEFAULT_EFFECT_ID = "default"

    var effectId: String
        get() = prefs.getString(KEY_EFFECT_ID, DEFAULT_EFFECT_ID) ?: DEFAULT_EFFECT_ID
        set(value) = prefs.edit { putString(KEY_EFFECT_ID, value) }

    var batteryOptimizations: Boolean
        get() = prefs.getBoolean(KEY_BATTERY_OPTIMIZATIONS, false)
        set(value) = prefs.edit { putBoolean(KEY_BATTERY_OPTIMIZATIONS, value) }

    var backgroundPopup: Boolean
        get() = prefs.getBoolean(KEY_BACKGROUND_POPUP, false)
        set(value) = prefs.edit { putBoolean(KEY_BACKGROUND_POPUP, value) }

    var permissionOverlay: Boolean
        get() = prefs.getBoolean(KEY_PERMISSION_OVERLAY, false)
        set(value) = prefs.edit { putBoolean(KEY_PERMISSION_OVERLAY, value) }

    var permissionStorage: Boolean
        get() = prefs.getBoolean(KEY_PERMISSION_STORAGE, false)
        set(value) = prefs.edit { putBoolean(KEY_PERMISSION_STORAGE, value) }

    var permissionAccessi: Boolean
        get() = prefs.getBoolean(KEY_PERMISSION_ACCESSI, false)
        set(value) = prefs.edit { putBoolean(KEY_PERMISSION_ACCESSI, value) }

    var permissionForeground: Boolean
        get() = prefs.getBoolean(KEY_PERMISSION_FOREGROUND, false)
        set(value) = prefs.edit { putBoolean(KEY_PERMISSION_FOREGROUND, value) }

    var flotEnabled: Boolean
        get() = prefs.getBoolean(KEY_FLOT_ENABLED, false)
        set(value) = prefs.edit { putBoolean(KEY_FLOT_ENABLED, value) }

    var notifiEnabled: Boolean
        get() = prefs.getBoolean(KEY_NOTIFI_ENABLED, false)
        set(value) = prefs.edit { putBoolean(KEY_NOTIFI_ENABLED, value) }

    // ========== LSP 相关 ==========
    var lspServer: String
        get() = prefs.getString(KEY_LSP_SERVER, DEFAULT_LSP_SERVER) ?: DEFAULT_LSP_SERVER
        set(value) = prefs.edit { putString(KEY_LSP_SERVER, value) }

    var lspEnabled: Boolean
        get() = prefs.getBoolean(KEY_LSP_ENABLED, DEFAULT_LSP_ENABLED)
        set(value) = prefs.edit { putBoolean(KEY_LSP_ENABLED, value) }

    // LSP 插件开关 — 默认只开轻量 in-process linter，subprocess 类默认关闭
    var lspPycodestyle: Boolean
        get() = prefs.getBoolean(KEY_LSP_PYCODESTYLE, true)
        set(value) = prefs.edit { putBoolean(KEY_LSP_PYCODESTYLE, value) }

    var lspPyflakes: Boolean
        get() = prefs.getBoolean(KEY_LSP_PYFLAKES, true)
        set(value) = prefs.edit { putBoolean(KEY_LSP_PYFLAKES, value) }

    var lspMccabe: Boolean
        get() = prefs.getBoolean(KEY_LSP_MCCABE, true)
        set(value) = prefs.edit { putBoolean(KEY_LSP_MCCABE, value) }

    var lspPylint: Boolean
        get() = prefs.getBoolean(KEY_LSP_PYLINT, false)
        set(value) = prefs.edit { putBoolean(KEY_LSP_PYLINT, value) }

    var lspAutopep8: Boolean
        get() = prefs.getBoolean(KEY_LSP_AUTOPEP8, false)
        set(value) = prefs.edit { putBoolean(KEY_LSP_AUTOPEP8, value) }

    var lspYapf: Boolean
        get() = prefs.getBoolean(KEY_LSP_YAPF, false)
        set(value) = prefs.edit { putBoolean(KEY_LSP_YAPF, value) }

    var lspBlack: Boolean
        get() = prefs.getBoolean(KEY_LSP_BLACK, false)
        set(value) = prefs.edit { putBoolean(KEY_LSP_BLACK, value) }

    /**
     * 将 LSP 插件配置序列化为 JSON，传递给 JS 端。
     */
    fun getLspPluginSettingsJson(): String {
        return buildString {
            append("{")
            append("\"pycodestyle\":{\"enabled\":$lspPycodestyle},")
            append("\"pyflakes\":{\"enabled\":$lspPyflakes},")
            append("\"mccabe\":{\"enabled\":$lspMccabe},")
            append("\"pylint\":{\"enabled\":$lspPylint},")
            append("\"autopep8\":{\"enabled\":$lspAutopep8},")
            append("\"yapf\":{\"enabled\":$lspYapf},")
            append("\"black\":{\"enabled\":$lspBlack}")
            append("}")
        }
    }

    // ========== pip 镜像 ==========
    var pipMirror: String
        get() = prefs.getString(KEY_PIP_MIRROR, DEFAULT_PIP_MIRROR) ?: DEFAULT_PIP_MIRROR
        set(value) = prefs.edit { putString(KEY_PIP_MIRROR, value) }

    // ========== 日志配置 ==========
    var logMaxCount: Int
        get() = prefs.getInt(KEY_LOG_MAX_COUNT, DEFAULT_LOG_MAX_COUNT)
        set(value) = prefs.edit { putInt(KEY_LOG_MAX_COUNT, value) }

    var logFileSizeKB: Int
        get() = prefs.getInt(KEY_LOG_FILE_SIZE, DEFAULT_LOG_FILE_SIZE)
        set(value) = prefs.edit { putInt(KEY_LOG_FILE_SIZE, value) }

    var logFileCount: Int
        get() = prefs.getInt(KEY_LOG_FILE_COUNT, DEFAULT_LOG_FILE_COUNT)
        set(value) = prefs.edit { putInt(KEY_LOG_FILE_COUNT, value) }

    // 修改属性
    var logFilePath: String
        get() = prefs.getString(KEY_LOG_FILE_PATH, getDefaultLogFilePath())
            ?: getDefaultLogFilePath()
        set(value) = prefs.edit { putString(KEY_LOG_FILE_PATH, value) }

    var logShowInternal: Boolean
        get() = prefs.getBoolean(KEY_LOG_SHOW_INTERNAL, DEFAULT_LOG_SHOW_INTERNAL)
        set(value) = prefs.edit { putBoolean(KEY_LOG_SHOW_INTERNAL, value) }

    // ========== 脚本路径 ==========
    var scriptPath: String
        get() = normalizeScriptPath(
            if (::prefs.isInitialized) {
                prefs.getString(KEY_SCRIPT_PATH, DEFAULT_SCRIPT_PATH)
            } else {
                DEFAULT_SCRIPT_PATH
            }
        )
        set(value) {
            if (::prefs.isInitialized) {
                prefs.edit { putString(KEY_SCRIPT_PATH, normalizeScriptPath(value)) }
            }
        }

    @JvmStatic
    fun getDefaultScriptPath(): String = DEFAULT_SCRIPT_PATH

    @JvmStatic
    fun normalizeScriptPath(value: String?): String {
        var path = value?.trim().orEmpty()
        if (path.isEmpty()) path = DEFAULT_SCRIPT_PATH
        while (path.length > 1 && (path.endsWith("/") || path.endsWith(File.separator))) {
            path = path.dropLast(1)
        }
        return path
    }

    @JvmStatic
    fun getScriptDirPath(): String = scriptPath

    @JvmStatic
    fun getScriptDirFile(): File = File(scriptPath)

    @JvmStatic
    fun ensureScriptDir(): File {
        val dir = getScriptDirFile()
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    @JvmStatic
    fun getInternalExampleDirFile(): File = File(appContext.filesDir, "usr/example")

    @JvmStatic
    fun ensureInternalExampleDir(): File {
        val dir = getInternalExampleDirFile()
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    // ========== 通用方法 ==========
    /**
     * 获取所有配置（用于调试或导出）
     */
    fun getAll(): Map<String, *> = prefs.all

    /**
     * 清除所有配置
     */
    fun clear() = prefs.edit().clear().apply()
}
