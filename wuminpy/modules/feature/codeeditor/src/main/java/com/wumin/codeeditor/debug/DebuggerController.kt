// DebuggerController.kt — coordinates DAP client, breakpoints, and editor UI
package com.wumin.codeeditor.debug

import android.os.Handler
import android.os.Looper
import com.wumin.logger.AppLog
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CompletableFuture

data class Variable(
    val name: String,
    val value: String,
    val type: String?,
    val variablesReference: Int
)

data class StackFrame(
    val id: Int,
    val name: String,
    val sourcePath: String?,
    val line: Int
)

data class Scope(
    val name: String,
    val variablesReference: Int
)

class DebuggerController(
    private val scriptRunner: (filePath: String, isDebug: Boolean) -> String,
    private val scriptStopper: (scriptId: String) -> Unit
) {
    val dapClient = DapClient()
    private val breakpoints = mutableMapOf<String, MutableSet<Int>>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var currentScriptId: String? = null
    private var pollConnectJob: Thread? = null

    var isDebugging: Boolean = false
        private set
    @Volatile var currentThreadId: Int = 0
        private set

    var onStateChanged: ((DapClient.State) -> Unit)? = null
    var onStoppedAtLine: ((line: Int, filePath: String) -> Unit)? = null
    var onVariablesReceived: ((List<Variable>) -> Unit)? = null
    var onStackTraceReceived: ((List<StackFrame>) -> Unit)? = null
    var onDebugOutput: ((text: String, isError: Boolean) -> Unit)? = null
    var onDebugEnded: (() -> Unit)? = null

    fun startDebug(filePath: String) {
        if (isDebugging) return
        if (!breakpoints.containsKey(filePath)) {
            breakpoints[filePath] = mutableSetOf()
        }

        dapClient.onStateChanged = { state ->
            mainHandler.post {
                when (state) {
                    DapClient.State.TERMINATED -> {
                        isDebugging = false
                        onDebugEnded?.invoke()
                    }
                    else -> {}
                }
                onStateChanged?.invoke(state)
            }
        }

        dapClient.onStopped = { reason, threadId, _ ->
            currentThreadId = threadId
            AppLog.i(TAG, "onStopped: reason=$reason threadId=$threadId")
            // Run DAP requests on background thread — this callback is invoked on main thread
            Thread {
                dapClient.stackTrace(threadId).thenAccept { resp ->
                    val body = resp.optJSONObject("body") ?: return@thenAccept
                    val frames = body.optJSONArray("stackFrames") ?: return@thenAccept
                    if (frames.length() > 0) {
                        val topFrame = frames.getJSONObject(0)
                        val source = topFrame.optJSONObject("source")
                        val line = topFrame.optInt("line", 0)
                        val path = source?.optString("path", "") ?: ""
                        AppLog.i(TAG, "Stack top: $path:$line ${topFrame.optString("name", "?")}")
                        mainHandler.post {
                            onStoppedAtLine?.invoke(line, path)
                        }
                        val frameId = topFrame.optInt("id", 0)
                        refreshVariables(frameId)
                    }
                }
                dapClient.threads().thenAccept { resp ->
                    val body = resp.optJSONObject("body") ?: return@thenAccept
                    val threads = body.optJSONArray("threads")
                    AppLog.d(TAG, "Threads: ${threads?.length() ?: 0}")
                }
            }.start()
        }

        dapClient.onOutput = { text, category ->
            mainHandler.post {
                onDebugOutput?.invoke(text, category == "stderr")
            }
        }

        dapClient.onContinued = {
            mainHandler.post {
                onStoppedAtLine?.invoke(-1, "") // -1 = clear highlight
            }
        }

        dapClient.onTerminated = {
            mainHandler.post {
                isDebugging = false
                onDebugEnded?.invoke()
            }
        }

        // Start the Python script with isDebug=true
        currentScriptId = scriptRunner(filePath, true)
        isDebugging = true

        // Poll for debugpy port, then connect and go through DAP handshake
        startPollConnect(filePath)
    }

    fun stopDebug() {
        pollConnectJob?.interrupt()
        pollConnectJob = null
        Thread {
            try { dapClient.disconnect() } catch (_: Exception) {}
        }.start()
        currentScriptId?.let { scriptStopper(it) }
        currentScriptId = null
        isDebugging = false
        onDebugEnded?.invoke()
    }

    // All DAP network I/O must run off the main thread
    fun continue_() { step("continue") { dapClient.continue_(currentThreadId) } }
    fun stepOver()  { step("next")     { dapClient.next(currentThreadId) } }
    fun stepInto()  { step("stepIn")   { dapClient.stepIn(currentThreadId) } }
    fun stepOut()   { step("stepOut")  { dapClient.stepOut(currentThreadId) } }

    private fun step(name: String, action: () -> CompletableFuture<JSONObject>) {
        val tid = currentThreadId
        Thread {
            try {
                AppLog.d(TAG, "$name: sending, threadId=$tid")
                action().get(10, java.util.concurrent.TimeUnit.SECONDS)
                AppLog.d(TAG, "$name: OK")
            } catch (e: Exception) {
                AppLog.e(TAG, "$name: failed: ${e.message}", e)
            }
        }.start()
    }

    fun addBreakpoint(filePath: String, line: Int) {
        val set = breakpoints.getOrPut(filePath) { mutableSetOf() }
        set.add(line)
        if (isDebugging) {
            syncBreakpoints(filePath)
        }
    }

    fun removeBreakpoint(filePath: String, line: Int) {
        breakpoints[filePath]?.remove(line)
        if (isDebugging) {
            syncBreakpoints(filePath)
        }
    }

    fun getBreakpoints(filePath: String): Set<Int> {
        return breakpoints[filePath]?.toSet() ?: emptySet()
    }

    fun clearAllBreakpoints(filePath: String?) {
        if (filePath != null) {
            breakpoints[filePath]?.clear()
            if (isDebugging) syncBreakpoints(filePath)
        } else {
            breakpoints.clear()
        }
    }

    fun refreshVariables(frameId: Int) {
        dapClient.scopes(frameId).thenAccept { resp ->
            val body = resp.optJSONObject("body") ?: return@thenAccept
            val scopesArr = body.optJSONArray("scopes") ?: return@thenAccept
            val scopes = (0 until scopesArr.length()).map { scopesArr.getJSONObject(it) }
            AppLog.d(TAG, "Scopes: ${scopes.map { it.optString("name") }}")
            // Fetch variables from all scopes (Locals + Globals)
            val targetScopes = scopes.filter {
                val name = it.optString("name")
                name == "Locals" || name == "Globals" || name == "Local"
            }
            if (targetScopes.isEmpty()) return@thenAccept

            val allVars = mutableListOf<Variable>()
            var remaining = targetScopes.size
            for (scope in targetScopes) {
                val scopeName = scope.optString("name")
                val vr = scope.optInt("variablesReference", 0)
                if (vr <= 0) {
                    remaining--
                    if (remaining == 0) postVariables(allVars)
                    continue
                }
                dapClient.variables(vr).thenAccept { varsResp ->
                    val varsBody = varsResp.optJSONObject("body")
                    val varsArray = varsBody?.optJSONArray("variables")
                    if (varsArray != null) {
                        // Add scope header
                        allVars.add(Variable("── $scopeName ──", "", null, 0))
                        for (i in 0 until varsArray.length()) {
                            val v = varsArray.getJSONObject(i)
                            allVars.add(Variable(
                                name = v.optString("name", "?"),
                                value = v.optString("value", ""),
                                type = v.optString("type", null),
                                variablesReference = v.optInt("variablesReference", 0)
                            ))
                        }
                    }
                    remaining--
                    if (remaining == 0) postVariables(allVars)
                }.exceptionally { ex ->
                    AppLog.e(TAG, "Failed to get variables for $scopeName: ${ex.message}")
                    remaining--
                    if (remaining == 0) postVariables(allVars)
                    null
                }
            }
        }.exceptionally { ex ->
            AppLog.e(TAG, "Failed to get scopes: ${ex.message}")
            null
        }
    }

    private fun postVariables(vars: List<Variable>) {
        mainHandler.post { onVariablesReceived?.invoke(vars) }
    }

    fun refreshStackTrace(threadId: Int = currentThreadId) {
        Thread {
            dapClient.stackTrace(threadId).thenAccept { resp ->
                val body = resp.optJSONObject("body") ?: return@thenAccept
                val frames = body.optJSONArray("stackFrames") ?: return@thenAccept
                val result = mutableListOf<StackFrame>()
                for (i in 0 until frames.length()) {
                    val f = frames.getJSONObject(i)
                    result.add(StackFrame(
                        id = f.optInt("id", 0),
                        name = f.optString("name", "?"),
                        sourcePath = f.optJSONObject("source")?.optString("path"),
                        line = f.optInt("line", 0)
                    ))
                }
                mainHandler.post { onStackTraceReceived?.invoke(result) }
            }
        }.start()
    }

    private fun syncBreakpoints(filePath: String) {
        val lines = breakpoints[filePath]?.toList() ?: emptyList()
        Thread {
            dapClient.setBreakpoints(filePath, lines)
        }.start()
    }

    private fun startPollConnect(filePath: String) {
        pollConnectJob = Thread {
            try {
                // Wait a moment for debugpy Python init to finish
                AppLog.d(TAG, "Waiting 500ms for debugpy startup...")
                Thread.sleep(500)

                var handshakeDone = false
                for (i in 0 until 15) {
                    if (Thread.interrupted()) return@Thread
                    AppLog.d(TAG, "DAP connect attempt ${i + 1}/15, current state=${dapClient.state}")
                    try {
                        // Force state reset for retry (defense against stale main-thread posts)
                        dapClient.state = DapClient.State.DISCONNECTED
                        dapClient.connect()

                        var waits = 0
                        while (dapClient.state != DapClient.State.INITIALIZED && waits < 50) {
                            Thread.sleep(100)
                            waits++
                        }
                        AppLog.d(TAG, "After connect: state=${dapClient.state} (waited ${waits * 100}ms)")

                        if (dapClient.state != DapClient.State.INITIALIZED) {
                            AppLog.w(TAG, "connect() did not reach INITIALIZED, retrying")
                            dapClient.release()
                            dapClient.state = DapClient.State.DISCONNECTED
                            Thread.sleep(500)
                            continue
                        }

                        AppLog.d(TAG, "Sending initialize...")
                        dapClient.initialize().get(10, java.util.concurrent.TimeUnit.SECONDS)
                        AppLog.d(TAG, "initialize OK, waiting for initialized...")
                        var waitInit = 0
                        while (!dapClient.isInitialized && waitInit < 30) {
                            Thread.sleep(200)
                            waitInit++
                        }
                        AppLog.d(TAG, "initialized=${dapClient.isInitialized}, sending attach (no-wait)...")
                        // Fire-and-forget: debugpy's attach may not respond in listen+wait_for_client mode.
                        // configurationDone is what actually unblocks wait_for_client().
                        dapClient.attachNoWait()
                        Thread.sleep(300)

                        for ((path, lines) in breakpoints) {
                            if (lines.isNotEmpty()) {
                                AppLog.d(TAG, "Setting ${lines.size} breakpoints for $path")
                                dapClient.setBreakpoints(path, lines.toList()).get()
                            }
                        }

                        AppLog.d(TAG, "Sending configurationDone...")
                        dapClient.configurationDone().get()
                        // Transition to RUNNING — script is now executing
                        mainHandler.post {
                            dapClient.state = DapClient.State.RUNNING
                            dapClient.onStateChanged?.invoke(DapClient.State.RUNNING)
                        }
                        handshakeDone = true
                        AppLog.i(TAG, "DAP handshake complete, script executing")
                        break
                    } catch (e: Exception) {
                        AppLog.e(TAG, "DAP attempt ${i + 1} failed: ${e.message}", e)
                        dapClient.release()
                        dapClient.state = DapClient.State.DISCONNECTED
                        Thread.sleep(500)
                    }
                }
                if (!handshakeDone) {
                    AppLog.e(TAG, "DAP handshake failed after 15 retries")
                    mainHandler.post { stopDebug() }
                }
            } catch (e: Exception) {
                AppLog.e(TAG, "DAP connection failed: ${e.message}")
                mainHandler.post { stopDebug() }
            }
        }.apply {
            name = "dap-connect"
            isDaemon = true
            start()
        }
    }

    fun release() {
        pollConnectJob?.interrupt()
        pollConnectJob = null
        dapClient.release()
        breakpoints.clear()
        isDebugging = false
    }

    companion object {
        private const val TAG = "DebuggerController"
    }
}
