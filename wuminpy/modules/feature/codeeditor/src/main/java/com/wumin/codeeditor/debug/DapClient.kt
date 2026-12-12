// DapClient.kt — Debug Adapter Protocol client for debugpy
package com.wumin.codeeditor.debug

import android.os.Handler
import android.os.Looper
import com.wumin.logger.AppLog
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.Socket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class DapClient(
    private val host: String = "127.0.0.1",
    private val port: Int = 5678
) {
    enum class State { DISCONNECTED, CONNECTING, INITIALIZED, RUNNING, STOPPED, TERMINATED }

    private var socket: Socket? = null
    private var writer: OutputStreamWriter? = null
    private var reader: BufferedReader? = null
    private var readerThread: Thread? = null
    private val seqCounter = AtomicInteger(0)
    private val pendingRequests = ConcurrentHashMap<Int, CompletableFuture<JSONObject>>()

    @Volatile var state: State = State.DISCONNECTED
        internal set

    private val mainHandler = Handler(Looper.getMainLooper())

    var onStateChanged: ((State) -> Unit)? = null
    var onStopped: ((reason: String, threadId: Int, allThreadsStopped: Boolean) -> Unit)? = null
    var onOutput: ((text: String, category: String) -> Unit)? = null
    var onTerminated: (() -> Unit)? = null
    var onContinued: (() -> Unit)? = null
    var onSockets: ((host: String, port: Int) -> Unit)? = null
    @Volatile var debugpySockets: Pair<String, Int>? = null
        private set
    @Volatile var isInitialized: Boolean = false
        private set

    fun connect() {
        if (state != State.DISCONNECTED) return
        setState(State.CONNECTING)
        Thread {
            try {
                socket = Socket(host, port)
                socket?.tcpNoDelay = true
                writer = OutputStreamWriter(socket!!.getOutputStream(), Charsets.UTF_8)
                reader = BufferedReader(InputStreamReader(socket!!.getInputStream(), Charsets.UTF_8))
                startReaderThread()
                setState(State.INITIALIZED)
            } catch (e: Exception) {
                AppLog.e(TAG, "Failed to connect to debugpy: ${e.message}")
                setState(State.DISCONNECTED)
            }
        }.start()
    }

    fun disconnect() {
        try {
            sendRequestNoWait("disconnect", JSONObject().apply {
                put("terminateDebuggee", true)
            })
        } catch (_: Exception) {}
        cleanup()
    }

    fun initialize(): CompletableFuture<JSONObject> {
        return sendRequest("initialize", JSONObject().apply {
            put("clientID", "wuminpy-editor")
            put("adapterID", "python")
            put("linesStartAt1", true)
            put("columnsStartAt1", true)
            put("pathFormat", "path")
            put("supportsVariableType", true)
            put("supportsVariablePaging", false)
            put("supportsRunInTerminalRequest", false)
        })
    }

    fun attach(host: String, port: Int): CompletableFuture<JSONObject> {
        return sendRequest("attach", JSONObject().apply {
            put("name", "wuminpy")
            put("type", "python")
            put("request", "attach")
            put("justMyCode", false)
            put("connect", JSONObject().apply {
                put("host", host)
                put("port", port)
            })
        })
    }

    /** Fire-and-forget attach — the response may never come in listen+wait_for_client mode */
    fun attachNoWait() {
        sendRequestNoWait("attach", JSONObject().apply {
            put("name", "wuminpy")
            put("type", "python")
            put("request", "attach")
            put("justMyCode", false)
            put("debugOptions", org.json.JSONArray().apply {
                put("RedirectOutput")
            })
        })
    }

    fun setBreakpoints(sourcePath: String, lines: List<Int>): CompletableFuture<JSONObject> {
        val args = JSONObject()
        args.put("source", JSONObject().apply { put("path", sourcePath) })
        args.put("breakpoints", org.json.JSONArray().apply {
            for (line in lines) {
                put(JSONObject().apply { put("line", line) })
            }
        })
        return sendRequest("setBreakpoints", args)
    }

    fun setFunctionBreakpoints(names: List<String>): CompletableFuture<JSONObject> {
        return sendRequest("setFunctionBreakpoints", JSONObject().apply {
            put("breakpoints", org.json.JSONArray().apply {
                for (name in names) put(JSONObject().apply { put("name", name) })
            })
        })
    }

    fun configurationDone(): CompletableFuture<JSONObject> {
        return sendRequest("configurationDone", JSONObject())
    }

    fun continue_(threadId: Int = 0): CompletableFuture<JSONObject> {
        setState(State.RUNNING)
        return sendRequest("continue", JSONObject().apply {
            put("threadId", threadId)
        })
    }

    fun next(threadId: Int): CompletableFuture<JSONObject> {
        setState(State.RUNNING)
        return sendRequest("next", JSONObject().apply {
            put("threadId", threadId)
        })
    }

    fun stepIn(threadId: Int): CompletableFuture<JSONObject> {
        setState(State.RUNNING)
        return sendRequest("stepIn", JSONObject().apply {
            put("threadId", threadId)
        })
    }

    fun stepOut(threadId: Int): CompletableFuture<JSONObject> {
        setState(State.RUNNING)
        return sendRequest("stepOut", JSONObject().apply {
            put("threadId", threadId)
        })
    }

    fun pause(threadId: Int): CompletableFuture<JSONObject> {
        return sendRequest("pause", JSONObject().apply {
            put("threadId", threadId)
        })
    }

    fun threads(): CompletableFuture<JSONObject> {
        return sendRequest("threads", JSONObject())
    }

    fun stackTrace(threadId: Int): CompletableFuture<JSONObject> {
        return sendRequest("stackTrace", JSONObject().apply {
            put("threadId", threadId)
            put("startFrame", 0)
            put("levels", 20)
        })
    }

    fun scopes(frameId: Int): CompletableFuture<JSONObject> {
        return sendRequest("scopes", JSONObject().apply {
            put("frameId", frameId)
        })
    }

    fun variables(variablesReference: Int): CompletableFuture<JSONObject> {
        return sendRequest("variables", JSONObject().apply {
            put("variablesReference", variablesReference)
        })
    }

    fun evaluate(expression: String, frameId: Int? = null): CompletableFuture<JSONObject> {
        return sendRequest("evaluate", JSONObject().apply {
            put("expression", expression)
            put("context", "repl")
            frameId?.let { put("frameId", it) }
        })
    }

    // ── Internal ──

    private fun sendRequest(command: String, args: JSONObject): CompletableFuture<JSONObject> {
        val future = CompletableFuture<JSONObject>()
        val seq = seqCounter.incrementAndGet()
        pendingRequests[seq] = future
        val msg = JSONObject().apply {
            put("type", "request")
            put("seq", seq)
            put("command", command)
            put("arguments", args)
        }
        sendMessage(msg)
        return future
    }

    private fun sendRequestNoWait(command: String, args: JSONObject) {
        val seq = seqCounter.incrementAndGet()
        val msg = JSONObject().apply {
            put("type", "request")
            put("seq", seq)
            put("command", command)
            put("arguments", args)
        }
        sendMessage(msg)
    }

    private fun sendMessage(msg: JSONObject) {
        synchronized(this) {
            val body = msg.toString()
            val header = "Content-Length: ${body.toByteArray().size}\r\n\r\n"
            writer?.write(header + body)
            writer?.flush()
        }
    }

    private fun startReaderThread() {
        readerThread = Thread {
            try {
                while (true) {
                    val headerLine = reader?.readLine() ?: break
                    if (headerLine.isEmpty()) continue
                    if (!headerLine.startsWith("Content-Length:")) {
                        AppLog.w(TAG, "Unexpected header: $headerLine")
                        continue
                    }
                    val contentLength = headerLine.substringAfter("Content-Length:").trim().toIntOrNull() ?: continue
                    reader?.readLine() // skip empty line after header
                    val buffer = CharArray(contentLength)
                    var totalRead = 0
                    while (totalRead < contentLength) {
                        val n = reader?.read(buffer, totalRead, contentLength - totalRead) ?: -1
                        if (n < 0) break
                        totalRead += n
                    }
                    if (totalRead < contentLength) break
                    val body = String(buffer)
                    handleMessage(JSONObject(body))
                }
            } catch (e: Exception) {
                if (state != State.TERMINATED && state != State.DISCONNECTED) {
                    AppLog.e(TAG, "Reader thread error: ${e.message}")
                }
            } finally {
                // Set state synchronously to avoid race with release() on retry
                if (state != State.TERMINATED && state != State.DISCONNECTED) {
                    state = State.TERMINATED
                }
                mainHandler.post { onStateChanged?.invoke(State.TERMINATED) }
            }
        }.apply {
            name = "dap-reader"
            isDaemon = true
            start()
        }
    }

    private fun handleMessage(msg: JSONObject) {
        val type = msg.optString("type", "")
        val cmd = msg.optString("command", "")
        val event = msg.optString("event", "")
        val seq = msg.optInt("seq", -1)
        val reqSeq = msg.optInt("request_seq", -1)
        val success = msg.optBoolean("success", true)
        AppLog.d(TAG, "DAP recv: type=$type cmd=$cmd event=$event seq=$seq reqSeq=$reqSeq success=$success")
        when (type) {
            "response" -> {
                val requestSeq = msg.optInt("request_seq", -1)
                val future = pendingRequests.remove(requestSeq)
                if (future != null) {
                    if (msg.optBoolean("success", true)) {
                        future.complete(msg)
                    } else {
                        val errorMsg = msg.optString("message", null)
                            ?: msg.optJSONObject("message")?.optString("format", "unknown error")
                            ?: "unknown error"
                        future.completeExceptionally(RuntimeException(errorMsg))
                    }
                }
            }
            "event" -> {
                val event = msg.optString("event", "")
                val body = msg.optJSONObject("body") ?: JSONObject()
                // Extract these synchronously so poll thread sees them immediately
                if (event == "debugpySockets") {
                    val sockets = body.optJSONArray("sockets")
                    if (sockets != null && sockets.length() > 0) {
                        val sock = sockets.getJSONObject(0)
                        val host = sock.optString("host", "127.0.0.1")
                        val port = sock.optInt("port", 0)
                        if (port > 0) {
                            debugpySockets = Pair(host, port)
                        }
                    }
                }
                if (event == "initialized") {
                    isInitialized = true
                }
                mainHandler.post { handleEvent(event, body) }
            }
        }
    }

    private fun handleEvent(event: String, body: JSONObject) {
        AppLog.d(TAG, "Event: $event body_keys=${body.keys().asSequence().toList()}")
        when (event) {
            "stopped" -> {
                val reason = body.optString("reason", "unknown")
                val threadId = body.optInt("threadId", 0)
                val allThreadsStopped = body.optBoolean("allThreadsStopped", true)
                AppLog.i(TAG, "Stopped: reason=$reason threadId=$threadId")
                setState(State.STOPPED)
                onStopped?.invoke(reason, threadId, allThreadsStopped)
            }
            "continued" -> {
                AppLog.d(TAG, "Continued: threadId=${body.optInt("threadId", -1)}")
                setState(State.RUNNING)
                onContinued?.invoke()
            }
            "output" -> {
                val text = body.optString("output", "")
                val category = body.optString("category", "stdout")
                onOutput?.invoke(text, category)
            }
            "terminated" -> {
                setState(State.TERMINATED)
                onTerminated?.invoke()
            }
            "exited" -> {
                setState(State.TERMINATED)
            }
            "initialized" -> {
                isInitialized = true
            }
            "debugpySockets" -> {
                val sockets = body.optJSONArray("sockets")
                if (sockets != null && sockets.length() > 0) {
                    val sock = sockets.getJSONObject(0)
                    val host = sock.optString("host", "127.0.0.1")
                    val port = sock.optInt("port", 0)
                    if (port > 0) {
                        debugpySockets = Pair(host, port)
                        onSockets?.invoke(host, port)
                    }
                }
            }
        }
    }

    private fun setState(newState: State) {
        if (state != newState) {
            state = newState
            mainHandler.post { onStateChanged?.invoke(newState) }
        }
    }

    private fun cleanup() {
        setState(State.TERMINATED)
        // Cancel all pending futures
        for ((_, future) in pendingRequests) {
            future.completeExceptionally(RuntimeException("Debug session ended"))
        }
        pendingRequests.clear()
        try { reader?.close() } catch (_: Exception) {}
        try { writer?.close() } catch (_: Exception) {}
        try { socket?.close() } catch (_: Exception) {}
        reader = null
        writer = null
        socket = null
        readerThread = null
    }

    fun release() {
        if (state == State.DISCONNECTED) return
        setState(State.DISCONNECTED)
        // Close socket off main thread — unblocks reader thread which does cleanup in finally
        Thread {
            try { socket?.close() } catch (_: Exception) {}
        }.start()
    }

    companion object {
        private const val TAG = "DapClient"
    }
}
