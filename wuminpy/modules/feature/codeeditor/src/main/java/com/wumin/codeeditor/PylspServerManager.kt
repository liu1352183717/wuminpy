package com.wumin.codeeditor

import com.wumin.host.core.util.ProcessCompat

import android.content.Context
import com.wumin.logger.AppLog
import com.wumin.core.AppConfig
import java.io.File
import java.io.IOException
import java.net.URI

/**
 * 管理 pylsp 语言服务器的生命周期。
 *
 * 用法：
 *   val manager = PylspServerManager(context)
 *   manager.start()          // 启动 pylsp + WS bridge（异步）
 *   manager.stop()           // 停止 pylsp + WS bridge
 */
class PylspServerManager(private val context: Context) {

    private var pylspProcess: Process? = null
    private var wsBridge: LspWebSocketBridge? = null
    private val tag = "PylspServer"

    val isRunning: Boolean get() = pylspProcess?.let { !waitForProcess(it, 0) } ?: false
    val isBridgeRunning: Boolean get() = wsBridge?.isRunning() == true

    @Volatile private var restarting = false
    private var lastRestartTime = 0L
    private val restartCooldownMs = 5000L // minimum 5s between restarts

    private var tcpPort = 5007


    private fun parsePort(url: String): Int? {
        return try {
            val uri = URI(url)
            uri.port.takeIf { it != -1 }
        } catch (e: Exception) {
            AppLog.e(tag, "Failed to parse server URL: $url", e)
            null
        }
    }

    fun start(): Boolean {
        stop() // clean up any previous state

        val prefs = context.getSharedPreferences("wuminpy_settings", Context.MODE_PRIVATE)
        val serverUrl = prefs.getString("lsp_server", "ws://127.0.0.1:8765") ?: "ws://127.0.0.1:8765"

        val wsPort = parsePort(serverUrl) ?: 8765
        tcpPort = 5007

        AppLog.i(tag, "start() wsPort=$wsPort tcpPort=$tcpPort")

        // Start pylsp process
        if (!launchPylsp()) return false

        // Wait for pylsp port and start bridge on background thread
        Thread({
            AppLog.i(tag, "Waiting for pylsp on 127.0.0.1:$tcpPort...")
            if (waitForPort("127.0.0.1", tcpPort, 15000)) {
                AppLog.i(tag, "Port ready, starting WS bridge on $wsPort")
                wsBridge = LspWebSocketBridge(wsPort, "127.0.0.1", tcpPort,
                    restartPylsp = { restartPylsp() })
                val ok = wsBridge?.start() ?: false
                AppLog.i(tag, "WS bridge start() = $ok")
            } else {
                AppLog.e(tag, "Timeout waiting for pylsp, bridge not started")
            }
        }, "pylsp-bridge-init").apply {
            isDaemon = true
            start()
        }

        // Monitor pylsp process — restart if it exits unexpectedly
        Thread({
            try {
                while (true) {
                    val proc = pylspProcess ?: break
                    try { proc.waitFor() } catch (_: InterruptedException) { break }
                    AppLog.w(tag, "pylsp process exited (exitCode=${proc.exitValue()})")
                    if (pylspProcess !== proc) {
                        // A new process was already started by restartPylsp
                        AppLog.d(tag, "pylsp process was already replaced, skipping auto-restart")
                    } else if (!restarting) {
                        AppLog.i(tag, "Auto-restarting pylsp...")
                        restartPylsp()
                    }
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }, "pylsp-monitor").apply {
            isDaemon = true
            start()
        }

        return true
    }

    private fun launchPylsp(): Boolean {
        val pythonBase = File(context.filesDir, "home")
        if (!pythonBase.exists()) {
            AppLog.e(tag, "Python environment not found at ${pythonBase.absolutePath}")
            return false
        }

        val pythonPath = File(context.filesDir, "usr/bin/python3").absolutePath
        if (!File(pythonPath).exists()) {
            AppLog.e(tag, "Python executable not found at $pythonPath")
            return false
        }

        val command = listOf(
            pythonPath,
            "-m", "pylsp",
            "--tcp",
            "--host", "127.0.0.1",
            "--port", tcpPort.toString(),
            "-v"
        )

        val processBuilder = ProcessBuilder(command)
        processBuilder.directory(pythonBase)

        val env = processBuilder.environment()
        val binDir = File(context.filesDir, "usr/bin").absolutePath
        val libDir = File(context.filesDir, "usr/lib").absolutePath
        val nativeLibDir = context.applicationInfo.nativeLibraryDir
        val scriptDir = AppConfig.ensureScriptDir().absolutePath

        val currentPath = env["PATH"] ?: "/system/bin:/system/xbin"
        env["PATH"] = "$binDir:$currentPath"
        env["PYTHONHOME"] = context.filesDir.absolutePath + "/usr"
        env["PYTHONPATH"] = "$libDir/python3.14:$libDir/python3.14/site-packages:$scriptDir"
        env["LD_LIBRARY_PATH"] = "$nativeLibDir:$libDir"
        env["HOME"] = pythonBase.absolutePath
        env["ANDROID_ROOT"] = System.getenv("ANDROID_ROOT") ?: "/system"
        env["ANDROID_DATA"] = System.getenv("ANDROID_DATA") ?: "/data"
        env["SHELL"] = "/system/bin/sh"

        return try {
            val proc = processBuilder.start()
            pylspProcess = proc
            AppLog.i(tag, "pylsp started on TCP $tcpPort (pid=${getPid(proc)})")

            // Pipe pylsp stdout/stderr to logcat
            pipeStreamToLog(proc.inputStream, "pylsp-out", AppLog.INFO)
            pipeStreamToLog(proc.errorStream, "pylsp-err", AppLog.WARN)

            true
        } catch (e: IOException) {
            AppLog.e(tag, "Failed to start pylsp", e)
            false
        }
    }

    /** Restart just the pylsp process, then wait for it to be ready. */
    private fun restartPylsp() {
        synchronized(this) {
            if (restarting) return
            val now = System.currentTimeMillis()
            if (now - lastRestartTime < restartCooldownMs) {
                AppLog.w(tag, "Skipping restart — cooldown (${now - lastRestartTime}ms since last restart)")
                return
            }
            restarting = true
            lastRestartTime = now
        }
        try {
            // 1. Stop the old WebSocket bridge FIRST to release wsPort
            wsBridge?.stop()
            wsBridge = null

            // 2. Kill old pylsp process — null ref first so monitor skips auto-restart
            val oldProc = pylspProcess
            pylspProcess = null
            oldProc?.let { proc ->
                try { proc.destroy() } catch (_: Exception) {}
                try { waitForProcess(proc, 2000) } catch (_: Exception) {}
                try { ProcessCompat.destroyForcibly(proc) } catch (_: Exception) {}
            }

            // 3. Start new pylsp
            AppLog.i(tag, "Restarting pylsp on TCP $tcpPort...")
            if (launchPylsp()) {
                if (waitForPort("127.0.0.1", tcpPort, 15000)) {
                    // 4. Re-create and start the WS bridge
                    val prefs = context.getSharedPreferences("wuminpy_settings", Context.MODE_PRIVATE)
                    val serverUrl = prefs.getString("lsp_server", "ws://127.0.0.1:8765") ?: "ws://127.0.0.1:8765"
                    val wsPort = parsePort(serverUrl) ?: 8765
                    wsBridge = LspWebSocketBridge(wsPort, "127.0.0.1", tcpPort,
                        restartPylsp = { restartPylsp() })
                    wsBridge?.start()
                    AppLog.i(tag, "Bridge restarted on wsPort=$wsPort")
                } else {
                    AppLog.e(tag, "Timeout waiting for pylsp after restart")
                }
            }
        } finally {
            restarting = false
        }
    }

    private fun pipeStreamToLog(inputStream: java.io.InputStream, tag: String, level: Int) {
        Thread({
            try {
                java.io.BufferedReader(java.io.InputStreamReader(inputStream)).use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        when (level) {
                            AppLog.ERROR -> AppLog.e(tag, line!!)
                            AppLog.WARN -> AppLog.w(tag, line!!)
                            AppLog.DEBUG -> AppLog.d(tag, line!!)
                            else -> AppLog.i(tag, line!!)
                        }
                    }
                }
            } catch (_: Exception) {}
        }, "pylsp-$tag").apply {
            isDaemon = true
            start()
        }
    }

