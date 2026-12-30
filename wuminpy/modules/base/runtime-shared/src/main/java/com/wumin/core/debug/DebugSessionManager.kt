package com.wumin.core.debug

import android.os.Handler
import android.os.Looper
import com.wumin.logger.AppLog
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.function.ToIntFunction

/**
 * Process-wide DAP session manager. Owns the DAP handshake, global breakpoint
 * store and stopped/running queries so the
 * editor, standalone debug hosts and agents (MCP) share one debug session.
 */
@Suppress("TooManyFunctions")
class DebugSessionManager private constructor() {
    enum class State {
        PENDING, WAITING_ENDPOINT, CONNECTING, HANDSHAKING,
        RUNNING, STOPPED, TERMINATED, FAILED,
    }

    class Session internal constructor(val taskId: String, val filePath: String) {
        @Volatile var state: State = State.PENDING
            internal set

        @Volatile var port: Int = 0
            internal set

        @Volatile var threadId: Int = 0
            internal set

        @Volatile var lastError: String? = null
            internal set

        internal val client = DapClient()
        internal var subscribed = false // guarded by breakpoints
        internal val terminalNotified = AtomicBoolean(false)
        internal val handshakeDone = AtomicBoolean(false)

        @Volatile internal var connectThread: Thread? = null
        internal var timeoutRunnable: Runnable? = null
    }

    interface Listener {
        fun onBreakpointsChanged(filePath: String) {}
        fun onStateChanged(taskId: String, state: State) {}
        fun onStopped(taskId: String, reason: String, threadId: Int, allThreadsStopped: Boolean) {}
        fun onContinued(taskId: String) {}
        fun onOutput(taskId: String, text: String, isError: Boolean) {}
        fun onTerminated(taskId: String, error: String?) {}
    }

    private val sessions = ConcurrentHashMap<String, Session>()
    private val listeners = CopyOnWriteArrayList<Listener>()
    private val sessionLock = Any()
    private val breakpoints = BreakpointStore(::publishBreakpoints)

    @Volatile private var lookupPort: ToIntFunction<String>? = null

    /** Runtime owns the endpoint. -1 means finished, 0 means waiting for the broadcast. */
    fun bindRuntime(lookup: ToIntFunction<String>) {
        lookupPort = lookup
    }

