package com.wumin.merminal

import androidx.core.content.ContextCompat

import com.wumin.terminal.TerminalTcpBridge
import android.app.*
import android.content.*
import android.os.*
import com.wumin.logger.AppLog
import androidx.core.app.NotificationCompat
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.wumin.merminal.core.TerminalSession
import com.wumin.merminal.view.ShellTermSession
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

class TerminalService : Service() {

    private val binder = LocalBinder()
    private var terminalSession: ShellTermSession? = null

    // 标记服务是否正在被主动销毁，防止触发死灰复燃的 recreateSession
    private var isDestroyingService = false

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
        // 延迟初始化会话，确保服务先成为前台服务
        initTerminalSession()
        // 注册跨进程终端命令广播接收器
        ContextCompat.registerReceiver(this, terminalCommandReceiver,
            IntentFilter("com.wumin.TERMINAL_COMMAND"),
            ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        AppLog.d("TerminalService", "onStartCommand called")
        // 如果服务被杀死，自动重启
        return START_STICKY
    }

    private fun initTerminalSession() {
        AppLog.d("TerminalService", "initTerminalSession called")

        try {
            val terminalEnv = TerminalSetupHelper.setupTerminalEnvironment(this)
            val envArray = terminalEnv.environmentVars.map { "${it.key}=${it.value}" }.toTypedArray()

            val callback = object : TerminalSession.SessionChangedCallback {
                override fun onTextChanged(changedSession: TerminalSession?) {}
                override fun onTitleChanged(changedSession: TerminalSession?) {}
                override fun onSessionFinished(finishedSession: TerminalSession?) {
                    AppLog.d("TerminalService", "onSessionFinished called")
                    sessionFinishedListener?.onSessionFinished()

                    // 🌟 核心：只有在非主动销毁的情况下，才允许重启终端
                    if (!isDestroyingService) {
                        recreateSession()
                    } else {
                        AppLog.d("TerminalService", "服务正在销毁，跳过 recreateSession")
                    }
                }
                override fun onClipboardText(session: TerminalSession?, text: String?) {
                    text?.let {
                        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        val clip = ClipData.newPlainText("终端复制", it)
                        clipboard.setPrimaryClip(clip)
                    }
                }
                override fun onColorsChanged(session: TerminalSession?) {}
                override fun onOutput(session: TerminalSession?, output: String?) {
                    output?.let {
                        _outputFlow.tryEmit(it)
                    }
                }


                // 🌟 新增：收到原始字节后，通过桥接器发给 VS Code
                override fun onRawOutput(session: TerminalSession?, data: ByteArray?, offset: Int, length: Int) {
                    if (data != null) {
                        TerminalTcpBridge.broadcastToVSCode(data, offset, length)
                    }
                }
            }

            val newSession = ShellTermSession(
                shellPath = terminalEnv.shellPath,
                cwd = terminalEnv.homeDir,
                args = arrayOf("--login"),
                env = envArray,
                changeCallback = null,
                initialCommand = null
            )

            // 🌟 核心修复：立即初始化终端尺寸为默认值（VSCode 标准终端尺寸）
            newSession.updateSize(80, 24)

            // 不在此处初始化终端尺寸 — 由 TerminalView attachSession 时用真实尺寸初始化
            newSession.addChangeCallback(callback)

            // 先更新 LiveData，再赋值给成员变量
            synchronized(this) {
                this.terminalSession = newSession
                _sessionLiveData.postValue(newSession)

                // 🌟 将当前会话绑定到桥接器
                TerminalTcpBridge.terminalSession = newSession
            }

            // 🌟 强制确保 8083 端口监听已启动（多次调用是安全的）
            TerminalTcpBridge.startServer(8083)

            _isReady.postValue(true)
            AppLog.d("TerminalService", "initTerminalSession finished successfully")

        } catch (e: Exception) {
            AppLog.e("TerminalService", "Failed to init session", e)
            _isReady.postValue(false)
        }
    }

    fun recreateSession() {
        synchronized(this) {
            AppLog.d("TerminalService", "recreateSession called")
            terminalSession?.finishIfRunning()
            terminalSession = null
            _sessionLiveData.postValue(null)
            _isReady.postValue(false)
            initTerminalSession()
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

    private var sessionFinishedListener: SessionFinishedListener? = null

    interface SessionFinishedListener {
        fun onSessionFinished()
    }

    fun setSessionFinishedListener(listener: SessionFinishedListener?) {
        sessionFinishedListener = listener
    }

    private fun startForegroundServiceWithNotification() {
        val channelId = "wuminpy_service"
        val channelName = "WuminPy 服务"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(channelId, channelName, NotificationManager.IMPORTANCE_LOW).apply {
                description = "WuminPy 后台服务通知"
                setShowBadge(false)
                setSound(null, null)
                enableLights(false)
                enableVibration(false)
            }
            notificationManager.createNotificationChannel(channel)
        }

        // 创建点击通知后打开 TerminalActivity 的 PendingIntent
        val intent = Intent(this, TerminalActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("WuminPy")
            .setContentText("终端服务运行中")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        startForeground(1002, notification)
    }

    override fun onBind(intent: Intent?): IBinder {
        AppLog.d("TerminalService", "onBind called")
        return binder
    }

    override fun onUnbind(intent: Intent?): Boolean {
        AppLog.d("TerminalService", "onUnbind called")
        // 返回 true 允许重新绑定
        return true
    }

    override fun onDestroy() {
        AppLog.d("TerminalService", "onDestroy called")
        try { unregisterReceiver(terminalCommandReceiver) } catch (e: Exception) {}
        isDestroyingService = true
        terminalSession?.finishIfRunning()
        super.onDestroy()
    }
    // 检查服务是否准备好接收命令
    fun isSessionReady(): Boolean {
        return terminalSession?.isRunning() == true
    }
}