    private fun getPid(process: Process): Int {
        return try {
            val pidField = process.javaClass.getDeclaredField("pid")
            pidField.isAccessible = true
            pidField.getInt(process)
        } catch (_: Exception) {
            -1
        }
    }

    private fun waitForPort(host: String, port: Int, timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            try {
                java.net.Socket().use { socket ->
                    socket.connect(java.net.InetSocketAddress(host, port), 500)
                    return true
                }
            } catch (_: Exception) {
                Thread.sleep(200)
            }
        }
        AppLog.w(tag, "Timeout waiting for pylsp on $host:$port")
        return false
    }

    fun stop() {
        // Stop bridge first so WebSocket clients disconnect cleanly
        wsBridge?.stop()
        wsBridge = null

        // Then kill pylsp process
        pylspProcess?.let { process ->
            // Null the reference BEFORE destroying so the monitor thread
            // sees it and breaks out instead of auto-restarting.
            pylspProcess = null
            try {
                process.destroy()
                if (!waitForProcess(process, 2000)) {
                    ProcessCompat.destroyForcibly(process)
                }
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                ProcessCompat.destroyForcibly(process)
            } catch (_: Exception) {
                try { ProcessCompat.destroyForcibly(process) } catch (_: Exception) {}
            }
            AppLog.i(tag, "pylsp stopped")
        }
    }

    private fun waitForProcess(process: Process, timeoutMs: Long): Boolean {
        if (timeoutMs <= 0) {
            return try { process.exitValue(); true } catch (_: IllegalThreadStateException) { false }
        }
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            try { process.exitValue(); return true } catch (_: IllegalThreadStateException) {}
            Thread.sleep(50)
        }
        return try { process.exitValue(); true } catch (_: IllegalThreadStateException) { false }
    }

}
