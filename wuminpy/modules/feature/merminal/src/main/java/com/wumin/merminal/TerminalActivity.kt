package com.wumin.merminal


import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.os.IBinder
import com.wumin.logger.AppLog
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
import androidx.lifecycle.Observer
import com.wumin.merminal.composable.SessionController
import com.wumin.merminal.composable.Terminal
import com.wumin.merminal.view.ShellTermSession

class TerminalActivity : com.wumin.core.ui.BaseHostActivity() {

    override fun paintsPageBackground(): Boolean = false


    private var terminalService: TerminalService? = null
    private var isBound = false
    private val sessionState = mutableStateOf<ShellTermSession?>(null)
    private var isServiceReady by mutableStateOf(false)

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as TerminalService.LocalBinder
            terminalService = binder.getService()
            isBound = true

            // 观察服务就绪状态
            terminalService?.isReady?.observe(this@TerminalActivity) { ready ->
                isServiceReady = ready == true
                if (ready == true) {
                    // 服务就绪后获取会话
                    terminalService?.sessionLiveData?.observe(
                        this@TerminalActivity,
                        Observer { session ->
                            AppLog.d(
                                "TerminalActivity",
                                "Session updated: $session, isRunning=${session?.isRunning()}"
                            )
                            sessionState.value = session
                        })
                }
            }

            terminalService?.setSessionFinishedListener(object :
                TerminalService.SessionFinishedListener {
                override fun onSessionFinished() {
                    // 会话结束，服务会自动重建
                }
            })
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            isBound = false
            terminalService = null
            sessionState.value = null
            isServiceReady = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.BLACK
        // 使用 TerminalController 初始化，确保与外部调用一致
        TerminalController.init(this) { ready ->
            AppLog.d("TerminalActivity", "TerminalController ready: $ready")
            if (ready) {
                // 绑定到服务以获取直接引用
                bindToService()
            }
        }

        setContent {
            val context = LocalContext.current
            val customTypeface = remember {
                Typeface.createFromAsset(context.assets, "fonts/JetBrainsMono-Regular.ttf")
            }

            val session = sessionState.value

            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(
                    modifier = Modifier
                        .background(MaterialTheme.colorScheme.surface)
                        .fillMaxSize()
                        // 底色铺满整屏，正文避开状态栏与手势条
                        .systemBarsPadding()
                ) {
                    when {
                        !isServiceReady -> {
                            Text("正在初始化终端服务...")
                        }

                        session != null && session.isRunning() -> {
                            val sessionController = remember(session) {
                                SessionController(session) // 使用已有会话
                            }
                            Terminal(
                                sessionController = sessionController,
                                typeface = customTypeface
                            )
                        }

                        session == null -> {
                            Text("正在连接终端...")
                        }

                        else -> {
                            Text("终端已结束，正在重新启动...")
                        }
                    }
                }
            }
        }
    }

    private fun bindToService() {
        val intent = Intent(this, TerminalService::class.java)
        bindService(intent, connection, Context.BIND_AUTO_CREATE)
    }

    /**
     * 终端是固定的深色控制台，不跟随界面效果。
     *
     * <p>让它跟着走会露馅：窗口背景是主题的浅色渐变，而 Compose 的 Surface 是
     * `darkColorScheme()` 的近黑，两者在状态栏那一条直接拼接，看起来像两块贴在一起。</p>
     */
    override fun participatesInEffect(): Boolean = false

    /** 全屏 Compose，自己补 inset，避免和基类叠加。 */
    override fun handlesOwnInsets(): Boolean = true

    @Suppress("DEPRECATION")
    override fun onResume() {
        super.onResume()
        // 窗口底色、状态栏、导航栏一起压深，终端才是一整块
        val bg = 0xFF141218.toInt()  // = darkColorScheme().surface，状态栏与终端正文同色
        window.setBackgroundDrawable(ColorDrawable(bg))
        window.statusBarColor = bg
        window.navigationBarColor = bg
        WindowCompat.getInsetsController(window, window.decorView).run {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
    }

    override fun onDestroy() {
        if (isBound) {
            unbindService(connection)
            isBound = false
        }
        super.onDestroy()
    }
}