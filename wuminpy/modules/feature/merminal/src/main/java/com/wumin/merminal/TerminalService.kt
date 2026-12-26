package com.wumin.merminal

import androidx.core.content.ContextCompat

import com.wumin.terminal.TerminalTcpBridge
import android.app.*
import android.content.*
import android.os.*
import com.wumin.logger.AppLog
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.wumin.merminal.core.TerminalSession
import com.wumin.merminal.view.ShellTermSession
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

class TerminalService : Service() {

    companion object {
        const val OPEN_TERMINAL = "com.wumin.merminal.OPEN_TERMINAL"
    }

    private val binder = LocalBinder()
    private var terminalSession: ShellTermSession? = null
    private var commandServer: TerminalCommandServer? = null

    private var isDestroyingService = false

    // 页面退出不结束终端、也不做空闲回收：会话一直活到用户 exit 或进程被杀。

    // 用于观察会话变化的 LiveData
    private val _sessionLiveData = MutableLiveData<ShellTermSession?>()
    val sessionLiveData: LiveData<ShellTermSession?> = _sessionLiveData

    private val _outputFlow = MutableSharedFlow<String>(replay = 0, extraBufferCapacity = 5000)
    val outputFlow: SharedFlow<String> = _outputFlow

    // 标记服务是否已初始化完成
    private val _isReady = MutableLiveData<Boolean>()
    val isReady: LiveData<Boolean> = _isReady

    // 跨进程终端命令接收器（AI 在 :ai_service 进程时通过 Broadcast 发送命令）
    private val terminalCommandReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val cmd = intent?.getStringExtra("command") ?: return
            ensureLocalSession()
            sendCommand(cmd)
        }
    }

    inner class LocalBinder : Binder() {
        fun getSession(): ShellTermSession? = terminalSession
        fun getService(): TerminalService = this@TerminalService
    }

    override fun onCreate() {
        super.onCreate()
        AppLog.d("TerminalService", "onCreate called")
        // 必须在 5 秒内调用 startForeground，否则 ANR
        startForegroundServiceWithNotification()
        // 注册跨进程终端命令广播接收器
        ContextCompat.registerReceiver(
            this,
            terminalCommandReceiver,
            IntentFilter("com.wumin.TERMINAL_COMMAND"),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        AppLog.d("TerminalService", "onStartCommand called")
        if (intent?.action == OPEN_TERMINAL) {
            openInteractiveSession()
        } else {
            ensureLocalSession()
        }
        return START_NOT_STICKY
    }

    // UI 和外部控制各自持有本地 Bash。仅 UI 的启动环境中存在命令通道。
    private fun startBash(server: TerminalCommandServer? = null): ShellTermSession {
        val env = TerminalSetupHelper.setupTerminalEnvironment(this)
        val vars = env.environmentVars.toMutableMap()
        if (server != null) vars["WUMIN_COMMAND_SOCKET"] = server.name
        val session = ShellTermSession(
            shellPath = env.shellPath,
            cwd = env.homeDir,
            args = arrayOf("--login"),
            env = vars.map { "${it.key}=${it.value}" }.toTypedArray(),
            changeCallback = null,
            initialCommand = null
        )
        session.addChangeCallback(callback)
        session.updateSize(80, 24)
        return session
    }

    private fun ensureLocalSession() {
        if (isSessionReady()) return
        try {
            terminalSession = startBash()
            TerminalTcpBridge.terminalSession = terminalSession
            TerminalTcpBridge.startServer(8083)
            _isReady.value = true
        } catch (e: Exception) {
            AppLog.e("TerminalService", "Bash 启动失败", e)
            _isReady.value = false
        }
    }

    private fun openInteractiveSession() {
        if (_sessionLiveData.value?.isRunning() == true) return
        commandServer?.close()
        commandServer = TerminalCommandServer.open()
        try {
            _sessionLiveData.value = startBash(commandServer)
        } catch (error: java.io.IOException) {
            AppLog.e("TerminalService", "终端初始化失败", error)
            commandServer?.close()
            commandServer = null
            _sessionLiveData.value = null
            if (terminalSession == null) stopSelf()
        }
    }

    private fun sessionEnded(session: TerminalSession) {
        if (isDestroyingService) return
        when (session) {
            _sessionLiveData.value -> {
                commandServer?.close()
                commandServer = null
                _sessionLiveData.value = null
            }
            terminalSession -> {
                terminalSession = null
                TerminalTcpBridge.terminalSession = null
                _isReady.value = false
            }
            else -> return
        }
        if (_sessionLiveData.value == null && terminalSession == null) {
            com.wumin.core.ServiceNotificationCenter.detach(this, "terminal")
            stopSelf()
        }
    }

    private val callback = object : TerminalSession.SessionChangedCallback {
        override fun onTextChanged(changedSession: TerminalSession?) {}
        override fun onTitleChanged(changedSession: TerminalSession?) {}
        override fun onColorsChanged(session: TerminalSession?) {}
        override fun onSessionFinished(finishedSession: TerminalSession) = sessionEnded(finishedSession)

        override fun onClipboardText(session: TerminalSession?, text: String?) {
            if (session === _sessionLiveData.value && text != null) {
                getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("终端复制", text))
            }
        }

        override fun onOutput(session: TerminalSession?, output: String?) {
            if (session === terminalSession && output != null) _outputFlow.tryEmit(output)
        }

        override fun onRawOutput(session: TerminalSession?, data: ByteArray?, offset: Int, length: Int) {
            if (session === terminalSession && data != null) TerminalTcpBridge.broadcastToVSCode(data, offset, length)
        }
    }

    fun sendCommand(command: String) {
        val session = terminalSession
        if (session != null && session.isRunning()) {
            val cmd = if (command.endsWith("\n")) command else "$command\n"
            session.write(cmd)
        } else {
            AppLog.w("TerminalService", "Session not ready, command queued: $command")
            // 可以在这里添加命令队列逻辑
        }
    }

    private fun startForegroundServiceWithNotification() {
        // 不再自己挂前台通知：终端会话状态并入全 App 唯一的那条聚合通知
        com.wumin.core.ServiceNotificationCenter.attach(this, "terminal", "终端会话运行中")
    }

    override fun onBind(intent: Intent?): IBinder {
        AppLog.d("TerminalService", "onBind called")
        return binder
    }

    override fun onUnbind(intent: Intent?): Boolean {
        AppLog.d("TerminalService", "onUnbind called")
        // 返回 true 允许重新绑定（走 onRebind）
        return true
    }

    override fun onDestroy() {
        AppLog.d("TerminalService", "onDestroy called")
        com.wumin.core.ServiceNotificationCenter.detach(this, "terminal")
        try { unregisterReceiver(terminalCommandReceiver) } catch (e: Exception) {}
        isDestroyingService = true
        if (TerminalTcpBridge.terminalSession === terminalSession) TerminalTcpBridge.terminalSession = null
        commandServer?.close()
        _sessionLiveData.value?.finishIfRunning()
        terminalSession?.finishIfRunning()
        super.onDestroy()
    }
    // 检查服务是否准备好接收命令
    fun isSessionReady(): Boolean {
        return terminalSession?.isRunning() == true
    }
}
