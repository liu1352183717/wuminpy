package com.wumin.merminal

import com.wumin.terminal.AbiDetector
import android.content.Context
import android.content.res.AssetManager
import com.wumin.logger.AppLog
import android.os.Build
import androidx.annotation.RequiresApi
import java.nio.file.Files
import com.wumin.core.util.ConfigManager
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

/**
 * 终端环境配置工具类
 * 创建类似 Termux 的目录结构和 Bash 环境
 */
object TerminalSetupHelper {

    // 核心目录名称
    const val DIR_HOME = "home"
    const val DIR_USR = "usr"
    const val DIR_USR_BIN = "usr/bin"
    const val DIR_USR_ETC = "usr/etc"
    const val DIR_USR_INCLUDE = "usr/include"
    const val DIR_USR_LIB = "usr/lib"
    const val DIR_USR_SHARE = "usr/share"
    const val DIR_USR_TMP = "usr/tmp"
    const val DIR_USR_VAR = "usr/var"
    const val DIR_USR_LOG = "usr/log"
    const val DIR_USR_LIBEXEC = "usr/libexec"
    const val DIR_USR_EXAMPLE = "usr/example"

    // 配置文件
    const val FILE_BASH = "bash"
    const val FILE_BASHRC = ".bashrc"
    const val FILE_PROFILE = ".profile"
    const val FILE_INPUTRC = ".inputrc"
    const val FILE_VIMRC = ".vimrc"
    const val FILE_BASHPROFILE = ".bash_profile"

    /**
     * 完整的终端环境配置数据类
     */
    data class TerminalEnvironment(
        val homeDir: String,
        val path: String,
        val shellPath: String,
        val environmentVars: Map<String, String>
    )

    /**
     * 初始化完整的终端环境（类似 Termux）
     *
     * @param context 应用上下文
     * @param copyBashFromAssets 是否从 assets 复制 bash 二进制文件
     * @return 配置好的环境变量 Map
     */
    @JvmStatic
    fun setupTerminalEnvironment(context: Context): TerminalEnvironment {
        val filesDir = context.filesDir.absolutePath
        // 确保 terminfo 文件在 bash 启动前就位
        setupTerminfo(context)
        val env = buildEnvironmentMap(context)

        // 确保配置文件存在并包含正确的设置
        createInputConfig(context)  // 总是更新 .inputrc
        createBashConfig(context)   // 总是更新 .bashrc

        return TerminalEnvironment(
            homeDir = "$filesDir/$DIR_HOME",
            shellPath = "$filesDir/$DIR_USR_BIN/bash",
            path = env["PATH"] ?: "$filesDir/$DIR_USR_BIN",
            environmentVars = env
        )
    }

    /**
     * 构建环境变量 Map
     */
    @JvmStatic
    fun buildEnvironmentMap(context: Context): Map<String, String> {
        val prefix = context.filesDir.absolutePath
        val nativeLibrary = context.applicationInfo.nativeLibraryDir
        val homeDir = "$prefix/$DIR_HOME"
        val usrDir = "$prefix/$DIR_USR"
        val interceptorSo = "$usrDir/bin/exec_interceptor"

        val env = mutableMapOf(
            "HOME" to homeDir,
            "PWD" to homeDir,
            "PREFIX" to prefix,                     // 新增：拦截器依赖
            "PATH" to "$usrDir/bin",                 // 新增：命令搜索路径
            "LD_LIBRARY_PATH" to "$usrDir/lib:$nativeLibrary",      // 新增：动态库路径
            "TMPDIR" to "$usrDir/tmp",              // 可选
            // 关键：INPUTRC 必须在 shell 启动时设置，否则 bash/readline 不会加载 .inputrc
            "INPUTRC" to "$homeDir/.inputrc",
            // 终端类型，确保正确的终端功能
            "TERM" to "xterm-256color",
            // terminfo 数据库路径，让 bash/readline 能找到终端能力（cursor_up 等），防止长命令显示 '<'
            "TERMINFO" to "$usrDir/share/terminfo",
            // TERMCAP 后备方案：如果 bash 是 termcap-based 编译（非 ncurses），直接提供终端能力定义
            // \E 是字面量反斜杠+E（termcap 解析器会转为 ESC），^J/^H 是 Ctrl+J/Ctrl+H
            "TERMCAP" to (
                "xterm-256color|minimal xterm with cursor_up:" +
                "am:co#80:li#24:" +
                "up=\\E[A:do=^J:le=^H:nd=\\E[C:" +
                "cm=\\E[%i%d;%dH:ce=\\E[K:" +
                "cl=\\E[H\\E[J:ho=\\E[H:"
            ),
            "LANG" to "C.UTF-8",
            "LC_ALL" to "C.UTF-8"
        )

        // 如果拦截器文件存在，预加载它
        val interceptorFile = File(interceptorSo)
        if (interceptorFile.exists()) {
            env["LD_PRELOAD"] = interceptorSo
        }

        return env
    }

