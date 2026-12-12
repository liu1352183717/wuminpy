package com.wumin.merminal.composable

import com.wumin.merminal.core.TerminalSession.SessionChangedCallback
import com.wumin.merminal.view.ShellTermSession

class SessionController {
    private var session: ShellTermSession? = null
    private var params: Params? = null

    // 原有构造函数（用于创建新会话）
    constructor(
        shellPath: String = "/system/bin/sh",
        shellArgs: Array<String> = emptyArray(),
        command: String? = null,
        currentWorkingDirectory: String,
        environment: MutableMap<String, String> = systemEnvironment(),
    ) {
        this.params = Params(shellPath, shellArgs, command, currentWorkingDirectory, environment)
    }

    // 新增：包装已有会话
    constructor(existingSession: ShellTermSession) {
        this.session = existingSession
    }

    fun create(callback: SessionChangedCallback): ShellTermSession {
        if (session == null && params != null) {
            val environmentList = mutableListOf<String>()
            params!!.environment.forEach { (k, v) -> environmentList.add("$k=$v") }
            session = ShellTermSession(
                params!!.shellPath,
                params!!.currentWorkingDirectory,
                params!!.shellArgs,
                environmentList.toTypedArray(),
                callback,
                params!!.command
            )
        }
        session?.addChangeCallback(callback)
        return session!!
    }

    private data class Params(
        val shellPath: String,
        val shellArgs: Array<String>,
        val command: String?,
        val currentWorkingDirectory: String,
        val environment: MutableMap<String, String>
    )
}