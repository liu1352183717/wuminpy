// DebuggerController.kt — editor adapter over the shared DebugSessionManager.
package com.wumin.codeeditor.debug

import android.os.Handler
import android.os.Looper
import com.wumin.core.debug.DapClient
import com.wumin.core.debug.DebugSessionManager
import com.wumin.core.debug.StackFrame
import com.wumin.core.debug.Variable
import com.wumin.logger.AppLog

/**
 * Thin adapter used by EditorActivity/DebuggerPanel. All session state, DAP transport,
 * breakpoint storage and agent-facing operations live in [DebugSessionManager].
 */
class DebuggerController(
    private val scriptRunner: (filePath: String, isDebug: Boolean) -> String,
    private val scriptStopper: (scriptId: String) -> Unit
) {
    private val manager = DebugSessionManager.getInstance()
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile private var currentScriptId: String? = null

    val isDebugging: Boolean
        get() = currentScriptId?.let { manager.isActive(it) } ?: false

    val currentThreadId: Int
        get() = currentScriptId?.let { manager.currentThreadId(it) } ?: 0

    var onStateChanged: ((DapClient.State) -> Unit)? = null
    var onStoppedAtLine: ((line: Int, filePath: String) -> Unit)? = null
    var onVariablesReceived: ((List<Variable>) -> Unit)? = null
    var onStackTraceReceived: ((List<StackFrame>) -> Unit)? = null
    var onDebugOutput: ((text: String, isError: Boolean) -> Unit)? = null
    var onBreakpointsChanged: (() -> Unit)? = null
    var onDebugEnded: (() -> Unit)? = null

    private val sessionListener = object : DebugSessionManager.Listener {
        override fun onBreakpointsChanged(filePath: String) {
            onBreakpointsChanged?.invoke()
        }

        override fun onStateChanged(taskId: String, state: DebugSessionManager.State) {
            if (taskId != currentScriptId) return
            val mapped = when (state) {
                DebugSessionManager.State.PENDING,
                DebugSessionManager.State.WAITING_ENDPOINT,
                DebugSessionManager.State.CONNECTING,
                DebugSessionManager.State.HANDSHAKING -> DapClient.State.CONNECTING
                DebugSessionManager.State.RUNNING -> DapClient.State.RUNNING
                DebugSessionManager.State.STOPPED -> DapClient.State.STOPPED
                DebugSessionManager.State.TERMINATED,
                DebugSessionManager.State.FAILED -> DapClient.State.TERMINATED
            }
            onStateChanged?.invoke(mapped)
        }

        @Suppress("TooGenericExceptionCaught")
        override fun onStopped(taskId: String, reason: String, threadId: Int, allThreadsStopped: Boolean) {
            if (taskId != currentScriptId) return
            AppLog.i(TAG, "onStopped: reason=$reason threadId=$threadId")
            Thread {
                try {
                    val frames = manager.fetchStackFrames(taskId, threadId, FETCH_TIMEOUT_MS)
                    if (frames.isEmpty()) return@Thread
                    val top = frames[0]
                    AppLog.i(TAG, "Stack top: ${top.sourcePath ?: ""}:${top.line} ${top.name}")
                    mainHandler.post {
                        if (taskId == currentScriptId) {
                            onStoppedAtLine?.invoke(top.line, top.sourcePath ?: "")
                        }
                    }
                    fetchVariablesInto(taskId, top.id)
                    try {
                        manager.fetchThreads(taskId, FETCH_TIMEOUT_MS)
                    } catch (e: Exception) {
                        AppLog.w(TAG, "fetchThreads after stop failed: ${e.message}", e)
                    }
                } catch (e: Exception) {
                    AppLog.e(TAG, "onStopped stack fetch failed: ${e.message}", e)
                }
            }.start()
        }

        override fun onContinued(taskId: String) {
            if (taskId == currentScriptId) onStoppedAtLine?.invoke(-1, "")
        }

        override fun onOutput(taskId: String, text: String, isError: Boolean) {
            if (taskId == currentScriptId) onDebugOutput?.invoke(text, isError)
        }

        override fun onTerminated(taskId: String, error: String?) {
            if (taskId != currentScriptId) return
            currentScriptId = null
            if (error != null) {
                onDebugOutput?.invoke(error, true)
                // The script is blocked waiting for a debugger that will never attach.
                scriptStopper(taskId)
            }
            onDebugEnded?.invoke()
        }
    }

    init {
        manager.addListener(sessionListener)
    }

    fun startDebug(filePath: String) {
        synchronized(this) {
            if (isDebugging) return
            val id = scriptRunner(filePath, true)
            if (id.isNullOrBlank()) {
                onDebugEnded?.invoke()
                return
            }
            currentScriptId = id
            try {
                manager.openSession(id, filePath)
            } catch (e: Exception) {
                currentScriptId = null
                onDebugOutput?.invoke("无法启动调试会话: ${e.message}", true)
                scriptStopper(id)
                onDebugEnded?.invoke()
            }
        }
    }

    fun stopDebug() {
        val id = currentScriptId ?: return
        currentScriptId = null
        manager.stopSession(id)
        scriptStopper(id)
        onDebugEnded?.invoke()
    }

    @Suppress("FunctionNaming")
    fun continue_() = step("continue")
    fun stepOver() = step("next")
    fun stepInto() = step("stepIn")
    fun stepOut() = step("stepOut")

    private fun step(command: String) {
        val id = currentScriptId ?: return
        val tid = currentThreadId
        Thread {
            try {
                AppLog.d(TAG, "$command: sending, threadId=$tid")
                manager.control(id, command, tid, CONTROL_TIMEOUT_MS)
                AppLog.d(TAG, "$command: OK")
            } catch (e: Exception) {
                AppLog.e(TAG, "$command failed: ${e.message}", e)
            }
        }.start()
    }

    fun addBreakpoint(filePath: String, line: Int) {
        manager.addBreakpoint(filePath, line)
    }

    fun removeBreakpoint(filePath: String, line: Int) {
        manager.removeBreakpoint(filePath, line)
    }

    fun getBreakpoints(filePath: String): Set<Int> = manager.getBreakpoints(filePath)

    fun clearAllBreakpoints(filePath: String?) {
        manager.clearBreakpoints(filePath)
    }

    fun refreshVariables(frameId: Int) {
        val id = currentScriptId ?: return
        Thread {
            try {
                fetchVariablesInto(id, frameId)
            } catch (e: Exception) {
                AppLog.e(TAG, "refreshVariables failed: ${e.message}", e)
            }
        }.start()
    }

    private fun fetchVariablesInto(taskId: String, frameId: Int) {
        try {
            val vars = manager.fetchVariables(taskId, frameId, FETCH_TIMEOUT_MS)
            mainHandler.post {
                if (taskId == currentScriptId) onVariablesReceived?.invoke(vars)
            }
        } catch (e: Exception) {
            AppLog.e(TAG, "fetchVariables failed: ${e.message}", e)
        }
    }

    fun refreshStackTrace(threadId: Int = currentThreadId) {
        val id = currentScriptId ?: return
        val tid = if (threadId > 0) threadId else currentThreadId
        Thread {
            try {
                val frames = manager.fetchStackFrames(id, tid, FETCH_TIMEOUT_MS)
                mainHandler.post {
                    if (id == currentScriptId) onStackTraceReceived?.invoke(frames)
                }
            } catch (e: Exception) {
                AppLog.e(TAG, "refreshStackTrace failed: ${e.message}", e)
            }
        }.start()
    }

    fun release() {
        if (currentScriptId != null) stopDebug()
        manager.removeListener(sessionListener)
    }

    companion object {
        private const val TAG = "DebuggerController"
        private const val FETCH_TIMEOUT_MS = 5_000L
        private const val CONTROL_TIMEOUT_MS = 10_000L
    }
}
