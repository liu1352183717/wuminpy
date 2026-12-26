// EditorWebViewManager.kt
package com.wumin.codeeditor

import android.annotation.SuppressLint
import android.os.Build
import com.wumin.logger.AppLog
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewRenderProcess
import android.webkit.WebViewRenderProcessClient
import org.json.JSONException
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executors

class EditorWebViewManager(
    private val webView: WebView,
    private val onEditorReadyCallback: () -> Unit,
    private val onCursorChangedCallback: (line: Int, column: Int) -> Unit,
    private val onDocChangedCallback: () -> Unit,
    private val onUndoRedoStateChangedCallback: (canUndo: Boolean, canRedo: Boolean) -> Unit
) : DocumentView {

    @Volatile private var isLoadingContent = false
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var rendererCrashed = false
    private val rendererExecutor = Executors.newSingleThreadExecutor()
    @Volatile private var isDestroyed = false
    private var readOnly = false
    private var nextDocumentId = 0L
    private var activeDocumentId = 0L

    /** 编辑器 JS 是否已经回调过 onEditorReady。WebView 渲染进程起不来时永远为 false。 */
    @Volatile private var editorReady = false
    private var readyTimeoutRunnable: Runnable? = null
    private var autoReloaded = false

    fun isEditorReady(): Boolean = editorReady

    /**
     * 就绪看门狗：部分设备（旧 WebView / 系统临时限制进程）会让渲染进程启动失败，
     * 页面永远是白屏且不会报错，而且 WebView 自己不会重试。
     * 策略：第一次超时先自动 reload 一次（多数偶发失败即可自愈），仍不成功才交给 Activity 报错。
     */
    fun startReadyWatchdog(timeoutMs: Long = 4000L, onUnavailable: () -> Unit) {
        readyTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        autoReloaded = false
        val runnable = Runnable {
            if (editorReady || isDestroyed) return@Runnable
            if (!autoReloaded) {
                autoReloaded = true
                AppLog.w("EditorWebView", "编辑器未就绪，自动重新加载一次")
                reloadEditor()
                mainHandler.postDelayed({
                    if (!editorReady && !isDestroyed) onUnavailable()
                }, RELOAD_TIMEOUT_MS)
            } else {
                onUnavailable()
            }
        }
        readyTimeoutRunnable = runnable
        mainHandler.postDelayed(runnable, timeoutMs)
    }

    /** 重新加载编辑器页面（错误态里的"重试"）。 */
    fun reloadEditor() {
        editorReady = false
        webView.loadUrl("file:///android_asset/editor/index.html")
    }

    init {
        configureWebView()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView() {
        if (BuildConfig.DEBUG) {
            WebView.setWebContentsDebuggingEnabled(true)
        }
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = true
            allowContentAccess = true
            setSupportZoom(false)
            builtInZoomControls = false
            loadWithOverviewMode = true
            useWideViewPort = true
            allowUniversalAccessFromFileURLs = true
            allowFileAccessFromFileURLs = true
            if (BuildConfig.DEBUG) {
                cacheMode = WebSettings.LOAD_NO_CACHE
            }
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(cm: ConsoleMessage?): Boolean {
                cm?.let {
                    AppLog.d("WebView", "${cm.message()} [${cm.sourceId()}:${cm.lineNumber()}]")
                }
                return true
            }
        }

        // Handle WebView renderer crashes gracefully — on Android Q+ the app
        // crashes fatally if a renderer dies without a registered client.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val client = object : WebViewRenderProcessClient() {
                override fun onRenderProcessUnresponsive(view: WebView, renderer: WebViewRenderProcess?) {
                    AppLog.w("EditorWebView", "Renderer unresponsive, attempting to recover...")
                }
                override fun onRenderProcessResponsive(view: WebView, renderer: WebViewRenderProcess?) {
                    AppLog.i("EditorWebView", "Renderer became responsive again")
                }
            }
            webView.setWebViewRenderProcessClient(rendererExecutor, client)
            // onRenderProcessTerminated isn't in this compile SDK — use
            // WebViewClient.onRenderProcessGone (API 26) to detect renderer death.
            webView.webViewClient = object : android.webkit.WebViewClient() {
                override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail?): Boolean {
                    AppLog.e("EditorWebView", "Renderer gone (crashed/killed), reloading...")
                    mainHandler.post {
                        try {
                            // Load blank first to clear broken renderer state, then reload
                            view.loadDataWithBaseURL(null, "", "text/html", "utf-8", null)
                            mainHandler.postDelayed({
                                view.loadUrl("file:///android_asset/editor/index.html")
                            }, 150)
                        } catch (e: Exception) {
                            AppLog.e("EditorWebView", "Failed to reload after renderer death", e)
                        }
                    }
                    return true
                }
            }
        }

        webView.addJavascriptInterface(AndroidBridge(), "Android")
        webView.loadUrl("file:///android_asset/editor/index.html")
    }

    private suspend fun evaluate(script: String): String? {
        if (!editorReady || isDestroyed) return null
        return withTimeoutOrNull(EVALUATION_TIMEOUT_MS) {
            suspendCancellableCoroutine { continuation ->
                webView.evaluateJavascript(script) { value ->
                    if (continuation.isActive) continuation.resume(value)
                }
            }
        }
    }

    override suspend fun modified(): Boolean =
        when (evaluate("window.wuminDocument.dirty()")) {
            "true" -> true
            "false" -> false
            else -> throw IOException("无法读取编辑状态")
        }

    // JS null/undefined signals failure. Only a quoted JSON string, including
    // an actual empty string, can ever be used as file contents.
    private fun documentText(raw: String?): String? {
        if (raw == null || !raw.startsWith('"') || !raw.endsWith('"')) return null
        return try {
            JSONArray("[$raw]").getString(0)
        } catch (error: JSONException) {
            // JSONException 的 message 可能包含用户文档内容。
            AppLog.w(TAG, "编辑器返回的文档文本无法解析 (${error.javaClass.simpleName})")
            null
        }
    }

    override suspend fun capture(): String =
        documentText(evaluate("window.wuminDocument.capture($activeDocumentId)"))
            ?: throw IOException("无法确认当前文档，未写入文件，请重新打开文件")

    override suspend fun finishSave(success: Boolean) =
        evaluate("window.wuminDocument.finishSave($success)") == "true"

    suspend fun draftContent(): String? =
        documentText(evaluate("window.wuminDocument.draft($activeDocumentId)"))

    data class DocumentStats(val chars: Int, val lines: Int, val words: Int)

    suspend fun documentStats(): DocumentStats? {
        val raw = evaluate("window.wuminDocument.stats()") ?: return null
        return try {
            val counts = JSONArray(raw)
            DocumentStats(counts.getInt(0), counts.getInt(1), counts.getInt(2))
        } catch (error: JSONException) {
            AppLog.w(TAG, "编辑器返回的文档统计无法解析 (${error.javaClass.simpleName})")
            null
        }
    }

    override suspend fun replace(text: String, force: Boolean, draft: Boolean): Boolean {
        // A delayed file:// request must never overwrite the next document.
        val argument = if (text.length <= CHUNK_CHARS) {
            JSONObject.quote(text)
        } else {
            var start = 0
            while (start < text.length) {
                var end = minOf(start + CHUNK_CHARS, text.length)
                if (end < text.length && text[end - 1].isHighSurrogate()) end--
                val part = JSONObject.quote(text.substring(start, end))
                val first = start == 0
                if (evaluate("window.wuminDocument.append($part, $first)") != "true") return false
                start = end
            }
            "null"
        }
        val id = ++nextDocumentId
        isLoadingContent = true
        return try {
            val result = evaluate("window.wuminDocument.replace($argument, $force, $draft, $id)")
            // A WebView timeout cancels our wait, not the JavaScript operation.
            val accepted = result == "true" || (result == null &&
                evaluate("window.wuminDocument.isCurrent($id)") == "true")
            if (accepted) activeDocumentId = id
            accepted
        } finally {
            isLoadingContent = false
        }
    }

    fun getEditorContent(callback: (String) -> Unit) {
        if (!editorReady || isDestroyed) return
        webView.evaluateJavascript("window.getContent()") { raw ->
            if (!isDestroyed) documentText(raw)?.let(callback)
        }
    }

    fun insertText(text: String) {
        val escaped = JSONObject.quote(text)
        webView.evaluateJavascript("window.insertText($escaped)") {}
    }

    /** Blur editor to hide cursor — prevents caret bleed-through on native views. */
    fun blurEditor() = webView.evaluateJavascript("editor.contentDOM.blur()") {}
    /** Focus editor to restore cursor. */
    fun focusEditor() = webView.evaluateJavascript("editor.focus()") {}

    fun gotoLine(line: Int, char: Int = 1) {
        if (isDestroyed) return
        webView.evaluateJavascript("window.gotoLine($line, $char)") {}
    }

    fun undo() = webView.evaluateJavascript("window.triggerUndo()") {}
    fun redo() = webView.evaluateJavascript("window.triggerRedo()") {}
    fun showSearch() = webView.evaluateJavascript("window.openSearchPanel()") {}
    fun goToLineStart() = webView.evaluateJavascript("window.goToLineStart()") {}
    fun goToLineEnd() = webView.evaluateJavascript("window.goToLineEnd()") {}
    fun goToFileStart() = webView.evaluateJavascript("window.goToFileStart()") {}
    fun goToFileEnd() = webView.evaluateJavascript("window.goToFileEnd()") {}
    fun deleteLine() = webView.evaluateJavascript("window.deleteLine()") {}
    fun clearAll() = webView.evaluateJavascript("window.clearAll()") {}
    fun moveLineUp() = webView.evaluateJavascript("window.moveLineUp()") {}
    fun moveLineDown() = webView.evaluateJavascript("window.moveLineDown()") {}
    fun toggleComment() = webView.evaluateJavascript("window.toggleComment()") {}
    fun foldAll() = webView.evaluateJavascript("window.foldAll()") {}
    fun expandAll() = webView.evaluateJavascript("window.unfoldAll()") {}
    fun formatCode() = webView.evaluateJavascript("window.formatCode()") {}
    fun setFontSize(size: Int) = webView.evaluateJavascript("window.setFontSize($size)") {}

    // ── Debugger bridge ──
    fun setReadOnly(readOnly: Boolean) {
        if (isDestroyed) return
        this.readOnly = readOnly
        webView.evaluateJavascript("window.setReadOnly($readOnly)") {}
        if (readOnly) {
            webView.clearFocus()
            webView.isFocusableInTouchMode = false
        } else {
            webView.isFocusableInTouchMode = true
        }
    }
    fun setNestedScrollingEnabled(enabled: Boolean) {
        webView.isNestedScrollingEnabled = enabled
    }
    fun setBottomInset(visible: Boolean) {
        if (isDestroyed) return
        webView.evaluateJavascript("window.setBottomInset($visible)") {}
    }
    fun highlightDebugLine(line: Int) {
        if (isDestroyed) return
        webView.evaluateJavascript("window.showDebugLine($line)") {}
    }
    fun clearDebugLine() {
        if (isDestroyed) return
        webView.evaluateJavascript("window.clearDebugLine()") {}
    }
    fun getBreakpoints(callback: (List<Int>) -> Unit) {
        if (isDestroyed) { callback(emptyList()); return }
        webView.evaluateJavascript("window.getBreakpoints()") { json ->
            try {
                val arr = JSONArray(json)
                callback((0 until arr.length()).map { arr.getInt(it) })
            } catch (_: Exception) { callback(emptyList()) }
        }
    }
    fun setBreakpoints(lines: List<Int>) {
        if (isDestroyed) return
        val json = JSONArray(lines).toString()
        webView.evaluateJavascript("window.setBreakpoints('$json')") {}
    }
    fun getCurrentLine(callback: (Int) -> Unit) {
        if (isDestroyed) { callback(1); return }
        webView.evaluateJavascript("editor.state.doc.lineAt(editor.state.selection.main.head).number") { value ->
            callback(value?.replace("\"", "")?.toIntOrNull() ?: 1)
        }
    }
    fun disableLSP() = webView.evaluateJavascript("window.disableLSP()") {}
    fun enableLSP(serverUri: String = "ws://127.0.0.1:8765", documentUri: String? = null, pluginSettings: String = "{}") {
        val escaped = JSONObject.quote(serverUri)
        if (documentUri != null) {
            val escapedDocUri = JSONObject.quote(documentUri)
            webView.evaluateJavascript("window.enableLSP($escaped, $escapedDocUri, $pluginSettings)") {}
        } else {
            webView.evaluateJavascript("window.enableLSP($escaped, null, $pluginSettings)") {}
        }
    }
    fun updateLspDocumentUri(documentUri: String) {
        val escaped = JSONObject.quote(documentUri)
        webView.evaluateJavascript("window.updateLspDocumentUri($escaped)") {}
    }
    fun setEditorTheme(name: String) {
        val escaped = org.json.JSONObject.quote(name)
        webView.evaluateJavascript("window.setTheme($escaped)") {}
    }

    /** 用当前 App 配色动态生成 CodeMirror 主题（「跟随应用主题」）。 */
    fun setAppTheme(palette: JSONObject) {
        if (isDestroyed || !editorReady) return
        webView.evaluateJavascript("window.setAppTheme && window.setAppTheme($palette)") {}
    }

    fun getThemeNames(callback: (List<String>) -> Unit) {
        webView.evaluateJavascript("window.getThemeNames()") { json ->
            val raw = parseJsonString(json)
            if (raw.isEmpty()) callback(emptyList())
            else callback(raw.split("|"))
        }
    }

    fun onKeyboardChanged(height: Int) {
        webView.evaluateJavascript("window.onKeyboardChange($height)") {}
    }

    fun getLineText(callback: (String) -> Unit) {
        webView.evaluateJavascript("window.getLineText()") { callback(parseJsonString(it)) }
    }

    fun getAllText(callback: (String) -> Unit) {
        webView.evaluateJavascript("window.getAllText()") { callback(parseJsonString(it)) }
    }

    private fun parseJsonString(jsonString: String?): String {
        if (jsonString.isNullOrEmpty() || jsonString == "null" || jsonString == "undefined") return ""
        return try {
            JSONArray("[$jsonString]").getString(0)
        } catch (e: Exception) {
            jsonString.trim('"').replace("\\\"", "\"").replace("\\\\", "\\")
        }
    }

    fun onDestroy() {
        isDestroyed = true
        editorReady = false
        mainHandler.removeCallbacksAndMessages(null)
        rendererExecutor.shutdownNow()
        try {
            webView.apply {
                loadDataWithBaseURL(null, "", "text/html", "utf-8", null)
                clearHistory()
                destroy()
            }
        } catch (_: Exception) {}
    }

    inner class AndroidBridge {
        @JavascriptInterface
        fun onEditorReady() {
            if (editorReady || isDestroyed) return
            editorReady = true
            readyTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
            mainHandler.post { if (!isDestroyed) onEditorReadyCallback() }
        }

        @JavascriptInterface
        fun onCursorChanged(line: Int, column: Int) {
            mainHandler.post { onCursorChangedCallback(line, column) }
        }

        @JavascriptInterface
        fun onDocChanged() {
            if (isLoadingContent || isDestroyed) return
            mainHandler.post {
                if (!isDestroyed && !isLoadingContent && !readOnly) onDocChangedCallback()
            }
        }

        @JavascriptInterface
        fun onUndoRedoStateChanged(canUndo: Boolean, canRedo: Boolean) {
            mainHandler.post { onUndoRedoStateChangedCallback(canUndo, canRedo) }
        }

        @JavascriptInterface
        fun onLspStatusChanged(status: String) {
            mainHandler.post { onLspStatusChangedCallback?.invoke(status) }
        }

        @JavascriptInterface
        fun onToggleBreakpoint(line: Int, enabled: Boolean) {
            mainHandler.post { onToggleBreakpointCallback?.invoke(line, enabled) }
        }
    }

    private var onLspStatusChangedCallback: ((String) -> Unit)? = null
    private var onToggleBreakpointCallback: ((Int, Boolean) -> Unit)? = null

    fun setOnLspStatusChangedCallback(callback: (String) -> Unit) {
        onLspStatusChangedCallback = callback
    }

    fun setOnToggleBreakpointCallback(callback: (Int, Boolean) -> Unit) {
        onToggleBreakpointCallback = callback
    }

    companion object {
        private const val TAG = "EditorWebViewManager"
        private const val RELOAD_TIMEOUT_MS = 5000L
        private const val EVALUATION_TIMEOUT_MS = 15_000L
        private const val CHUNK_CHARS = 128 * 1024
    }
}
