package com.wumin.merminal

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.os.IBinder
import androidx.compose.ui.graphics.toArgb
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
import com.wumin.merminal.composable.SessionController
import com.wumin.merminal.composable.Terminal
import com.wumin.merminal.view.ShellTermSession

class TerminalActivity : com.wumin.core.ui.BaseHostActivity() {

    override fun paintsPageBackground(): Boolean = false

    private var isBound = false
    private val sessionState = mutableStateOf<ShellTermSession?>(null)
    private var isServiceReady by mutableStateOf(false)

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as TerminalService.LocalBinder
            val terminal = binder.getService()
            val owner = this@TerminalActivity
            terminal.sessionLiveData.observe(owner) { session ->
                sessionState.value = session
                isServiceReady = true
                if (session == null && !isFinishing) finish()
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            sessionState.value = null
            isServiceReady = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val intent = Intent(this, TerminalService::class.java).setAction(TerminalService.OPEN_TERMINAL)
        startService(intent)
        isBound = bindService(intent, connection, Context.BIND_AUTO_CREATE)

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
                        // 统一避开系统栏和输入法，内部 Scaffold 不再重复补边。
                        .safeDrawingPadding()
                ) {
                    when {
                        !isServiceReady -> {
                            Text("正在初始化终端服务...")
                        }

                        session != null && session.isRunning() -> {
                            key(session) {
                                Terminal(
                                    sessionController = remember { SessionController(session) },
                                    typeface = customTypeface
                                )
                            }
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
        val bg = darkColorScheme().surface.toArgb()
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
        // 页面退出不再结束终端：会话由服务保留，输入 exit 结束。
        super.onDestroy()
    }
}
