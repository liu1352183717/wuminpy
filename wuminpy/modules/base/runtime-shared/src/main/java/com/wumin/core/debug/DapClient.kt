// DapClient.kt — Debug Adapter Protocol client for debugpy (core, UI-free).
package com.wumin.core.debug

import org.json.JSONArray
import org.json.JSONObject
import com.wumin.logger.AppLog
import java.io.DataInputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * Thread-safe (aside from lifecycle) DAP transport. Callbacks are invoked on the
 * transport/caller thread; consumers that need the main thread must marshal themselves.
 */
class DapClient {
    enum class State { DISCONNECTED, CONNECTING, INITIALIZED, RUNNING, STOPPED, TERMINATED }

    private val socket = Socket()

    @Volatile private var writer: java.io.OutputStream? = null
    private val closed = AtomicBoolean()
    val initialized = CompletableFuture<Unit>()
    private val sender = Executors.newSingleThreadExecutor { action ->
        Thread(action, "dap-writer").apply { isDaemon = true }
    }
    private var sequence = 0
    private var stopGeneration = 0L
    private val pendingRequests = ConcurrentHashMap<Int, CompletableFuture<JSONObject>>()

    @Volatile var state: State = State.DISCONNECTED
        private set

    @Volatile var transportError: String? = null
        private set

    var onStateChanged: ((State) -> Unit)? = null
    var onStopped: ((reason: String, threadId: Int, allThreadsStopped: Boolean) -> Unit)? = null
    var onOutput: ((text: String, category: String) -> Unit)? = null
    var onTerminated: (() -> Unit)? = null
    var onContinued: (() -> Unit)? = null

    /** One connection per task. Called on the debugger worker. */
    fun connect(port: Int) {
        check(!closed.get())
        updateState(State.CONNECTING)
        socket.connect(InetSocketAddress("127.0.0.1", port), CONNECT_TIMEOUT_MS)
        socket.tcpNoDelay = true
        writer = socket.getOutputStream().buffered()
        val input = DataInputStream(socket.getInputStream().buffered())
        updateState(State.INITIALIZED)
        Thread({
            try {
                while (!closed.get()) {
                    val body = DapWire.read(input) ?: break
                    handleMessage(JSONObject(body))
                }
            } catch (failure: java.io.IOException) {
                reportReadFailure(failure)
            } catch (failure: org.json.JSONException) {
                reportReadFailure(failure)
            } catch (failure: IllegalArgumentException) {
                reportReadFailure(failure)
            } finally {
                cleanup()
            }
        }, "dap-reader").apply { isDaemon = true }.start()
    }

    private fun reportReadFailure(failure: Exception) {
        if (!closed.get()) transportError = failure.message ?: failure.javaClass.simpleName
    }

    fun initialize(): CompletableFuture<JSONObject> {
        val args = JSONObject().apply {
            put("clientID", "wuminpy")
            put("adapterID", "python")
            put("linesStartAt1", true)
            put("columnsStartAt1", true)
            put("pathFormat", "path")
            put("supportsVariableType", true)
            put("supportsVariablePaging", false)
            put("supportsRunInTerminalRequest", false)
        }
        return sendRequest("initialize", args)
    }

    fun attach(): CompletableFuture<JSONObject> {
        val args = JSONObject().apply {
            put("name", "wuminpy")
            put("type", "python")
            put("request", "attach")
            put("justMyCode", false)
            put("redirectOutput", true)
        }
        val response = sendRequest("attach", args)
        response.whenComplete { _, error ->
            if (error != null) initialized.completeExceptionally(error)
        }
        return response
    }

    fun setBreakpoints(sourcePath: String, lines: List<Int>): CompletableFuture<JSONObject> {
        val args = JSONObject()
        args.put("source", JSONObject().apply { put("path", sourcePath) })
        val breakpoints = JSONArray().apply {
            for (line in lines) put(JSONObject().apply { put("line", line) })
        }
        args.put("breakpoints", breakpoints)
        return sendRequest("setBreakpoints", args)
    }

    fun configurationDone(): CompletableFuture<JSONObject> {
        return sendRequest("configurationDone", JSONObject())
    }

    fun resume(threadId: Int) = resumeRequest("continue", threadId)
    fun next(threadId: Int) = resumeRequest("next", threadId)
    fun stepIn(threadId: Int) = resumeRequest("stepIn", threadId)
    fun stepOut(threadId: Int) = resumeRequest("stepOut", threadId)

    // A late successful response must never overwrite a newer stopped event.
    private fun resumeRequest(command: String, threadId: Int): CompletableFuture<JSONObject> {
        val generation = synchronized(this) { stopGeneration }
        return sendRequest(command, JSONObject().put("threadId", threadId)).thenApply { reply ->
            synchronized(this) {
                if (generation == stopGeneration && state == State.STOPPED) updateState(State.RUNNING)
            }
            reply
        }
    }

    fun pause(threadId: Int): CompletableFuture<JSONObject> {
        return sendRequest("pause", JSONObject().apply { put("threadId", threadId) })
    }

    fun threads(): CompletableFuture<JSONObject> = sendRequest("threads", JSONObject())

    fun stackTrace(threadId: Int): CompletableFuture<JSONObject> {
        return sendRequest("stackTrace", JSONObject().apply {
            put("threadId", threadId)
            put("startFrame", 0)
            put("levels", 20)
        })
    }

    fun scopes(frameId: Int): CompletableFuture<JSONObject> {
        return sendRequest("scopes", JSONObject().apply { put("frameId", frameId) })
    }