    /**
     * 将 assets/coreutils/ 下的子目录（bin、lib、libexec 等）递归复制到 files/usr/
     */
    @JvmStatic
    fun unzipCoreutils(context: Context) {
        val assetBase = "coreutils"
        val subdirs = listOf("bin", "lib", "libexec")
        val targetBase = File(context.filesDir, "usr")
        targetBase.mkdirs()

        subdirs.forEach { subdir ->
            val assetPath = "$assetBase/$subdir"
            val targetSubPath = "usr/$subdir"  // 相对路径，如 "usr/bin"
            copyAssetsDirectory(context, assetPath, targetSubPath)
        }

        setExecutable(File(context.filesDir, DIR_USR_BIN))
        setExecutable(File(context.filesDir, DIR_USR_LIBEXEC))
    }

    @JvmStatic
    fun setExecutable(dir: File) {
        if (!dir.exists()) return
        dir.listFiles()?.forEach { file ->
            if (file.isFile) {
                file.setExecutable(true, false)
            } else if (file.isDirectory) {
                setExecutable(file)
            }
        }
    }

    /**
     * 复制单个 asset 文件
     */
    private fun shouldSkipAsset(assetPath: String): Boolean {
        val name = assetPath.substringAfterLast('/')
        // 保留包内直接发布的 .pyc，跳过开发环境缓存。
        return name == "__pycache__" || name.endsWith(".pyo")
    }