    private val mainHandler: Handler by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        Handler(Looper.getMainLooper())
    }

    fun addListener(listener: Listener) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    // ── Session lifecycle ──

    @JvmOverloads
    fun openSession(taskId: String, filePath: String, startupTimeoutMs: Long = 30_000L): Session {
        val session: Session
        synchronized(sessionLock) {
            val existing = sessions[taskId]
            if (existing != null && !isTerminal(existing.state)) return existing
            if (existing != null) sessions.remove(taskId)
            session = Session(taskId, breakpoints.path(filePath))
            wireClient(session)
            synchronized(session) {
                session.state = State.WAITING_ENDPOINT
                val timeout = Runnable { handleStartupTimeout(session) }
                session.timeoutRunnable = timeout
                sessions[taskId] = session
                mainHandler.postDelayed(timeout, startupTimeoutMs)
                notifyState(session, State.WAITING_ENDPOINT)
            }
        }
        // Publish first, then read the runtime record. A concurrent broadcast can win only once.
        val port = lookupPort?.applyAsInt(taskId) ?: 0
        if (port < 0) finishSession(session, "调试任务已结束")
        if (port > 0) endpointReady(taskId, port)
        return session
    }

    fun endpointReady(taskId: String, port: Int) {
        if (port !in PORT_MIN..PORT_MAX) return
        val session = sessions[taskId] ?: return
        synchronized(session) {
            if (session.state != State.WAITING_ENDPOINT || session.terminalNotified.get()) return
            session.port = port
            setState(session, State.CONNECTING)
            val thread = Thread({ connect(session, port) }, "dap-connect-$taskId")
            thread.isDaemon = true
            session.connectThread = thread
            thread.start()
        }
    }

    @JvmOverloads
    fun taskFinished(taskId: String, error: String?, completedNormally: Boolean = false) {
        sessions[taskId]?.let { finishSession(it, error, completedNormally && it.handshakeDone.get()) }
    }

    /** Detach/stop a debug session. Returns false when the task has no session. */
    fun stopSession(taskId: String): Boolean {
        val session = sessions[taskId] ?: return false
        finishSession(session, null)
        return true
    }

    fun listSessions(): List<SessionSnapshot> =
        sessions.values.map { snapshotOf(it) }.sortedBy { it.taskId }

    fun snapshot(taskId: String): SessionSnapshot? = sessions[taskId]?.let { snapshotOf(it) }

    fun currentThreadId(taskId: String): Int = sessions[taskId]?.threadId ?: 0

    fun isActive(taskId: String): Boolean = sessions[taskId]?.let { !isTerminal(it.state) } ?: false

    // ── Breakpoints (global across sessions) ──

    fun setBreakpoints(filePath: String, lines: Collection<Int>) = breakpoints.edit(filePath) { lines }

    fun addBreakpoint(filePath: String, line: Int) = breakpoints.edit(filePath) { it + line }

    fun removeBreakpoint(filePath: String, line: Int) = breakpoints.edit(filePath) { it - line }

    fun getBreakpoints(filePath: String) = breakpoints.lines(filePath)

    fun getAllBreakpoints() = breakpoints.snapshot()

    @JvmOverloads
    fun clearBreakpoints(filePath: String? = null) {
        if (filePath == null) breakpoints.clear() else setBreakpoints(filePath, emptyList())
    }

    // ── Control / inspection (blocking helpers; call off the main thread) ──

    @JvmOverloads
    fun resume(taskId: String, threadId: Int = 0, timeoutMs: Long = 10_000L): JSONObject =
        control(taskId, "continue", threadId, timeoutMs)

    @JvmOverloads
    fun next(taskId: String, threadId: Int = 0, timeoutMs: Long = 10_000L): JSONObject =
        control(taskId, "next", threadId, timeoutMs)

    @JvmOverloads
    fun stepIn(taskId: String, threadId: Int = 0, timeoutMs: Long = 10_000L): JSONObject =
        control(taskId, "stepIn", threadId, timeoutMs)

    @JvmOverloads
    fun stepOut(taskId: String, threadId: Int = 0, timeoutMs: Long = 10_000L): JSONObject =
        control(taskId, "stepOut", threadId, timeoutMs)

    @JvmOverloads
    fun pause(taskId: String, threadId: Int = 0, timeoutMs: Long = 10_000L): JSONObject =
        control(taskId, "pause", threadId, timeoutMs)

    @JvmOverloads
    fun control(taskId: String, command: String, threadId: Int = 0, timeoutMs: Long = 10_000L): JSONObject {
        val session = activeSession(taskId)
        val tid = resolveThreadId(session, threadId, command == "pause")
        val future: CompletableFuture<JSONObject> = when (command) {
            "continue" -> session.client.resume(tid)
            "next" -> session.client.next(tid)
            "stepIn", "step_in" -> session.client.stepIn(tid)
            "stepOut", "step_out" -> session.client.stepOut(tid)
            "pause" -> session.client.pause(tid)
            else -> throw IllegalArgumentException("unknown debug command: $command")
        }
        return future.get(timeoutMs, TimeUnit.MILLISECONDS)
    }

    @JvmOverloads
    fun fetchThreads(taskId: String, timeoutMs: Long = 5_000L): List<ThreadInfo> {
        val session = activeSession(taskId)
        val response = session.client.threads().get(timeoutMs, TimeUnit.MILLISECONDS)
        val array = response.optJSONObject("body")?.optJSONArray("threads") ?: JSONArray()
        val result = ArrayList<ThreadInfo>(array.length())
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            result.add(ThreadInfo(item.optInt("id", 0), item.optString("name", "")))
        }
        return result
    }

    @JvmOverloads
    fun fetchStackFrames(taskId: String, threadId: Int = 0, timeoutMs: Long = 5_000L): List<StackFrame> {
        val session = activeSession(taskId)
        val tid = resolveThreadId(session, threadId, false)
        val response = session.client.stackTrace(tid).get(timeoutMs, TimeUnit.MILLISECONDS)
        val array = response.optJSONObject("body")?.optJSONArray("stackFrames") ?: JSONArray()
        val result = ArrayList<StackFrame>(array.length())
        for (i in 0 until array.length()) {
            val frame = array.optJSONObject(i) ?: continue
            result.add(
                StackFrame(
                    id = frame.optInt("id", 0),
                    name = frame.optString("name", "?"),
                    sourcePath = frame.optJSONObject("source")?.optString("path"),
                    line = frame.optInt("line", 0),
                ),
            )
        }
        return result
    }

    /** Flattens Locals/Globals scopes, inserting `── scope ──` headers like the editor panel. */
    @JvmOverloads
    @Suppress("CyclomaticComplexMethod", "LoopWithTooManyJumpStatements")
    fun fetchVariables(taskId: String, frameId: Int, timeoutMs: Long = 5_000L): List<Variable> {
        val session = activeSession(taskId)
        val response = session.client.scopes(frameId).get(timeoutMs, TimeUnit.MILLISECONDS)
        val scopesArray = response.optJSONObject("body")?.optJSONArray("scopes") ?: JSONArray()
        val result = ArrayList<Variable>()
        for (i in 0 until scopesArray.length()) {
            val scope = scopesArray.optJSONObject(i) ?: continue
            val name = scope.optString("name", "")
            if (name != "Locals" && name != "Globals" && name != "Local") continue
            val reference = scope.optInt("variablesReference", 0)
            if (reference <= 0) continue
            val varsResponse = session.client.variables(reference).get(timeoutMs, TimeUnit.MILLISECONDS)
            val varsArray = varsResponse.optJSONObject("body")?.optJSONArray("variables") ?: continue
            result.add(Variable("── $name ──", "", null, 0))
            for (j in 0 until varsArray.length()) {
                val v = varsArray.optJSONObject(j) ?: continue
                result.add(
                    Variable(
                        name = v.optString("name", "?"),
                        value = v.optString("value", ""),
                        type = v.optString("type", ""),
                        variablesReference = v.optInt("variablesReference", 0),
                    ),
                )
            }
        }
        return result
    }

    @JvmOverloads
    fun evaluate(taskId: String, expression: String, frameId: Int? = null, timeoutMs: Long = 5_000L): String {
        val session = activeSession(taskId)
        val response = session.client.evaluate(expression, frameId).get(timeoutMs, TimeUnit.MILLISECONDS)
        return response.optJSONObject("body")?.optString("result", "") ?: ""
    }

    // ── Internals ──

    private fun wireClient(session: Session) {
        val client = session.client
        client.onStateChanged = { state ->
            when (state) {
                DapClient.State.RUNNING -> setState(session, State.RUNNING)
                DapClient.State.STOPPED -> Unit // onStopped carries the details
                DapClient.State.TERMINATED -> {
                    val error = client.transportError ?: if (!session.handshakeDone.get()) "调试握手期间连接关闭" else null
                    finishSession(session, error)
                }
                else -> Unit
            }
        }
        client.onStopped = onStop@{ reason, threadId, allThreadsStopped ->
            if (session.terminalNotified.get()) return@onStop
            if (threadId > 0) session.threadId = threadId
            setState(session, State.STOPPED)
            dispatch { listeners.forEach { it.onStopped(session.taskId, reason, threadId, allThreadsStopped) } }
        }
        client.onContinued = continued@{
            if (session.terminalNotified.get()) return@continued
            dispatch { listeners.forEach { it.onContinued(session.taskId) } }
        }
        client.onOutput = { text, category ->
            if (!session.terminalNotified.get()) {
                dispatch { listeners.forEach { it.onOutput(session.taskId, text, category == "stderr") } }
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun connect(session: Session, port: Int) {
        try {
            session.client.connect(port)
            setState(session, State.HANDSHAKING)
            session.client.initialize().get(INIT_TIMEOUT_S, TimeUnit.SECONDS)
            // debugpy only answers attach after configurationDone has been received.
            val attached = session.client.attach()
            session.client.initialized.get(INIT_TIMEOUT_S, TimeUnit.SECONDS)
            subscribeBreakpoints(session)
            session.client.configurationDone().get(COMMAND_TIMEOUT_S, TimeUnit.SECONDS)
            attached.get(COMMAND_TIMEOUT_S, TimeUnit.SECONDS)
            session.handshakeDone.set(true)
            session.timeoutRunnable?.let { mainHandler.removeCallbacks(it) }
            session.client.markRunning()
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (e: Exception) {
            if (!session.terminalNotified.get()) {
                val message = "DAP handshake failed: ${e.message ?: e.javaClass.simpleName}"
                finishSession(session, message)
            }
        }
    }

    private fun handleStartupTimeout(session: Session) {
        if (!session.handshakeDone.get()) {
            finishSession(session, "调试器未在规定时间内就绪 (task=${session.taskId})")
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun finishSession(session: Session, error: String?, drainReplies: Boolean = false) {
        val terminal = if (error == null) State.TERMINATED else State.FAILED
        synchronized(session) {
            if (!session.terminalNotified.compareAndSet(false, true)) return
            if (error != null) session.lastError = error
            session.state = terminal
            sessions.remove(session.taskId, session)
        }
        session.timeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        session.connectThread?.takeUnless { it === Thread.currentThread() }?.interrupt()
        dispatch {
            listeners.forEach { it.onStateChanged(session.taskId, terminal) }
            listeners.forEach { it.onTerminated(session.taskId, error) }
        }
        try {
            if (drainReplies) {
                session.client.releaseAfterReplies { mainHandler.postDelayed(it, REPLY_DRAIN_MS) }
            } else {
                session.client.release()
            }
        } catch (e: Exception) {
            AppLog.e(TAG, "client release failed for ${session.taskId}: ${e.message}", e)
        }
    }

    // Under the store lock, enqueue the snapshot and subscribe before any edits can interleave.
    // The writer serializes later changes (including removals) behind the initial requests.
    private fun subscribeBreakpoints(session: Session) {
        val requests = synchronized(breakpoints) {
            val snapshot = breakpoints.snapshot().map { (path, lines) ->
                session.client.setBreakpoints(path, lines)
            }
            session.subscribed = true
            snapshot
        }
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(COMMAND_TIMEOUT_S)
        requests.forEach { it.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS) }
    }

    private fun publishBreakpoints(filePath: String, lines: List<Int>) {
        for (session in sessions.values) {
            if (!session.subscribed || isTerminal(session.state)) continue
            session.client.setBreakpoints(filePath, lines).whenComplete { _, error ->
                if (error != null && !session.terminalNotified.get()) {
                    session.lastError = "setBreakpoints failed: ${error.message}"
                }
            }
        }
        mainHandler.post { listeners.forEach { it.onBreakpointsChanged(filePath) } }
    }

    private fun activeSession(taskId: String): Session {
        val session = sessions[taskId] ?: error("没有调试会话: $taskId")
        check(!isTerminal(session.state)) { "调试会话已结束: $taskId" }
        check(
            session.state != State.WAITING_ENDPOINT && session.state != State.CONNECTING &&
                session.state != State.HANDSHAKING
        ) { "调试会话尚未就绪: ${session.state}" }
        return session
    }

    private fun resolveThreadId(session: Session, threadId: Int, isPause: Boolean): Int {
        if (threadId > 0) return threadId
        if (session.threadId > 0) return session.threadId
        val threads = fetchThreads(session.taskId)
        val first = threads.firstOrNull()?.id
        return first ?: error(if (isPause) "没有可暂停的调试线程" else "没有调试线程")
    }

    private fun setState(session: Session, state: State) {
        val changed: Boolean
        synchronized(session) {
            if (session.terminalNotified.get()) return
            changed = session.state != state
            if (changed) session.state = state
        }
        if (changed) notifyState(session, state)
    }

    private fun notifyState(session: Session, state: State) {
        dispatch { listeners.forEach { it.onStateChanged(session.taskId, state) } }
    }

    private fun dispatch(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action()
        } else {
            mainHandler.post(action)
        }
    }

    private fun snapshotOf(session: Session): SessionSnapshot = SessionSnapshot(
        taskId = session.taskId,
        filePath = session.filePath,
        state = session.state.name,
        port = session.port,
        threadId = session.threadId,
        lastError = session.lastError,
    )

    private fun isTerminal(state: State): Boolean = state == State.TERMINATED || state == State.FAILED

    companion object {
        private const val TAG = "DebugSessionManager"
        private const val PORT_MIN = 1
        private const val PORT_MAX = 65535
        private const val INIT_TIMEOUT_S = 8L
        private const val COMMAND_TIMEOUT_S = 5L
        private const val REPLY_DRAIN_MS = 500L

        private val INSTANCE = DebugSessionManager()

        @JvmStatic
        fun getInstance(): DebugSessionManager = INSTANCE
    }
}