    fun variables(variablesReference: Int): CompletableFuture<JSONObject> {
        return sendRequest("variables", JSONObject().apply { put("variablesReference", variablesReference) })
    }

    fun evaluate(expression: String, frameId: Int? = null): CompletableFuture<JSONObject> {
        return sendRequest("evaluate", JSONObject().apply {
            put("expression", expression)
            put("context", "repl")
            frameId?.let { put("frameId", it) }
        })
    }

    /** Called after the handshake (initialize/attach/configurationDone) completes. */
    @Synchronized
    fun markRunning() {
        if (state == State.INITIALIZED) updateState(State.RUNNING)
    }

    // Serialize allocation and writes on the same worker. A caller may be the editor main thread.
    private fun sendRequest(command: String, args: JSONObject): CompletableFuture<JSONObject> {
        val future = CompletableFuture<JSONObject>()
        try {
            sender.execute { writeRequest(command, args, future) }
        } catch (failure: RejectedExecutionException) {
            future.completeExceptionally(IllegalStateException("DAP session closed", failure))
        }
        return future
    }

    private fun writeRequest(command: String, args: JSONObject, future: CompletableFuture<JSONObject>) {
        val seq = ++sequence
        pendingRequests[seq] = future
        try {
            val output = writer
            check(output != null && !sender.isShutdown && !closed.get()) { "DAP session closed" }
            val msg = JSONObject().put("type", "request").put("seq", seq)
                .put("command", command).put("arguments", args)
            DapWire.write(output, msg.toString())
        } catch (failure: java.io.IOException) {
            if (!closed.get()) transportError = failure.message
            failRequest(seq, future, failure)
            cleanup()
        } catch (failure: IllegalStateException) {
            failRequest(seq, future, failure)
        } catch (failure: IllegalArgumentException) {
            failRequest(seq, future, failure)
        } catch (failure: org.json.JSONException) {
            failRequest(seq, future, failure)
        }
    }

    private fun failRequest(seq: Int, future: CompletableFuture<JSONObject>, failure: Exception) {
        pendingRequests.remove(seq)
        future.completeExceptionally(failure)
    }

    private fun handleMessage(msg: JSONObject) {
        when (msg.optString("type", "")) {
            "response" -> {
                val requestSeq = msg.optInt("request_seq", -1)
                val future = pendingRequests.remove(requestSeq)
                if (future != null) {
                    if (msg.optBoolean("success", true)) {
                        future.complete(msg)
                    } else {
                        val message = msg.optString("message", "")
                        val errorMsg = message.ifEmpty {
                            msg.optJSONObject("message")?.optString("format", "unknown error")
                                ?: "unknown error"
                        }
                        future.completeExceptionally(RuntimeException(errorMsg))
                    }
                }
            }
            "event" -> {
                val event = msg.optString("event", "")
                val body = msg.optJSONObject("body") ?: JSONObject()
                if (event == "initialized") initialized.complete(Unit)
                handleEvent(event, body)
            }
        }
    }

    private fun handleEvent(event: String, body: JSONObject) {
        when (event) {
            "stopped" -> {
                val reason = body.optString("reason", "unknown")
                val threadId = body.optInt("threadId", 0)
                val allThreadsStopped = body.optBoolean("allThreadsStopped", true)
                updateState(State.STOPPED)
                onStopped?.invoke(reason, threadId, allThreadsStopped)
            }
            "continued" -> {
                updateState(State.RUNNING)
                onContinued?.invoke()
            }
            "output" -> onOutput?.invoke(
                body.optString("output", ""),
                body.optString("category", "stdout"),
            )
            "terminated" -> {
                cleanup()
                onTerminated?.invoke()
            }
            "exited" -> cleanup()
        }
    }

    private fun updateState(newState: State) {
        val changed: Boolean
        synchronized(this) {
            if (closed.get() && newState != State.TERMINATED) return
            if (newState == State.STOPPED) stopGeneration++
            changed = state != newState
            if (changed) state = newState
        }
        if (changed) {
            try {
                onStateChanged?.invoke(newState)
            } catch (e: Exception) {
                AppLog.e(TAG, "state listener failed: ${e.message}", e)
            }
        }
    }

    private fun cleanup() {
        if (!closed.compareAndSet(false, true)) return
        try {
            socket.close()
        } catch (e: java.io.IOException) {
            AppLog.w(TAG, "socket close failed: ${e.message}", e)
        }
        writer = null
        // Drain queued requests so their futures also complete exceptionally.
        sender.shutdown()
        val failure = IllegalStateException(transportError ?: "Debug session ended")
        initialized.completeExceptionally(failure)
        for (future in pendingRequests.values) future.completeExceptionally(failure)
        pendingRequests.clear()
        updateState(State.TERMINATED)
    }

    // Task completion and DAP replies arrive over different transports. Stop
    // accepting commands, but let the reader deliver the actual replies.
    internal fun releaseAfterReplies(scheduleTimeout: (Runnable) -> Unit) {
        sender.shutdown()
        val pending = pendingRequests.values.toTypedArray()
        if (pending.isEmpty()) {
            cleanup()
            return
        }
        scheduleTimeout(Runnable { cleanup() })
        val remaining = AtomicInteger(pending.size)
        for (request in pending) {
            request.whenComplete { _, _ ->
                if (remaining.decrementAndGet() == 0) cleanup()
            }
        }
    }

    fun release() = cleanup()

    companion object {
        private const val TAG = "DapClient"
        private const val CONNECT_TIMEOUT_MS = 3000
    }
}