    private fun streamsEqual(assetManager: AssetManager, assetPath: String, destFile: File): Boolean {
        if (!destFile.isFile) return false
        try {
            assetManager.open(assetPath).use { assetInput ->
                val assetSize = assetInput.available().toLong()
                if (assetSize >= 0 && destFile.length() != assetSize) return false

                FileInputStream(destFile).use { fileInput ->
                    val assetBuffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    val fileBuffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val assetRead = assetInput.read(assetBuffer)
                        val fileRead = fileInput.read(fileBuffer)
                        if (assetRead != fileRead) return false
                        if (assetRead == -1) return true
                        for (i in 0 until assetRead) {
                            if (assetBuffer[i] != fileBuffer[i]) return false
                        }
                    }
                }
            }
        } catch (e: IOException) {
            return false
        }
    }

    private fun copyAssetFile(assetManager: AssetManager, assetPath: String, destFile: File) {
        if (shouldSkipAsset(assetPath) || streamsEqual(assetManager, assetPath, destFile)) {
            return
        }
        destFile.parentFile?.mkdirs()
        assetManager.open(assetPath).use { input ->
            FileOutputStream(destFile).use { output ->
                input.copyTo(output)
            }
        }
    }

    /**
     * 从 Assets 复制可执行文件（支持 ABI 子目录）
     *
     * 目录结构：
     * assets/
     *   bin/
     *     arm64-v8a/
     *       bash
     *       busybox
     *     armeabi-v7a/
     *       bash
     *       busybox
     *     x86_64/
     *       ...
     *
     * 复制到：files/usr/bin/
     */
    @JvmStatic
    fun copyExecutableFromAssets(
        context: Context, assetName: String,           // 文件名，如 "bash"
        destName: String = assetName, // 目标文件名，默认相同
        abiSpecific: Boolean = true   // 是否从 ABI 子目录读取
    ): Boolean = copyExecutable(context, assetName, destName, if (abiSpecific) AbiDetector.getCurrentAbi() else null)

    private fun copyExecutable(context: Context, assetName: String, destName: String, abi: String?): Boolean {
        return try {
            val assetManager = context.assets
            val destDir = File(context.filesDir, DIR_USR_BIN)
            destDir.mkdirs()

            val destFile = File(destDir, destName)

            // 确定源文件路径
            val assetPath = if (abi != null) "bin/$abi/$assetName" else "bin/$assetName"

            // 检查 ABI 特定路径是否存在，不存在则尝试通用路径
            val inputStream = try {
                assetManager.open(assetPath)
            } catch (e: IOException) {
                // 尝试通用路径（不带 ABI）
                if (abi != null) {
                    val fallbackPath = "bin/$assetName"
                    assetManager.open(fallbackPath)
                } else {
                    throw e
                }
            }

            inputStream.use { input ->
                FileOutputStream(destFile).use { output ->
                    input.copyTo(output)
                }
            }

            // 设置可执行权限（所有用户可执行）
            val success = destFile.setExecutable(true, false)
            if (!success) {
                // 尝试使用 Runtime 设置权限
                try {
                    Runtime.getRuntime().exec(arrayOf("chmod", "755", destFile.absolutePath))
                } catch (e: Exception) {
                    AppLog.e("wuminpy", "chmod failed for ${destFile.name}: ${e.message}", e)
                }
            }

            true
        } catch (e: IOException) {
            AppLog.e("wuminpy", "copy executable failed: ${e.message}", e)
            false
        }
    }

    /**
     * 复制整个 ABI 目录的所有可执行文件
     *
     * @param context 应用上下文
     * @param abi 指定的 ABI，null 则自动检测当前设备 ABI
     * @return 成功复制的文件列表
     */
    @JvmStatic
    fun copyAllBinariesFromAssets(
        context: Context, abi: String? = null
    ): List<String> {
        val targetAbi = abi ?: AbiDetector.getCurrentAbi()
        val useNativeBusybox = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            File(context.applicationInfo.nativeLibraryDir, "libbusybox.so").isFile
        val copied = linkedSetOf<String>()
        try {
            val binaries = context.assets.list("bin/$targetAbi").orEmpty()
            for (name in binaries) {
                if (shouldSkipAsset(name) || (name == "busybox" && useNativeBusybox)) continue
                if (copyExecutable(context, name, name, targetAbi)) copied.add(name)
            }
            copyCommonTools(context, copied, useNativeBusybox)
        } catch (error: IOException) {
            AppLog.e("wuminpy", "copy binary assets failed", error)
        }
        return copied.toList()
    }

    private fun copyCommonTools(context: Context, copied: MutableSet<String>, useNativeBusybox: Boolean) {
        for (name in context.assets.list("bin").orEmpty()) {
            val reserved = name in copied || (name == "busybox" && useNativeBusybox)
            if (reserved || name.contains('-') || shouldSkipAsset(name)) continue
            if (copyExecutable(context, name, name, null)) copied.add(name)
        }
    }


    /**
     * 检查指定 ABI 的二进制文件是否存在
     */
    @JvmStatic
    fun hasAbiBinaries(context: Context, abi: String? = null): Boolean {
        val targetAbi = abi ?: AbiDetector.getCurrentAbi()
        return try {
            val files = context.assets.list("bin/$targetAbi")
            !files.isNullOrEmpty()
        } catch (e: IOException) {
            false
        }
    }

    /**
     * 获取可用的 ABI 列表（assets 中存在对应目录的）
     */
    @JvmStatic
    fun getAvailableAbisInAssets(context: Context): List<String> {
        return try {
            context.assets.list("bin")?.filter { abi ->
                // 检查是否是 ABI 目录（包含 - 或已知 ABI 名称）
                abi in listOf(
                    "arm64-v8a", "armeabi-v7a", "x86_64", "x86"
                ) || context.assets.list("bin/$abi")?.isNotEmpty() == true
            } ?: emptyList()
        } catch (e: IOException) {
            emptyList()
        }
    }


    /**
     * 复制 Python 库和头文件到 usr 目录
     *
     * assets 结构：
     * assets/
     *   python/
     *     lib/      -> files/usr/lib/
     *     include/  -> files/usr/include/
     */
    @JvmStatic
    fun copyPythonLibraries(context: Context): Boolean {
        return try {
            copyAssetsDirectory(context, "python/lib", DIR_USR_LIB)
            copyAssetsDirectory(context, "python/include", DIR_USR_INCLUDE)
            true
        } catch (e: Exception) {
            AppLog.e("wuminpy", "copy python libraries failed: ${e.message}", e)
            false
        }
    }

    /**
     * 递归复制 assets 中的目录到 filesDir 下的目标目录
     * @param assetDir assets 中的源目录（如 "python/lib"）
     * @param destDir 相对于 filesDir 的目标目录（如 "usr/lib"）
     */
    @JvmStatic
    fun copyAssetsDirectory(context: Context, assetDir: String, destDir: String): Boolean {
        val assetManager = context.assets
        val destFile = File(context.filesDir, destDir)
        return try {
            if (!destFile.exists()) destFile.mkdirs()
            val items = assetManager.list(assetDir) ?: return false
            var copied = true
            items.forEach { item ->
                if (shouldSkipAsset(item)) return@forEach
                val fullAssetPath = "$assetDir/$item"
                val itemDest = File(destFile, item)
                val subItems = assetManager.list(fullAssetPath)
                if (subItems.isNullOrEmpty()) {
                    // 是文件
                    copyAssetFile(assetManager, fullAssetPath, itemDest)
                } else {
                    // 是目录，递归
                    copied = copyAssetsDirectory(context, fullAssetPath, "$destDir/$item") && copied
                }
            }
            copied
        } catch (e: IOException) {
            AppLog.e("wuminpy", "copy assets directory failed: ${e.message}", e)
            false
        }
    }

    @JvmStatic
    fun syncAssetsDirectory(context: Context, assetDir: String, destDir: String): Boolean {
        return try {
            if (context.assets.list(assetDir).isNullOrEmpty()) return false
            if (!copyAssetsDirectory(context, assetDir, destDir)) return false
            removeStaleAssetFiles(context.assets, assetDir, File(context.filesDir, destDir))
            true
        } catch (error: IOException) {
            AppLog.e("wuminpy", "同步框架目录失败: $assetDir", error)
            false
        }
    }

    private fun removeStaleAssetFiles(
        assetManager: AssetManager,
        assetPath: String,
        destFile: File
    ) {
        if (!destFile.exists() || !destFile.isDirectory) return
        val assetNames = assetManager.list(assetPath)?.toSet() ?: throw IOException(assetPath)
        destFile.listFiles()?.forEach { child ->
            if (child.name !in assetNames) {
                if (!child.deleteRecursively()) throw IOException("无法删除旧资源: ${child.name}")
                return@forEach
            }
            val childAssetPath = "$assetPath/${child.name}"
            val childAssets = assetManager.list(childAssetPath)
            if (child.isDirectory && !childAssets.isNullOrEmpty()) {
                removeStaleAssetFiles(assetManager, childAssetPath, child)
            }
        }
    }

    @JvmStatic
    fun setupBusyboxLinks(context: Context) {
        val binDir = File(context.filesDir, DIR_USR_BIN)
        val busybox = File(binDir, "busybox")
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                if (busybox.exists()) installLegacyApplets(binDir, busybox)
            } else {
                installNativeApplets(context, binDir, busybox)
            }
        } catch (error: IOException) {
            AppLog.e("wuminpy", "部署 busybox 链接失败", error)
        } catch (error: SecurityException) {
            AppLog.e("wuminpy", "没有权限部署 busybox 链接", error)
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            AppLog.w("wuminpy", "busybox 部署被中断", interrupted)
        }
    }

    private fun installLegacyApplets(binDir: File, busybox: File) {
        busybox.setExecutable(true)
        val process = ProcessBuilder(busybox.absolutePath, "--install", "-s", binDir.absolutePath)
            .directory(binDir)
            .redirectErrorStream(true)
            .start()
        process.inputStream.bufferedReader().use { it.forEachLine { line -> AppLog.d("wuminpy", line) } }
        val exitCode = process.waitFor()
        if (exitCode != 0) AppLog.w("wuminpy", "busybox --install 退出码 $exitCode")
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun installNativeApplets(context: Context, binDir: File, busybox: File) {
        // APK 更新后 nativeLibraryDir 会变化。所有 applet 共用 usr/bin/busybox 这一跳。
        val native = File(context.applicationInfo.nativeLibraryDir, "libbusybox.so")
        if (native.isFile) {
            val path = busybox.toPath()
            if (!Files.isSymbolicLink(path) || Files.readSymbolicLink(path) != native.toPath()) {
                Files.deleteIfExists(path)
                Files.createSymbolicLink(path, native.toPath())
            }
        }
        if (!busybox.isFile) return
        val process = ProcessBuilder(busybox.absolutePath, "--list")
            .redirectErrorStream(true)
            .start()
        val applets = process.inputStream.bufferedReader().use { it.readLines() }
        val exitCode = process.waitFor()
        if (exitCode != 0) throw IOException("busybox --list 退出码 $exitCode")
        val created = applets.count { name ->
            try {
                BusyboxLinks.install(binDir, name.trim(), context.packageName)
            } catch (error: IOException) {
                AppLog.w("wuminpy", "无法安装 applet $name", error)
                false
            }
        }
        AppLog.d("wuminpy", "Busybox 软链接部署完成，新建 $created 个")
    }

    /**
     * 创建类似 Termux 的目录结构
     */
    @JvmStatic
    fun createDirectoryStructure(context: Context) {
        val filesDir = context.filesDir

        val directories = listOf(
            DIR_HOME,
            DIR_USR,
            DIR_USR_BIN,
            DIR_USR_LIB,
            DIR_USR_SHARE,
            DIR_USR_VAR,
            DIR_USR_INCLUDE,
            DIR_USR_ETC,
            DIR_USR_LOG,
            DIR_USR_TMP,
            DIR_USR_LIBEXEC,
            DIR_USR_EXAMPLE
        )

        directories.forEach { dirName ->
            val dir = File(filesDir, dirName)
            if (!dir.exists()) {
                dir.mkdirs()
            }
        }
    }

    @JvmStatic
    fun createBashConfig(context: Context) {
        val homeDir = File(context.filesDir, DIR_HOME)
        val config = context.assets.open("terminal/bashrc").bufferedReader().use { it.readText() }
            .replace("@PREFIX@", context.filesDir.absolutePath)
            .replace("@NATIVE_LIB@", context.applicationInfo.nativeLibraryDir)
        File(homeDir, FILE_BASHRC).writeText(config)

        // ---------- .profile ----------
        val profile = File(homeDir, FILE_PROFILE)
        if (!profile.exists()) {
            profile.writeText(
                """
            # ~/.profile – 登录 shell 加载
            export LANG=$(locale -uU)

            if [ -n "${'$'}{BASH_VERSION}" ]; then
              if [ -f "${'$'}{HOME}/.bashrc" ]; then
                source "${'$'}{HOME}/.bashrc"
              fi
            fi

        """.trimIndent()
            )
        }

        //---------- .bash_profile ---------
        val bashprofile = File(homeDir, FILE_BASHPROFILE)
        if (!bashprofile.exists()) {
            bashprofile.writeText(
                """
            if [ -f "${'$'}{HOME}/.bashrc" ] ; then
              source "${'$'}{HOME}/.bashrc"
            fi

        """.trimIndent()
            )
        }
    }

    /**
     * 创建 Readline 配置 (.inputrc)
     */
    @JvmStatic
    fun createInputConfig(context: Context) {
        val homeDir = File(context.filesDir, DIR_HOME)
        File(homeDir, FILE_INPUTRC).writeText(inputConfig())
    }

    private fun inputConfig(): String = """
            # Readline 配置 (auto-generated by TerminalSetupHelper)

            # 禁用水平滚动模式，确保长行自动换行而非显示 '<' 截断
            set horizontal-scroll-mode Off

            # 启用颜色
            set colored-stats On
            set colored-completion-prefix On

            # 忽略大小写
            set completion-ignore-case On

            # 显示所有匹配
            set show-all-if-ambiguous On

            # 历史搜索
            "\e[A": history-search-backward
            "\e[B": history-search-forward

            # Tab 补全
            TAB: menu-complete
            "\e[Z": menu-complete-backward

            # 铃声
            set bell-style none

            # 编辑模式
            set editing-mode emacs
        """.trimIndent()

    /**
     * 创建 Vim 配置
     */
    @JvmStatic
    fun createVimConfig(context: Context) {
        val homeDir = File(context.filesDir, DIR_HOME)
        val vimrc = File(homeDir, FILE_VIMRC)
        if (!vimrc.exists()) {
            vimrc.writeText(
                """
                " Vim 配置
                
                set nocompatible
                set backspace=indent,eol,start
                
                " 显示设置
                syntax on
                set number
                set ruler
                set showcmd
                
                " 缩进
                set autoindent
                set smartindent
                set tabstop=4
                set shiftwidth=4
                set expandtab
                
                " 搜索
                set hlsearch
                set incsearch
                set ignorecase
                set smartcase
                
                " 编码
                set fileencoding=utf-8
                set encoding=utf-8
                
                " 备份
                set nobackup
                set noswapfile
                
                " 颜色
                set background=dark
                set t_Co=256
            """.trimIndent()
            )
        }
    }

    /**
     * 设置 terminfo 数据库
     *
     * 在 Android 上，系统没有标准的 terminfo 数据库（/usr/share/terminfo）。
     * bash/readline 需要 terminfo 来获知终端能力，尤其是 cursor_up（cuu1）。
     * 如果找不到 terminfo，readline 会强制启用 horizontal-scroll-mode，
     * 导致长命令输入时显示 '<' 截断符而非自动换行。
     *
     * 此方法创建一个最小但功能完整的 xterm-256color 编译 terminfo 条目，
     * 包含 readline 所需的所有关键能力。
     */
    @JvmStatic
    fun setupTerminfo(context: Context) {
        val shareDir = File(context.filesDir, "$DIR_USR_SHARE/terminfo")
        // 'x' 的十六进制是 78
        val xtermDir = File(shareDir, "78")
        if (!xtermDir.exists()) {
            xtermDir.mkdirs()
        }

        val terminfoFile = File(xtermDir, "xterm-256color")
        // 如果文件已存在且大小合理，跳过创建
        if (terminfoFile.exists() && terminfoFile.length() > 100) return

        try {
            val data = createMinimalXterm256ColorTerminfo()
            terminfoFile.writeBytes(data)
        } catch (e: Exception) {
            AppLog.e("wuminpy", "setupTerminfo: failed to create terminfo", e)
            // 如果自动生成失败，尝试从 assets 复制
            try {
                copyTerminfoFromAssets(context, terminfoFile)
            } catch (e2: Exception) {
                AppLog.e("wuminpy", "setupTerminfo: assets fallback also failed", e2)
            }
        }
    }

    /**
     * 从 assets 复制预编译的 terminfo 文件
     */
    private fun copyTerminfoFromAssets(context: Context, destFile: File) {
        val assetPath = "terminfo/78/xterm-256color"
        context.assets.open(assetPath).use { input ->
            java.io.FileOutputStream(destFile).use { output ->
                input.copyTo(output)
            }
        }
    }

    /**
     * 创建一个最小但完整的 xterm-256color 编译 terminfo 条目。
     *
     * 编译后的 terminfo 格式（little-endian）：
     *   头部(12字节): magic + name_size + bool_count + num_count + str_count + table_size
     *   名称段: null 结尾的终端名称
     *   布尔段: 每个布尔能力 1 字节
     *   数字段: 每个数字能力 2 字节 (LE)
     *   字符串段: 每个字符串能力 2 字节偏移量 (LE)
     *   字符串表: null 结尾的字符串拼接
     *
     * 关键能力（防止 horizontal-scroll-mode）：
     *   am    - 自动右边距
     *   cuu1  - 光标上移 (readline 检测此能力来决定是否启用水平滚动)
     *   cup   - 光标绝对定位
     *   cub1  - 光标左移
     *   cuf1  - 光标右移
     *   cud1  - 光标下移
     *   el    - 清除到行尾
     *   clear - 清屏
     *   home  - 光标归位
     *   cols  - 列数
     *   lines - 行数
     */
    private fun createMinimalXterm256ColorTerminfo(): ByteArray {
        // 使用 ByteBuffer 构造编译后的 terminfo
        val buf = java.io.ByteArrayOutputStream(512)

        // --- 辅助函数 ---
        fun writeShortLE(value: Int) {
            buf.write(value and 0xFF)
            buf.write((value shr 8) and 0xFF)
        }

        // --- 字符串表（先构建以获得偏移量） ---
        val strTable = java.io.ByteArrayOutputStream(128)
        fun addStr(s: String): Int {
            val offset = strTable.size()
            strTable.write(s.toByteArray())
            strTable.write(0) // null terminator
            return offset
        }

        val offClear = addStr("[H[J")  // clear
        val offEl    = addStr("[K")           // el (clr_eol)
        val offCup   = addStr("[%i%p1%d;%p2%dH") // cup
        val offCud1  = addStr("\n")                 // cud1 (cursor_down)
        val offHome  = addStr("[H")           // home
        val offCub1  = addStr("\b")                 // cub1 (cursor_left, backspace)
        val offCuf1  = addStr("[C")           // cuf1 (cursor_right)
        val offCuu1  = addStr("[A")           // cuu1 (cursor_up) - 最关键的！

        val tableBytes = strTable.toByteArray()
        val tableSize = tableBytes.size

        // --- 名称 ---
        val name = "xterm-256color|minimal xterm"
        val nameBytes = name.toByteArray()
        val nameSize = nameBytes.size + 1 // include null
        // 对齐到偶数
        val namePaddedSize = if (nameSize % 2 == 0) nameSize else nameSize + 1

        // --- 布尔段 ---
        // 索引: bw(0)=false, am(1)=true
        val boolCount = 2
        val bools = byteArrayOf(0, 1)     // bw=false, am=true
        // 对齐到偶数
        val boolPaddedSize = if (boolCount % 2 == 0) boolCount else boolCount + 1

        // --- 数字段 ---
        // 索引: cols(0), it(1), lines(2), ..., colors(13), pairs(14)
        val numCount = 15
        val nums = java.io.ByteArrayOutputStream(numCount * 2)
        fun writeNum(value: Int) {
            nums.write(value and 0xFF)
            nums.write((value shr 8) and 0xFF)
        }
        // -1 表示能力缺失, -2 表示取消
        val ABSENT = -1
        writeNum(80)           // cols = 80
        writeNum(ABSENT)       // it
        writeNum(24)           // lines = 24
        for (i in 3..12) writeNum(ABSENT)
        writeNum(256)          // colors = 256
        writeNum(0x7FFF)       // pairs = 32767

        // --- 字符串段 ---
        // 索引: cbt(0),bel(1),cr(2),csr(3),tbc(4),clear(5),el(6),ed(7),
        //       hpa(8),cmdch(9),cup(10),cud1(11),home(12),civis(13),
        //       cub1(14),cuf1(15),cuu1(16)
        val strCount = 17
        val strs = java.io.ByteArrayOutputStream(strCount * 2)
        fun writeStrOffset(offset: Int) {
            strs.write(offset and 0xFF)
            strs.write((offset shr 8) and 0xFF)
        }
        val OFF_ABSENT = -1
        writeStrOffset(OFF_ABSENT) // 0: cbt
        writeStrOffset(OFF_ABSENT) // 1: bel
        writeStrOffset(OFF_ABSENT) // 2: cr
        writeStrOffset(OFF_ABSENT) // 3: csr
        writeStrOffset(OFF_ABSENT) // 4: tbc
        writeStrOffset(offClear)   // 5: clear
        writeStrOffset(offEl)      // 6: el
        writeStrOffset(OFF_ABSENT) // 7: ed
        writeStrOffset(OFF_ABSENT) // 8: hpa
        writeStrOffset(OFF_ABSENT) // 9: cmdch
        writeStrOffset(offCup)     // 10: cup
        writeStrOffset(offCud1)    // 11: cud1
        writeStrOffset(offHome)    // 12: home
        writeStrOffset(OFF_ABSENT) // 13: civis
        writeStrOffset(offCub1)    // 14: cub1
        writeStrOffset(offCuf1)    // 15: cuf1
        writeStrOffset(offCuu1)    // 16: cuu1 -- 最关键的能力

        // --- 写入头部 ---
        writeShortLE(0x011A)      // magic (0432 octal, little-endian)
        writeShortLE(nameSize)    // name_size (unpadded, per ncurses spec)
        writeShortLE(boolCount)   // bool_count
        writeShortLE(numCount)    // num_count
        writeShortLE(strCount)    // str_count
        writeShortLE(tableSize)   // table_size

        // --- 写入名称 + 填充 ---
        buf.write(nameBytes)
        buf.write(0) // null terminator
        val namePad = namePaddedSize - nameSize
        if (namePad > 0) buf.write(ByteArray(namePad) { 0 })

        // --- 写入布尔 + 填充 ---
        buf.write(bools)
        val boolPad = boolPaddedSize - boolCount
        if (boolPad > 0) buf.write(ByteArray(boolPad) { 0 })

        // --- 写入数字 ---
        buf.write(nums.toByteArray())

        // --- 写入字符串偏移 ---
        buf.write(strs.toByteArray())

        // --- 写入字符串表 ---
        buf.write(tableBytes)

        return buf.toByteArray()
    }

    /**
     * 清理终端环境
     */
    @JvmStatic
    fun cleanup(context: Context) {
        // 清理临时文件
        val tmpDir = File(context.filesDir, DIR_USR_TMP)
        tmpDir.listFiles()?.forEach { it.delete() }
        // 清理日志（可选）
        val logDir = File(context.filesDir, DIR_USR_LOG)
        logDir.listFiles()?.forEach {
            if (it.length() > 1024 * 1024) { // 大于 1MB 的日志
                it.delete()
            }
        }
    }

    /**
     * 检查 bash 是否可用
     */
    @JvmStatic
    fun isBashAvailable(context: Context): Boolean {
        val bashFile = File(context.filesDir, "$DIR_USR_BIN/$FILE_BASH")
        return bashFile.exists() && bashFile.canExecute()
    }
}
