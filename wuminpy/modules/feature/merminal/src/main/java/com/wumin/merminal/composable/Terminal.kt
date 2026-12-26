package com.wumin.merminal.composable

import android.graphics.Typeface
import android.view.KeyEvent
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.wumin.merminal.view.TermSessionCallback
import com.wumin.merminal.view.TermViewClient
import com.wumin.merminal.view.TerminalView

@Composable
fun Terminal(
    modifier: Modifier = Modifier,
    sessionController: SessionController,
    colorScheme: TerminalColorScheme = TerminalDefaults.terminalColors(),
    typeface: Typeface? = null, // 新增参数
) {
    val context = LocalContext.current
    val focusRequester = remember { FocusRequester() }
    val terminalView = remember {
        TerminalView(context).apply {
            isFocusable = true
            isFocusableInTouchMode = true
        }
    }
    val shortcutKeyController = remember { ShortcutKeyController() }
    val sessionCallback = remember { TermSessionCallback(terminalView) }
    val session = remember { sessionController.create(sessionCallback) }

    DisposableEffect(Unit) {
        onDispose {
            session.removeChangeCallback(sessionCallback)
        }
    }
    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }
    Scaffold(contentWindowInsets = WindowInsets(0, 0, 0, 0), bottomBar = {
        ShortcutKey(shortcutKeyController = shortcutKeyController, onPressKey = {
            terminalView.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, it))
            terminalView.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, it))
        }, onWriteSymbol = {
            session.write(it)
        })
    }) {
        AndroidView(
            factory = {
                terminalView
            },
            modifier = modifier
                .fillMaxSize()
                .focusRequester(focusRequester)
                .padding(it),
            update = { terminalView ->
                terminalView.setBackgroundColor(colorScheme.background.toArgb())

                // 设置字体（如果传入）
                if (typeface != null) {
                    terminalView.setTypeface(typeface)
                }
                val viewClient =
                    TermViewClient(context, terminalView, session, shortcutKeyController)
                session.colorScheme = colorScheme.toEmulatorColors()
                terminalView.setEnableWordBasedIme(false)
                terminalView.setTerminalViewClient(viewClient)
                terminalView.attachSession(session)
                terminalView.requestFocus()
            }
        )
    }
}

private fun TerminalColorScheme.toEmulatorColors() =
    com.wumin.merminal.core.TerminalColorScheme().apply {
        updateWith(
            this@toEmulatorColors.text.toArgb(),
            this@toEmulatorColors.background.toArgb(),
            this@toEmulatorColors.cursor.toArgb(),
            mutableMapOf()
        )
    }

@Composable
fun rememberSessionController(
    shellPath: String = "/system/bin/sh",
    shellArgs: Array<String> = emptyArray(),
    command: String? = null,
    currentWorkingDirectory: String,
    environment: MutableMap<String, String> = systemEnvironment(),
) = remember(shellPath, shellArgs,command, currentWorkingDirectory, environment) {
    SessionController(
        shellPath,
        shellArgs,
        command,
        currentWorkingDirectory,
        environment
    )
}

fun systemEnvironment() = mutableMapOf(
    "HOME" to "/data/data/com.wumin.wuminpy/files/home",
    "PWD" to "/data/data/com.wumin.wuminpy/files/home",
)