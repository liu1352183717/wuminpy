package com.wumin.merminal

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.wumin.logger.AppLog
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Java 友好的终端控制器
 * 提供回调接口和 LiveData 两种方式供 Java 调用
 */
object TerminalController {

    private lateinit var appContext: Context
    private var terminalService: TerminalService? = null
    private var isBound = false
    private val _isReady = MutableLiveData<Boolean>()

    @JvmField
    public val isReady: LiveData<Boolean> = _isReady

    // 命令队列
    private val commandQueue = mutableListOf<String>()
    private val queueLock = Object()

    // Java 回调接口
    private val readyCallbacks = CopyOnWriteArrayList<OnReadyCallback>()
    private val outputCallbacks = CopyOnWriteArrayList<OnOutputCallback>()

    // 标记是否正在初始化
    private val isInitializing = AtomicBoolean(false)

    // 主线程 Handler，用于 Java 回调
    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * Java 就绪回调接口
     */
    fun interface OnReadyCallback {
        fun onReady(ready: Boolean)
    }

    /**
     * Java 输出回调接口
     */
    fun interface OnOutputCallback {
        fun onOutput(output: String)
    }

    /**
     * Java: 初始化终端服务
     * @param context Application Context 或 Activity Context
     */
    @JvmStatic
    @JvmOverloads
    fun init(context: Context, callback: OnReadyCallback? = null) {
        if (isInitializing.get()) {
            callback?.let { readyCallbacks.add(it) }
            return
        }

        // 缓存的服务要确认"还活着且在跑会话"才能复用。
        // 用户 exit、页面退出后服务会被 stopSelf/stopService，旧实例已经不合法；
        // 直接返回 onReady(true) 会让第二次打开停在"终端已结束，正在重新启动..."。
        val cached = terminalService
        if (cached != null && isBound) {
            if (cached.isSessionReady()) {
                callback?.onReady(true)
                return
            }
            AppLog.d("TerminalController", "cached service has no running session, rebind")
            // 必须真正解绑：只把 isBound 置 false 会留下一个仍然有效的绑定，
            // 服务因此不会被销毁，startService 又把 onStartCommand 发给同一实例，
            // 而 onStartCommand 不会重建会话 —— 于是页面永远停在"正在初始化终端服务"。
            try {
                appContext?.unbindService(serviceConnection)
            } catch (e: Exception) {
                AppLog.w("TerminalController", "Error unbinding stale service", e)
            }
            isBound = false
            terminalService = null
        }

        isInitializing.set(true)
        appContext = context.applicationContext
        callback?.let { readyCallbacks.add(it) }

        // 启动服务：终端不再自己挂前台通知（并入全 App 唯一那条），
        // 所以不能再用 startForegroundService，否则 5 秒内没 startForeground 会崩。
        val intent = Intent(appContext, TerminalService::class.java)
        appContext.startService(intent)

        // 延迟绑定
        mainHandler.postDelayed({
            bindToService()
        }, 100)
    }

    private fun bindToService() {
        val intent = Intent(appContext, TerminalService::class.java)
        appContext.bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            try {
                val binder = service as TerminalService.LocalBinder
                terminalService = binder.getService()
                isBound = true
                isInitializing.set(false)

                // 观察就绪状态
                terminalService?.isReady?.observeForever { ready ->
                    _isReady.postValue(ready)
                    if (ready == true) {
                        flushCommandQueue()
                        notifyReadyCallbacks(true)
                        startObservingOutput()
                    }
                }
            } catch (e: ClassCastException) {
                // 跨进程绑定时 service 是 BinderProxy，无法转为 LocalBinder
                AppLog.w("TerminalController", "TerminalService 在独立进程，跨进程绑定不支持；将回退到 ProcessBuilder 直接执行", e)
                isBound = false
                isInitializing.set(false)
                _isReady.postValue(false)
                notifyReadyCallbacks(false)
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            AppLog.w("TerminalController", "Service disconnected")
            isBound = false
            terminalService = null
            _isReady.postValue(false)
            notifyReadyCallbacks(false)

            // 自动重连
            mainHandler.postDelayed({
                if (!isBound) {
                    init(appContext)
                }
            }, 1000)
        }
    }

    private fun notifyReadyCallbacks(ready: Boolean) {
        mainHandler.post {
            readyCallbacks.forEach { it.onReady(ready) }
            if (ready) {
                readyCallbacks.clear()
            }
        }
    }

    /**
     * Java: 发送命令到终端
     * @param command 要执行的命令
     */
    @JvmStatic
    fun sendCommand(command: String) {
        val service = terminalService

        if (service != null && service.isSessionReady()) {
            service.sendCommand(command)
        } else {
            synchronized(queueLock) {
                commandQueue.add(command)
            }
            AppLog.w("TerminalController", "Service not ready, command queued: $command")

            if (service == null && !isInitializing.get()) {
                init(appContext)
            }
        }
    }

    private fun flushCommandQueue() {
        synchronized(queueLock) {
            val service = terminalService
            if (service != null && service.isSessionReady()) {
                commandQueue.forEach { cmd ->
                    service.sendCommand(cmd)
                }
                commandQueue.clear()
            }
        }
    }

    /**
     * Java: 添加输出监听
     */
    @JvmStatic
    fun addOutputCallback(callback: OnOutputCallback) {
        outputCallbacks.add(callback)
    }

    /**
     * Java: 移除输出监听
     */
    @JvmStatic
    fun removeOutputCallback(callback: OnOutputCallback) {
        outputCallbacks.remove(callback)
    }

    private fun startObservingOutput() {
        // 使用协程观察输出，回调到 Java
        CoroutineScope(Dispatchers.Main).launch {
            terminalService?.outputFlow?.collect { text ->
                mainHandler.post {
                    outputCallbacks.forEach { it.onOutput(text) }
                }
            }
        }
    }

    /**
     * Java: 检查是否就绪
     */
    @JvmStatic
    fun isReady(): Boolean {
        return terminalService?.isSessionReady() == true
    }

    /**
     * Java: 释放资源
     */
    @JvmStatic
    fun release() {
        if (isBound) {
            try {
                appContext.unbindService(serviceConnection)
            } catch (e: Exception) {
                AppLog.w("TerminalController", "Error unbinding service", e)
            }
            isBound = false
        }
        terminalService = null
        outputCallbacks.clear()
        readyCallbacks.clear()
        _isReady.postValue(false)
        isInitializing.set(false)
    }

    /**
     * Java: 获取服务实例（高级用法）
     */
    @JvmStatic
    fun getService(): TerminalService? {
        return terminalService
    }
}
