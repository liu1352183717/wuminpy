// EditorWebViewManager.kt
package com.wumin.codeeditor

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import com.wumin.logger.AppLog
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewRenderProcess
import android.webkit.WebViewRenderProcessClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

class EditorWebViewManager(
    private val webView: WebView,
    private val onEditorReadyCallback: () -> Unit,
    private val onCursorChangedCallback: (line: Int, column: Int) -> Unit,
    private val onDocChangedCallback: () -> Unit,
    private val onUndoRedoStateChangedCallback: (canUndo: Boolean, canRedo: Boolean) -> Unit
) {

    private var isLoadingContent = false
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var rendererCrashed = false
    private val rendererExecutor = Executors.newSingleThreadExecutor()
    @Volatile private var isDestroyed = false
    private var readOnly = false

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
                }, 5000L)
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
            webView.setWebViewRenderProcessClient(rendererExecutor, object : WebViewRenderProcessClient() {
                override fun onRenderProcessUnresponsive(view: WebView, renderer: WebViewRenderProcess?) {
                    AppLog.w("EditorWebView", "Renderer unresponsive, attempting to recover...")
                }
                override fun onRenderProcessResponsive(view: WebView, renderer: WebViewRenderProcess?) {
                    AppLog.i("EditorWebView", "Renderer became responsive again")
                }
            })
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

    fun setEditorContent(content: String, onComplete: () -> Unit = {}) {
        isLoadingContent = true
        val safeSize = 1024 * 1024
        if (content.length <= safeSize) {
            val jsonEscaped = JSONObject.quote(content)
            webView.evaluateJavascript("window.setContent($jsonEscaped)") {
                isLoadingContent = false
                onComplete()
            }
        } else {
            val tempFile = saveContentToTempFile(content)
            if (tempFile != null) {
                loadFileFromPath(tempFile.absolutePath)
                mainHandler.postDelayed({
                    isLoadingContent = false
                    onComplete()
                    tempFile.delete()
                }, 500)
            } else {
                isLoadingContent = false
                onComplete()
            }
        }
    }

    fun getEditorContent(callback: (String) -> Unit) {
        webView.evaluateJavascript("window.getContent()") { value ->
            callback(parseJsonString(value))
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
    fun loadDebugFile(filePath: String, line: Int, breakpoints: List<Int> = emptyList()) {
        if (isDestroyed) return
        Thread {
            try {
                val file = java.io.File(filePath)
                if (!file.exists()) {
                    AppLog.w(TAG, "Debug file not found: $filePath")
                    return@Thread
                }
                val content = file.readText()
                if (content.length > 1024 * 1024) {
                    AppLog.w(TAG, "Debug file too large: $filePath (${content.length} bytes)")
                    return@Thread
                }
                val escaped = JSONObject.quote(content)
                val bpsJson = JSONArray(breakpoints).toString()
                mainHandler.post {
                    if (!isDestroyed) {
                        webView.evaluateJavascript(
                            "window.setContent($escaped);window.setBreakpoints('$bpsJson');window.gotoLine($line);", null
                        )
                    }
                }
            } catch (e: Exception) {
                AppLog.e(TAG, "Failed to load debug file $filePath: ${e.message}")
            }
        }.start()
    }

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

    private fun loadFileFromPath(path: String) {
        val escapedPath = JSONObject.quote(path)
        webView.evaluateJavascript("window.loadFile($escapedPath)") {}
    }

    private fun saveContentToTempFile(content: String): File? = try {
        File.createTempFile("editor_content_", ".py", webView.context.cacheDir).also {
            it.writeText(content, Charsets.UTF_8)
        }
    } catch (e: Exception) {
        null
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
            editorReady = true
            readyTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
            mainHandler.post { onEditorReadyCallback() }
        }

        @JavascriptInterface
        fun onCursorChanged(line: Int, column: Int) {
            mainHandler.post { onCursorChangedCallback(line, column) }
        }

        @JavascriptInterface
        fun onDocChanged() {
            mainHandler.post {
                if (!isLoadingContent) onDocChangedCallback()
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
    }
}