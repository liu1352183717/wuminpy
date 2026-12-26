// EditorActivity.kt (重构后)
package com.wumin.codeeditor

import com.wumin.core.ui.BaseHostActivity
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.text.InputType
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.webkit.WebView
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.FileProvider
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.wumin.codeeditor.worklist.FileTreeAdapter
import com.wumin.codeeditor.worklist.FileTreeNode
import com.wumin.codeeditor.worklist.insertMissingFiles
import com.wumin.core.AppConfig.lspEnabled
import com.wumin.codeeditor.log.LogEditorView
import com.wumin.codeeditor.log.LogViewModel
import com.wumin.core.AppConfig
import com.wumin.logger.LogManager
import com.wumin.logger.LogSource
import android.widget.ArrayAdapter
import android.widget.AdapterView
import android.widget.Spinner
import com.wumin.codeeditor.debug.DebuggerController
import com.wumin.core.debug.DapClient
import com.wumin.core.ScriptRuntime
import com.wumin.core.ServiceRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

class EditorActivity : BaseHostActivity() {

    private var currentRepoRoot: String? = null
    private lateinit var webViewManager: EditorWebViewManager
    private lateinit var fileManager: FileManager
    private lateinit var bottomSheetLogManager: BottomSheetLogManager
    private var gitIntegration: GitIntegration? = null
    private lateinit var coderNavigationImpl: CoderNavigationImpl
    private lateinit var drawerLayout: DrawerLayout

    private lateinit var documents: EditorDocuments
    private val currentFilePath: String? get() = documents.path
    private var debugLoad: Job? = null
    private var preparingDebug = false
    private var draftGeneration = 0L
    private var pendingDraft: Job? = null
    private var dirtyRecheck: Job? = null
    private var isContentModified = false
    private lateinit var logViewModel: LogViewModel

    private lateinit var debuggerController: DebuggerController
    private var displayedFilePath: String? = null  // file currently shown in editor (debug may switch it)

    // 在 EditorActivity 中添加成员
    private lateinit var fileTreeAdapter: FileTreeAdapter
    private var workspaceRoot: File? = null

    companion object {
        private const val SAFE_CONTENT_SIZE = 1024 * 1024
        private const val DIRTY_RECHECK_MS = 300L
        private const val FALLBACK_TEXT_SP = 13f
        private const val FALLBACK_PADDING_PX = 48
        private const val PREF_EDITOR_THEME = "editor_theme"
        private const val THEME_SYSTEM = "system"
        private const val COLOR_BYTE_MASK = 0xFF
        private const val COLOR_CHANNEL_MAX = 255
        private const val COLOR_RED_SHIFT = 16
        private const val COLOR_GREEN_SHIFT = 8
        private const val COLOR_ALPHA_SHIFT = 24
        private const val COLOR_RGB_MASK = 0xFFFFFF
        private const val SELECTION_MIX_RATIO = 0.30
        private const val DARK_BG_LUMINANCE = 0.5

        private val EDITABLE_EXTENSIONS = setOf(
            "py", "java", "kt", "js", "ts", "jsx", "tsx", "html", "css", "json",
            "xml", "yml", "yaml", "md", "txt", "cfg", "ini", "toml", "sh", "bat",
            "c", "cpp", "h", "hpp", "rs", "go", "rb", "php", "swift", "gradle",
            "properties", "csv", "log", "sql"
        )

        private val UI_APP_SNIPPET = """
from wumin.util.context import show_toast
from wumin.ui import App, Button, State, Text, VStack


app = App()


@app
def page():
    count = State(0)

    def increment(_view=None):
        count.update(lambda value: value + 1)
        show_toast("Clicked %s time(s)" % count.value)

    return VStack(
        Text("Hello WuminPy").text_size(24).text_color("#17324D"),
        Text(count, fmt=lambda value: "Clicked %s time(s)" % value),
        Button("Click me", on_click=increment).fill_width(),
    ).padding(24).fill()


app.on_resume(lambda: print("[ui] resumed", flush=True))
app.run()
        """.trimIndent()

        private val UI_LAYOUT_SNIPPET = """
VStack(
    Text("Title").text_size(22),
    Text("Description").text_color("#607181"),
).padding(20).fill_width(),
        """.trimIndent()

        private val UI_TEXT_SNIPPET = """
Text("Hello").text_size(16).text_color("#202124"),
        """.trimIndent()

        private val UI_BUTTON_SNIPPET = """
def on_click(_view=None):
    show_toast("Button clicked")

Button("Click me", on_click=on_click).fill_width(),
        """.trimIndent()

        private val UI_STATE_SNIPPET = """
query = State("")

Input(query, hint="Search").fill_width(),
Text(query, fmt=lambda value: "Query: %s" % value).fill_width(),
        """.trimIndent()

        private val UI_CARD_SNIPPET = """
Card(children=[
    Text("Card title").text_size(18),
    Text("Supporting text").text_color("#607181"),
]).padding(16).fill_width(),
        """.trimIndent()

        private val UI_LIST_SNIPPET = """
items = State(["First", "Second"])

For(
    items,
    lambda item: Card(children=[Text(item)]).padding(12).fill_width(),
),
        """.trimIndent()

        private val UI_LAZY_LIST_SNIPPET = """
items = State(list(range(500)))

LazyTextList(
    items,
    title=lambda item: "Row %s" % item,
    subtitle=lambda item: "RecyclerView item",
).fill().weight(1),
        """.trimIndent()

        private val UI_TOAST_SNIPPET = """
from wumin.util.context import show_toast

show_toast("message")
        """.trimIndent()

        private val UI_DIALOG_SNIPPET = """
from wumin.util.context import show_toast
from wumin.ui import Button, confirm, show_floating


Button(
    "Confirm",
    on_click=lambda _view: confirm(
        title="Confirm",
        message="Continue?",
        on_confirm=lambda _which: show_toast("Confirmed"),
    ),
).fill_width(),

Button(
    "Show floating window",
    on_click=lambda _view: show_floating("Hello", duration=1800),
).fill_width(),
        """.trimIndent()

        private val UI_LIFECYCLE_SNIPPET = """
app.on_create(lambda: print("[ui] create", flush=True))
app.on_start(lambda: print("[ui] start", flush=True))
app.on_resume(lambda: print("[ui] resume", flush=True))
app.on_pause(lambda: print("[ui] pause", flush=True))
app.on_stop(lambda: print("[ui] stop", flush=True))
app.on_destroy(lambda: print("[ui] destroy", flush=True))
app.on_back(lambda: print("[ui] back", flush=True))
        """.trimIndent()
    }

    private var isShowingDraftDialog = false
    private var lastKeyboardHeight = 0
    private var discardingChanges = false

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LogManager.getInstance().init(applicationContext)
        setContentView(R.layout.activity_editor_code)
        applyPageChrome()
        fileManager = FileManager(this)
        coderNavigationImpl = CoderNavigationImpl().also { it.init(this) }
        drawerLayout = findViewById(R.id.drawerLayout)
        // Refocus editor when drawer closes — cursor is blurred on open
        drawerLayout.addDrawerListener(object : DrawerLayout.SimpleDrawerListener() {
            override fun onDrawerClosed(drawerView: View) {
                webViewManager.focusEditor()
            }
        })

        initViews()
        initWebViewManager()
        setupDebugger()
        initBottomSheet()
        setupDebugPanels()
        initGit()
        setupFileTree()
        observeScriptRunning()
        handleBackPress()
        setupKeyboardDetection()



        // 侧边栏打开按钮
        findViewById<View>(R.id.btn_file).setOnClickListener {
            hideKeyboard()
            webViewManager.blurEditor() // hide cursor to prevent bleed-through on drawer
            drawerLayout.openDrawer(GravityCompat.START)
            refreshFileTree()
        }
    }

    private fun initViews() {
        findViewById<MaterialButton>(R.id.btn_code_undo).setOnClickListener { webViewManager.undo() }
        findViewById<MaterialButton>(R.id.btn_code_redo).setOnClickListener { webViewManager.redo() }
        findViewById<MaterialButton>(R.id.btn_code_save).setOnClickListener { saveFile() }
        findViewById<MaterialButton>(R.id.btn_code_run).setOnClickListener { runCode() }
        findViewById<MaterialButton>(R.id.btn_code_editor).setOnClickListener { showEditPopupMenu(it) }
        findViewById<MaterialButton>(R.id.btn_code_debug).setOnClickListener { showDebugPopupMenu(it) }
        setupDebugToolbar()
        findViewById<MaterialButton>(R.id.btn_code_other).setOnClickListener { showOtherPopupMenu(it) }
        findViewById<MaterialButton>(R.id.btn_code_terminal).setOnClickListener {
            coderNavigationImpl.navigateToB(this)
        }
        findViewById<Button>(R.id.btn_code_log).setOnClickListener {
            startActivity(Intent(this, LogActivity::class.java))
            bottomSheetLogManager.hide()
        }
        // 符号栏按钮 — 用 touch 拦截防止焦点转移到 Button，保持 WebView 焦点
        val symbolButtons = mapOf(
            R.id.btn_tab to "\t",
            R.id.btn_open_paren to "(",
            R.id.btn_close_paren to ")",
            R.id.btn_open_bracket to "[",
            R.id.btn_close_bracket to "]",
            R.id.btn_open_brace to "{",
            R.id.btn_close_brace to "}",
            R.id.btn_semicolon to ";",
            R.id.btn_colon to ":",
            R.id.btn_dot to ".",
            R.id.btn_equals to "=",
            R.id.btn_slash to "/",
            R.id.btn_double_quote to "\"",
            R.id.btn_single_quote to "'",
            R.id.btn_underscore to "_",
            R.id.btn_at to "@",
            R.id.btn_plus to "+",
            R.id.btn_minus to "-",
            R.id.btn_asterisk to "*",
            R.id.btn_lt to "<",
            R.id.btn_gt to ">",
            R.id.btn_exclaim to "!",
            R.id.btn_pipe to "|"
        )
        for ((id, text) in symbolButtons) {
            findViewById<Button>(id)?.setOnTouchListener { view, event ->
                when (event.action) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        view.isPressed = true
                        true
                    }
                    android.view.MotionEvent.ACTION_UP -> {
                        view.isPressed = false
                        webViewManager.insertText(text)
                        view.performClick()
                        true
                    }
                    android.view.MotionEvent.ACTION_CANCEL -> {
                        view.isPressed = false
                        true
                    }
                    else -> true
                }
            }
        }
        // # 按钮：多行选中时切换注释，否则插入 #
        findViewById<Button>(R.id.btn_hash)?.setOnTouchListener { view, event ->
            when (event.action) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    view.isPressed = true
                    true
                }
                android.view.MotionEvent.ACTION_UP -> {
                    view.isPressed = false
                    webViewManager.toggleComment()
                    view.performClick()
                    true
                }
                android.view.MotionEvent.ACTION_CANCEL -> {
                    view.isPressed = false
                    true
                }
                else -> true
            }
        }
    }

    fun refreshFileTree() {
        loadFileTree()
    }


    private fun determineWorkspaceRoot() {
        // 优先使用 Git 仓库根目录
        val repoRoot = currentRepoRoot
        if (gitIntegration != null && repoRoot != null) {
            workspaceRoot = File(repoRoot)
            return
        }
        // 否则使用当前文件所在目录
        currentFilePath?.let {
            val file = File(it)
            workspaceRoot = file.parentFile ?: file
            return
        }
        // 最后使用外部存储目录（需要权限）
        workspaceRoot = Environment.getExternalStorageDirectory()
    }

    private fun openFileInEditor(path: String) {
        if (documents.loaded && currentFilePath == path && displayedFilePath == path) {
            drawerLayout.closeDrawer(GravityCompat.START)
            return
        }
        if (debuggerController.isDebugging || preparingDebug || debugLoad?.isActive == true) {
            Toast.makeText(this, "请先结束调试", Toast.LENGTH_SHORT).show()
            return
        }
        loadFile(path)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun initWebViewManager() {
        val webView = findViewById<WebView>(R.id.webview)
        webView.setBackgroundColor(android.graphics.Color.TRANSPARENT)

        webView.setOnTouchListener { _, _ ->
            if (bottomSheetLogManager.isShowing() && !bottomSheetLogManager.isDebugTabsActive()) {
                bottomSheetLogManager.hide()
            }
            false
        }

        webViewManager = EditorWebViewManager(
            webView = webView,
            onEditorReadyCallback = ::onEditorReady,
            onCursorChangedCallback = { line, column ->
                findViewById<TextView>(R.id.tvCursorPos)?.text = "Ln $line, Col $column"
            },
            onDocChangedCallback = {
                if (!::webViewManager.isInitialized) return@EditorWebViewManager
                if (!isContentModified) markModified(true)
            },
            onUndoRedoStateChangedCallback = { canUndo, canRedo ->
                findViewById<MaterialButton>(R.id.btn_code_undo)?.isEnabled = canUndo
                findViewById<MaterialButton>(R.id.btn_code_redo)?.isEnabled = canRedo
            }
        )

        documents = EditorDocuments(
            intent.getStringExtra("file_path"), webViewManager,
            fileManager::readFile, fileManager::writeFile, ::confirmLargeSave
        ) { path ->
            clearDraft(path)
            markModified(false)
            gitIntegration?.refreshStatus()
        }
        findViewById<MaterialButton>(R.id.btn_code_save)?.isEnabled = false

        // WebView 渲染进程起不来时不会报错，只会一直白屏：超时后显示可操作的错误态。
        webViewManager.startReadyWatchdog { showEditorUnavailable() }
        updateTitle()

        webViewManager.setOnLspStatusChangedCallback { status ->
            val lintView = findViewById<TextView>(R.id.tvLintStatus)
            when (status) {
                "connected" -> lintView?.text = "LSP: OK"
                "connecting" -> lintView?.text = "LSP: ..."
                "reconnecting" -> lintView?.text = "LSP: RETRY"
                "failed" -> lintView?.text = "LSP: OFF"
                "disabled" -> lintView?.text = ""
                else -> {}
            }
        }
    }

    private fun onEditorReady() {
        syncEditorTheme()
        applyEditorFontSize()
        if (lspEnabled) {
            val docUri = currentFilePath?.let { "file://$it" }
            val pluginSettings = AppConfig.getLspPluginSettingsJson()
            webViewManager.enableLSP(AppConfig.lspServer, docUri, pluginSettings)
        } else {
            webViewManager.disableLSP()
        }
        currentFilePath?.let {
            webViewManager.setReadOnly(true)
            loadFile(it, reload = true)
        }
    }

    private fun initBottomSheet() {
        val bottomSheet = findViewById<FrameLayout>(R.id.bottomSheetContainer)
        val logEditorView = findViewById<LogEditorView>(R.id.log_view)
        val dragHandle = findViewById<View>(R.id.dragHandle)
        bottomSheetLogManager = BottomSheetLogManager(bottomSheet, logEditorView, dragHandle, this)
        bottomSheetLogManager.onVisibilityChanged = { visible, _ ->
            // Hide symbol bars when panel is visible
            val symVisibility = if (visible) View.GONE else View.VISIBLE
            findViewById<View>(R.id.symbolBar1)?.visibility = symVisibility
            findViewById<View>(R.id.symbolBar2)?.visibility = symVisibility
        }

        logViewModel = ViewModelProvider(this)[LogViewModel::class.java]
        // 底部面板只显示脚本日志，无需过滤
        logViewModel.getScriptLogs().observe(this) { scriptLogs ->
            logEditorView.setLogEntries(ArrayList(scriptLogs))
            if (bottomSheetLogManager.shouldAutoScroll()) logEditorView.scrollToBottom()
        }
    }

    private fun initGit() {
        currentFilePath?.let { path ->
            val repoRoot = fileManager.findGitRoot(File(path))
            if (repoRoot != null) {
                currentRepoRoot = repoRoot.absolutePath
                // 保存 repo 路径供 Python AI 工具读取
                getSharedPreferences("ai_config", MODE_PRIVATE)
                    .edit().putString("git_repo_path", repoRoot.absolutePath).apply()
                gitIntegration = GitIntegration(this, repoRoot.absolutePath)
                lifecycleScope.launch {
                    gitIntegration?.init()?.onFailure {
                        Toast.makeText(
                            this@EditorActivity,
                            "Git 初始化失败: ${it.message}",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    gitIntegration?.setupUI()
                    // Git 初始化完成后，重新确定工作区根目录并刷新文件树
                    determineWorkspaceRoot()
                    loadFileTree()
                }
            } else {
                // 没有 Git 仓库，直接使用当前文件目录
                determineWorkspaceRoot()
                loadFileTree()
                // 隐藏 Git UI：隐藏两张卡片本身，而不是里面的文字/按钮。
                // 只隐藏子控件的话，卡片会留着 padding 变成空壳——顶部一条 22dp 空条、
                // 底部一个只有「Git 操作」标题的 82dp 空卡，白占抽屉约 128dp。
                findViewById<View>(R.id.gitStatusCard)?.visibility = View.GONE
                findViewById<View>(R.id.gitActionsCard)?.visibility = View.GONE
            }
        }
    }

    private fun observeScriptRunning() {
        coderNavigationImpl.getIsRunningLive().observe(this) { running ->
            updateRunButtonState(running)
        }
    }

    private fun handleBackPress() {
        val callback = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    drawerLayout.isDrawerOpen(GravityCompat.START) -> drawerLayout.closeDrawer(
                        GravityCompat.START
                    )

                    bottomSheetLogManager.isShowing() -> bottomSheetLogManager.hide()
                    documents.busy || preparingDebug -> return
                    !documents.loaded || debuggerController.isDebugging || debugLoad?.isActive == true -> finish()
                    else -> documentAction {
                        if (webViewManager.modified()) showSaveDialog() else finish()
                    }
                }
            }
        }
        onBackPressedDispatcher.addCallback(this, callback)
    }

    private fun showSaveDialog() {
        AlertDialog.Builder(this)
            .setTitle("未保存的修改")
            .setMessage("文件尚未保存，是否保存？")
            .setPositiveButton("保存") { _, _ -> saveFileAndFinish() }
            .setNegativeButton("不保存") { _, _ -> discardChangesAndFinish() }
            .setNeutralButton("取消", null)
            .show()
    }

    private fun discardChangesAndFinish() {
        discardingChanges = true
        currentFilePath?.let { clearDraft(it) }
        isContentModified = false
        finish()
    }

    /**
     * 编辑器不可用兜底：WebView 渲染进程启动失败时，页面不会报错、只会白屏。
     * 这里给出可解释的错误态 + 重试 + 纯文本降级，至少让用户能看到文件内容。
     */
    private fun showEditorUnavailable() {
        val overlay = findViewById<View>(R.id.editorUnavailable) ?: return
        if (overlay.visibility == View.VISIBLE) return
        overlay.visibility = View.VISIBLE
        android.util.Log.w("EditorActivity", "编辑器引擎未就绪：WebView 渲染进程可能启动失败")
        overlay.findViewById<View>(R.id.btn_editor_retry)?.setOnClickListener {
            overlay.visibility = View.GONE
            webViewManager.reloadEditor()
            webViewManager.startReadyWatchdog { showEditorUnavailable() }
        }
        overlay.findViewById<View>(R.id.btn_editor_plaintext)?.setOnClickListener {
            showPlainTextFallback()
        }
    }

    /** 纯文本降级：不依赖 WebView，直接把文件内容显示成只读、可复制的文本。 */
    private fun showPlainTextFallback() {
        val path = currentFilePath ?: run {
            Toast.makeText(this, "还没有打开文件", Toast.LENGTH_SHORT).show()
            return
        }
        lifecycleScope.launch {
            val content = withContext(Dispatchers.IO) {
                fileManager.readFile(path).getOrNull()
            }
            if (content == null) {
                Toast.makeText(this@EditorActivity, "读取文件失败", Toast.LENGTH_LONG).show()
                return@launch
            }
            val text = TextView(this@EditorActivity).apply {
                this.text = content
                typeface = android.graphics.Typeface.MONOSPACE
                textSize = FALLBACK_TEXT_SP
                setTextIsSelectable(true)
                val padding = FALLBACK_PADDING_PX
                setPadding(padding, padding, padding, padding)
            }
            val scroll = android.widget.ScrollView(this@EditorActivity).apply { addView(text) }
            AlertDialog.Builder(this@EditorActivity)
                .setTitle("${File(path).name}（纯文本）")
                .setView(scroll)
                .setPositiveButton("关闭", null)
                .show()
        }
    }

    private fun documentAction(action: suspend EditorDocuments.() -> Unit) {
        if (isFinishing || isDestroyed) return
        if (preparingDebug || debuggerController.isDebugging || debugLoad?.isActive == true) return
        lifecycleScope.launch {
            try {
                documents.perform(action)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: IOException) {
                documentFailed(error)
            } catch (error: SecurityException) {
                documentFailed(error)
            } catch (error: IllegalStateException) {
                documentFailed(error)
            }
        }
    }

    private suspend fun documentFailed(error: Exception) {
        if (documents.loaded) markModified(readModifiedOr(fallback = true))
        Toast.makeText(this, error.message ?: "文件操作失败", Toast.LENGTH_LONG).show()
    }

    private suspend fun readModifiedOr(fallback: Boolean): Boolean {
        return try {
            webViewManager.modified()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: IOException) {
            android.util.Log.w("EditorActivity", "读取编辑器修改状态失败", error)
            fallback
        } catch (error: IllegalStateException) {
            android.util.Log.w("EditorActivity", "编辑器已不可用", error)
            fallback
        }
    }

    private fun markModified(modified: Boolean) {
        isContentModified = modified
        // The bundled editor coalesces onDocChanged events for 250 ms.
        dirtyRecheck?.cancel()
        if (!modified) {
            dirtyRecheck = lifecycleScope.launch {
                delay(DIRTY_RECHECK_MS)
                if (documents.busy || debuggerController.isDebugging) return@launch
                val stillModified = readModifiedOr(fallback = false)
                if (!documents.busy && !debuggerController.isDebugging && stillModified) markModified(true)
            }
        }
        findViewById<MaterialButton>(R.id.btn_code_save)?.isEnabled = modified
        updateTitle()
    }

    private fun loadFile(target: String, reload: Boolean = false) {
        documentAction {
            if (!open(target, reload || (loaded && displayedFilePath == null))) return@documentAction
            displayedFilePath = target
            webViewManager.setBreakpoints(debuggerController.getBreakpoints(target).toList())
            webViewManager.setReadOnly(false)
            markModified(false)
            if (lspEnabled) webViewManager.updateLspDocumentUri("file://$target")
            drawerLayout.closeDrawer(GravityCompat.START)
            webViewManager.focusEditor()
            checkDraft()
        }
    }

    private fun setupFileTree() {
        val recyclerView = findViewById<RecyclerView>(R.id.rvFileTree)
        recyclerView.layoutManager = LinearLayoutManager(this)
        fileTreeAdapter = FileTreeAdapter { node ->
            if (node.isDeleted) {
                showRestoreConfirmDialog(node.relativePath, node.name)
            } else if (node.isDirectory) {
                // 目录已在适配器内部处理展开/折叠，这里不需要额外操作
            } else {
                node.file?.absolutePath?.let { openFileInEditor(it) }
            }
        }
        recyclerView.adapter = fileTreeAdapter
        determineWorkspaceRoot()
        loadFileTree()
    }

    private fun showRestoreConfirmDialog(relativePath: String, fileName: String) {
        AlertDialog.Builder(this)
            .setTitle("还原文件")
            .setMessage("是否还原已删除的文件 \"$fileName\"？")
            .setPositiveButton("还原") { _, _ ->
                restoreDeletedFile(relativePath)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun restoreDeletedFile(relativePath: String) {
        lifecycleScope.launch {
            val result = gitIntegration?.restoreFile(relativePath)
            if (result == true) {
                Toast.makeText(this@EditorActivity, "已还原: $relativePath", Toast.LENGTH_SHORT)
                    .show()
                refreshFileTree()
                gitIntegration?.refreshStatus()
            } else {
                Toast.makeText(this@EditorActivity, "还原失败", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun loadFileTree() {
        val workspace = workspaceRoot ?: return
        lifecycleScope.launch(Dispatchers.IO) {
            val rootNodes = buildFileTreeWithGitStatus(workspace)
            expandPathToCurrentFile(rootNodes, workspace)
            val statusMap = gitIntegration?.getFileStatusMap() ?: emptyMap()
            withContext(Dispatchers.Main) {
                fileTreeAdapter.setRootNodes(rootNodes)
                fileTreeAdapter.updateGitStatus(statusMap)
            }
        }
    }

    /**
     * 展开"当前正在编辑的文件"所在的整条路径，其余目录保持折叠。
     *
     * 这样树默认是收起的（首屏只看到根级几项），但你正在编辑的文件始终可见——
     * 不需要每次进编辑器都手动一层层点开。
     */
    private fun expandPathToCurrentFile(nodes: List<FileTreeNode>, workspace: File) {
        val current = currentFilePath ?: return
        val relative = File(current).relativeToOrNull(workspace) ?: return
        if (relative.startsWith("..")) return

        var level: List<FileTreeNode> = nodes
        for (part in relative.path.split(File.separatorChar)) {
            val node = level.firstOrNull { it.name == part && it.isDirectory } ?: return
            node.isExpanded = true
            level = node.children
        }
    }

    // 构建文件树（包含实际文件和 Git 中 MISSING 的文件）
    private suspend fun buildFileTreeWithGitStatus(root: File): MutableList<FileTreeNode> {
        val statusMap = gitIntegration?.getFileStatusMap() ?: emptyMap()
        // 1. 构建实际存在的文件树（根目录的 children 作为顶层节点）
        val realTree = buildRealFileTree(root, "").toMutableList()
        // 2. 提取 MISSING 文件路径
        val missingPaths =
            statusMap.filter { it.value.type == com.wumin.git.StatusType.MISSING }.keys
        // 3. 将缺失文件节点插入到 realTree 中
        realTree.insertMissingFiles(missingPaths)
        return realTree
    }

    // 递归构建实际存在的文件树
    // parentPath 为空时表示根调用，直接返回 children 避免多一层无用的根目录嵌套
    private fun buildRealFileTree(file: File, parentPath: String): List<FileTreeNode> {
        val node = FileTreeNode(
            file = file,
            name = file.name,
            isDirectory = file.isDirectory,
            relativePath = parentPath,
            // 默认折叠：300dp 的抽屉里如果整棵树全展开，__pycache__ 之类的目录
            // 会瞬间把根级条目挤出屏幕。当前正在编辑的文件路径由
            // expandPathToCurrentFile() 单独展开。
            isExpanded = false
        )
        if (file.isDirectory) {
            val children = file.listFiles()?.filter { f ->
                !f.name.startsWith(".") && (f.isDirectory || EDITABLE_EXTENSIONS.contains(f.extension.lowercase()))
            } ?: emptyList()
            val sorted = children.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name })
            for (child in sorted) {
                val childRelative =
                    if (parentPath.isEmpty()) child.name else "$parentPath/${child.name}"
                val childNode = buildRealFileTree(child, childRelative).first()
                node.addChild(childNode)
            }
        }
        if (parentPath.isEmpty()) {
            // 这个根节点是合成的、不显示（下面只返回它的 children），
            // 但 addChild() 已经把每个顶层节点的 parent 指向它。不清掉的话
            // FileTreeAdapter.getDepth() 会把所有顶层项算成 depth 1，
            // 整棵树整体多缩进一级、每行左边还多出一条不该有的引导线。
            node.children.forEach { it.parent = null }
            return node.children
        }
        return listOf(node)
    }

    private fun saveFile() = documentAction { save() }

    private suspend fun confirmLargeSave(content: String): Boolean {
        if (content.length <= SAFE_CONTENT_SIZE) return true
        return suspendCancellableCoroutine { continuation ->
            val dialog = AlertDialog.Builder(this)
                .setTitle("文件较大")
                .setMessage("当前文件超过 1MB，保存过程可能稍慢，是否继续？")
                .setPositiveButton("确定") { _, _ -> if (continuation.isActive) continuation.resume(true) }
                .setNegativeButton("取消", null)
                .setOnDismissListener { if (continuation.isActive) continuation.resume(false) }
                .show()
            continuation.invokeOnCancellation { runOnUiThread { dialog.dismiss() } }
        }
    }

    private fun saveFileAndFinish() = documentAction {
        if (save()) finish()
    }

    private fun runCode() {
        hideKeyboard()
        val runButton = findViewById<MaterialButton>(R.id.btn_code_run)
        if (runButton != null && !runButton.isEnabled) {
            return
        }
        if (coderNavigationImpl.isScriptRunning()) {
            coderNavigationImpl.stopCurrentScript()
            // 停止期间禁用按钮，避免旧脚本未停完又点“运行”
            runButton?.apply {
                isEnabled = false
                text = "停止中…"
            }
            Toast.makeText(this, "正在停止脚本…", Toast.LENGTH_SHORT).show()
            return
        }
        documentAction {
            val target = path ?: return@documentAction
            if (save()) {
                bottomSheetLogManager.show()
                coderNavigationImpl.runPythonFile(this@EditorActivity, target)
            }
        }
    }

    private fun updateRunButtonState(running: Boolean) {
        val button = findViewById<MaterialButton>(R.id.btn_code_run) ?: return
        button.isEnabled = true
        button.text = if (running) "停止" else "运行"
        button.icon = getDrawable(if (running) R.drawable.code_ic_stop else R.drawable.code_ic_run)
    }

    private fun updateTitle() {
        val fileName = currentFilePath?.let { File(it).name } ?: "未命名"
        supportActionBar?.title = "${if (isContentModified) "* " else ""}$fileName"
        findViewById<TextView>(R.id.tvFileName)?.text = if (isContentModified) "* $fileName" else fileName
    }

    private fun syncEditorTheme() {
        val prefs = getSharedPreferences("editor_prefs", MODE_PRIVATE)
        val themeName = prefs.getString(PREF_EDITOR_THEME, THEME_SYSTEM) ?: THEME_SYSTEM
        applyEditorTheme(themeName)
    }

    /** 固定主题走 CodeMirror 内置表；「跟随应用主题」按当前 Accent/Bg overlay 动态生成。 */
    private fun applyEditorTheme(themeName: String) {
        if (themeName == THEME_SYSTEM) {
            webViewManager.setAppTheme(buildEditorPalette())
        } else {
            webViewManager.setEditorTheme(themeName)
        }
    }

    private fun buildEditorPalette(): org.json.JSONObject {
        val bg = resolveThemeColor("colorSurface", 0)
        val fg = resolveThemeColor("colorOnSurface", 0)
        val muted = resolveThemeColor("colorOnSurfaceVariant", 0)
        val accent = resolveThemeColor("colorPrimary", 0)
        val container = resolveThemeColor("colorSurfaceContainer", 0)
        val containerHigh = resolveThemeColor("colorSurfaceContainerHigh", 0)
        val outline = resolveThemeColor("colorOutlineVariant", 0)
        val accentContainer = resolveThemeColor("colorPrimaryContainer", 0)
        val onAccentContainer = resolveThemeColor("colorOnPrimaryContainer", 0)
        val colors = org.json.JSONObject()
            .put("bg", themeHex(bg))
            .put("fg", themeHex(fg))
            .put("muted", themeHex(muted))
            .put("accent", themeHex(accent))
            .put("container", themeHex(container))
            .put("containerHigh", themeHex(containerHigh))
            .put("outline", themeHex(outline))
            .put("accentContainer", themeHex(accentContainer))
            .put("onAccentContainer", themeHex(onAccentContainer))
            .put("selection", themeHex(mixThemeColor(bg, accent, SELECTION_MIX_RATIO)))
            .put("line", themeHex(container))
        val darkBg = android.graphics.Color.luminance(bg) < DARK_BG_LUMINANCE
        return org.json.JSONObject().put("dark", darkBg).put("colors", colors)
    }

    private fun resolveThemeColor(attrName: String, fallback: Int): Int {
        val attrId = resources.getIdentifier(attrName, "attr", packageName)
        if (attrId == 0) return fallback
        val tv = android.util.TypedValue()
        return if (theme.resolveAttribute(attrId, tv, true)) tv.data else fallback
    }

    private fun themeHex(color: Int): String =
        String.format(java.util.Locale.US, "#%06X", color and COLOR_RGB_MASK)

    private fun mixThemeColor(base: Int, overlay: Int, ratio: Double): Int {
        val br = (base shr COLOR_RED_SHIFT) and COLOR_BYTE_MASK
        val bg = (base shr COLOR_GREEN_SHIFT) and COLOR_BYTE_MASK
        val bb = base and COLOR_BYTE_MASK
        val or = (overlay shr COLOR_RED_SHIFT) and COLOR_BYTE_MASK
        val og = (overlay shr COLOR_GREEN_SHIFT) and COLOR_BYTE_MASK
        val ob = overlay and COLOR_BYTE_MASK
        val r = Math.round(br + (or - br) * ratio).toInt().coerceIn(0, COLOR_CHANNEL_MAX)
        val g = Math.round(bg + (og - bg) * ratio).toInt().coerceIn(0, COLOR_CHANNEL_MAX)
        val b = Math.round(bb + (ob - bb) * ratio).toInt().coerceIn(0, COLOR_CHANNEL_MAX)
        return (COLOR_BYTE_MASK shl COLOR_ALPHA_SHIFT) or
            (r shl COLOR_RED_SHIFT) or (g shl COLOR_GREEN_SHIFT) or b
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        currentFocus?.windowToken?.let { imm.hideSoftInputFromWindow(it, 0) }
    }

    private fun setupKeyboardDetection() {
        val rootView = findViewById<View>(android.R.id.content)
        rootView.viewTreeObserver.addOnGlobalLayoutListener {
            val rect = android.graphics.Rect()
            rootView.getWindowVisibleDisplayFrame(rect)
            val keyboardHeight = rootView.height - rect.bottom
            if (keyboardHeight != lastKeyboardHeight) {
                lastKeyboardHeight = keyboardHeight
                webViewManager.onKeyboardChanged(keyboardHeight)
            }
        }
    }

    private fun showEditPopupMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menuInflater.inflate(R.menu.code_editor_popup_edit, popup.menu)
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.edit_popup_find -> showSearch()
                R.id.edit_popup_go_line -> promptGoToLine()
                R.id.edit_popup_go_file_start -> goToFileStart()
                R.id.edit_popup_go_file_end -> goToFileEnd()
                R.id.edit_popup_go_line_start -> goToLineStart()
                R.id.edit_popup_go_line_end -> goToLineEnd()
                R.id.edit_popup_copy_all -> copyAll()
                R.id.edit_popup_copy_line -> copyLine()
                R.id.edit_popup_del_line -> deleteLine()
                R.id.edit_popup_del_all -> clearAll()
                R.id.edit_popup_line_up -> moveLineUp()
                R.id.edit_popup_line_down -> moveLineDown()
                R.id.edit_popup_fold_all -> foldAll()
                R.id.edit_popup_expand_all -> expandAll()
                R.id.edit_popup_format -> formatCode()
                R.id.snippet_ui_app -> insertUiSnippet(UI_APP_SNIPPET)
                R.id.snippet_ui_layout -> insertUiSnippet(UI_LAYOUT_SNIPPET)
                R.id.snippet_ui_text -> insertUiSnippet(UI_TEXT_SNIPPET)
                R.id.snippet_ui_button -> insertUiSnippet(UI_BUTTON_SNIPPET)
                R.id.snippet_ui_state -> insertUiSnippet(UI_STATE_SNIPPET)
                R.id.snippet_ui_card -> insertUiSnippet(UI_CARD_SNIPPET)
                R.id.snippet_ui_list -> insertUiSnippet(UI_LIST_SNIPPET)
                R.id.snippet_ui_lazy_list -> insertUiSnippet(UI_LAZY_LIST_SNIPPET)
                R.id.snippet_ui_toast -> insertUiSnippet(UI_TOAST_SNIPPET)
                R.id.snippet_ui_dialog -> insertUiSnippet(UI_DIALOG_SNIPPET)
                R.id.snippet_ui_lifecycle -> insertUiSnippet(UI_LIFECYCLE_SNIPPET)
                else -> return@setOnMenuItemClickListener false
            }
            true
        }
        popup.show()
    }

    // ==================== 编辑菜单相关方法 ====================

    private fun insertUiSnippet(snippet: String) {
        webViewManager.insertText(snippet)
    }

    private fun showSearch() {
        webViewManager.showSearch()
    }

    private fun promptGoToLine() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = "行号"
        }
        AlertDialog.Builder(this)
            .setTitle("跳转到行")
            .setView(input)
            .setPositiveButton("确定") { _, _ ->
                val line = input.text.toString().toIntOrNull()
                if (line != null && line > 0) {
                    webViewManager.gotoLine(line)
                } else {
                    Toast.makeText(this, "无效行号", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun goToFileStart() {
        webViewManager.goToFileStart()
    }

    private fun goToFileEnd() {
        webViewManager.goToFileEnd()
    }

    private fun goToLineStart() {
        webViewManager.goToLineStart()
    }

    private fun goToLineEnd() {
        webViewManager.goToLineEnd()
    }

    private fun copyAll() {
        webViewManager.getAllText { text ->
            copyToClipboard(text)
        }
    }

    private fun copyLine() {
        webViewManager.getLineText { text ->
            copyToClipboard(text)
        }
    }

    private fun deleteLine() {
        webViewManager.deleteLine()
    }

    private fun clearAll() {
        webViewManager.clearAll()
    }

    private fun moveLineUp() {
        webViewManager.moveLineUp()
    }

    private fun moveLineDown() {
        webViewManager.moveLineDown()
    }

    private fun foldAll() {
        webViewManager.foldAll()
    }

    private fun expandAll() {
        webViewManager.expandAll()
    }

    private fun formatCode() {
        webViewManager.formatCode()
    }

    private fun copyToClipboard(text: String) {
        if (text.isEmpty()) {
            Toast.makeText(this, "无内容可复制", Toast.LENGTH_SHORT).show()
            return
        }
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("editor", text))
        Toast.makeText(this, "已复制到剪贴板", Toast.LENGTH_SHORT).show()
    }

    // ── Debugger ──

    private fun setupDebugger() {
        debuggerController = DebuggerController(
            scriptRunner = { filePath, isDebug ->
                val runtime = ServiceRegistry.INSTANCE.get(ScriptRuntime::class.java)
                runtime.runScript(filePath, isDebug)
            },
            scriptStopper = { scriptId ->
                val runtime = ServiceRegistry.INSTANCE.get(ScriptRuntime::class.java)
                runtime.stopScript(scriptId)
            }
        )

        debuggerController.onStateChanged = { state ->
            runOnUiThread {
                val toolbar = findViewById<View>(R.id.debugToolbar) ?: return@runOnUiThread
                when (state) {
                    DapClient.State.STOPPED -> {
                        toolbar.visibility = View.VISIBLE
                        findViewById<TextView>(R.id.tvDebugStatus)?.text = "已暂停"
                        webViewManager.setReadOnly(true)
                        webViewManager.setNestedScrollingEnabled(false)
                    }
                    DapClient.State.RUNNING -> {
                        toolbar.visibility = View.VISIBLE
                        findViewById<TextView>(R.id.tvDebugStatus)?.text = "运行中"
                        webViewManager.setReadOnly(true)
                        webViewManager.setNestedScrollingEnabled(false)
                    }
                    else -> {}
                }
            }
        }

        debuggerController.onStoppedAtLine = { line, filePath ->
            runOnUiThread {
                if (line > 0) {
                    if (filePath.isNotEmpty() &&
                        (filePath != displayedFilePath || debugLoad?.isActive == true)) {
                        showDebugFile(filePath, line)
                    } else {
                        webViewManager.highlightDebugLine(line)
                        webViewManager.gotoLine(line)
                    }
                    // Refresh variables and stack trace
                    debuggerController.refreshStackTrace()
                } else {
                    webViewManager.clearDebugLine()
                }
            }
        }

        debuggerController.onDebugOutput = { text, isError ->
            LogManager.getInstance().addLog(text, isError)
        }

        debuggerController.onDebugEnded = {
            runOnUiThread {
                findViewById<View>(R.id.debugToolbar)?.visibility = View.GONE
                webViewManager.clearDebugLine()
                webViewManager.setNestedScrollingEnabled(true)
                bottomSheetLogManager.hideDebugTabs()
                restoreOriginalFileAfterDebug()
                updateRunButtonState(false)
            }
        }

        debuggerController.onBreakpointsChanged = {
            displayedFilePath?.let { path ->
                webViewManager.setBreakpoints(debuggerController.getBreakpoints(path).toList())
            }
        }

        // Wire breakpoint toggle from JS gutter clicks
        webViewManager.setOnToggleBreakpointCallback { line, enabled ->
            val path = displayedFilePath ?: return@setOnToggleBreakpointCallback
            if (enabled) debuggerController.addBreakpoint(path, line)
            else debuggerController.removeBreakpoint(path, line)
        }
    }

    private fun setupDebugToolbar() {
        findViewById<View>(R.id.btn_debug_continue)?.setOnClickListener { debuggerController.continue_() }
        findViewById<View>(R.id.btn_debug_step_over)?.setOnClickListener { debuggerController.stepOver() }
        findViewById<View>(R.id.btn_debug_step_into)?.setOnClickListener { debuggerController.stepInto() }
        findViewById<View>(R.id.btn_debug_step_out)?.setOnClickListener { debuggerController.stepOut() }
        findViewById<View>(R.id.btn_debug_stop)?.setOnClickListener { debuggerController.stopDebug() }
    }

    private fun setupDebugPanels() {
        debuggerController.onVariablesReceived = { vars ->
            runOnUiThread {
                bottomSheetLogManager.variablePanel.updateVariables(vars)
                bottomSheetLogManager.showDebugTabs()
                bottomSheetLogManager.showTab(DebugTab.VARIABLES)
            }
        }
        debuggerController.onStackTraceReceived = { frames ->
            runOnUiThread {
                bottomSheetLogManager.stackPanel.updateStack(frames)
            }
        }
    }

    private fun startDebugging() {
        hideKeyboard()
        if (currentFilePath.isNullOrEmpty()) {
            Toast.makeText(this, "请先保存文件再调试", Toast.LENGTH_SHORT).show()
            return
        }
        if (preparingDebug || documents.busy || debuggerController.isDebugging) return
        preparingDebug = true

        val rootView = findViewById<View>(android.R.id.content)
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        var pending = true

        val doStart = Runnable {
            if (!pending) return@Runnable
            pending = false
            preparingDebug = false
            documentAction {
                val target = path ?: return@documentAction
                if (!save()) return@documentAction
                webViewManager.setReadOnly(true)
                bottomSheetLogManager.showDebugTabs()
                webViewManager.setNestedScrollingEnabled(false)
                displayedFilePath = target
                webViewManager.setBreakpoints(debuggerController.getBreakpoints(target).toList())
                debuggerController.startDebug(target)
            }
        }

        // Check if keyboard is already hidden
        val rect = android.graphics.Rect()
        rootView.getWindowVisibleDisplayFrame(rect)
        val kbNow = rootView.height - rect.bottom
        if (kbNow <= 10) {
            handler.postDelayed(doStart, 50)
            return
        }

        // Fallback timeout — show panel even if keyboard never reports hidden
        handler.postDelayed(doStart, 500)

        // Or show as soon as keyboard finishes hiding
        val layoutListener = object : android.view.ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                val r = android.graphics.Rect()
                rootView.getWindowVisibleDisplayFrame(r)
                if (rootView.height - r.bottom <= 10) {
                    rootView.viewTreeObserver.removeOnGlobalLayoutListener(this)
                    handler.removeCallbacks(doStart)
                    doStart.run()
                }
            }
        }
        rootView.viewTreeObserver.addOnGlobalLayoutListener(layoutListener)
    }

    private fun showDebugFile(path: String, line: Int) {
        debugLoad?.cancel()
        displayedFilePath = path
        debugLoad = lifecycleScope.launch {
            val text = fileManager.readFile(path).getOrNull()
            if (text == null || !webViewManager.replace(text, force = true)) {
                displayedFilePath = null
                Toast.makeText(this@EditorActivity, "调试文件加载失败", Toast.LENGTH_SHORT).show()
                return@launch
            }
            webViewManager.setBreakpoints(debuggerController.getBreakpoints(path).toList())
            webViewManager.highlightDebugLine(line)
            webViewManager.gotoLine(line)
        }
    }

    private fun restoreOriginalFileAfterDebug() {
        val original = currentFilePath ?: return
        if (displayedFilePath == original && debugLoad?.isActive != true) {
            webViewManager.setReadOnly(false)
            return
        }
        debugLoad?.cancel()
        debugLoad = lifecycleScope.launch {
            val text = fileManager.readFile(original).getOrNull()
            if (text == null || !webViewManager.replace(text, force = true)) {
                displayedFilePath = null
                documents.invalidate()
                Toast.makeText(this@EditorActivity, "原文件加载失败，请重新打开", Toast.LENGTH_LONG).show()
                return@launch
            }
            displayedFilePath = original
            markModified(false)
            webViewManager.setBreakpoints(debuggerController.getBreakpoints(original).toList())
            webViewManager.setReadOnly(false)
        }
    }

    private fun showDebugPopupMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menuInflater.inflate(R.menu.code_editor_popup_debug, popup.menu)
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.debug_popup_start_debug -> { startDebugging(); true }
                R.id.debug_popup_stop -> {
                    coderNavigationImpl.stopCurrentScript()
                    debuggerController.stopDebug()
                    true
                }
                R.id.debug_popup_stop_all -> {
                    coderNavigationImpl.stopCurrentScript()
                    debuggerController.stopDebug()
                    true
                }
                R.id.debug_popup_breakpoint -> {
                    webViewManager.getCurrentLine { line ->
                        val path = displayedFilePath ?: return@getCurrentLine
                        if (line in debuggerController.getBreakpoints(path)) {
                            debuggerController.removeBreakpoint(path, line)
                        } else {
                            debuggerController.addBreakpoint(path, line)
                        }
                    }
                    true
                }
                R.id.debug_popup_del_all_breakpoint -> {
                    displayedFilePath?.let { debuggerController.clearAllBreakpoints(it) }
                    Toast.makeText(this, "已清除所有断点", Toast.LENGTH_SHORT).show()
                    true
                }
                else -> true
            }
        }
        popup.show()
    }

    private fun showOtherPopupMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menuInflater.inflate(R.menu.code_editor_popup_other, popup.menu)
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.other_popup_other_open -> shareFile()
                R.id.other_popup_editor_theme -> showThemeDialog()
                R.id.other_popup_font_size -> showFontSizeDialog()
                R.id.other_popup_file_info -> showFileInfo()
                R.id.other_popup_search_python -> searchPackage("python")
                R.id.other_popup_search_java -> searchPackage("java")
                R.id.other_popup_build -> buildSingleFileApk()
                R.id.other_popup_run_preview -> showRunPreviewChooser()
                else -> {}
            }
            true
        }
        popup.show()
    }

    /** 「运行预览」统一入口：默认悬浮界面；可选虚拟屏（默认/自定义分辨率）。 */
    @Suppress("TooGenericExceptionCaught")
    private fun showRunPreviewChooser() {
        val items = arrayOf(
            "悬浮界面（默认，可拖动·可弹窗·可输入）",
            "虚拟屏 1080×1920@420",
            "虚拟屏（自定义宽高 DPI）…",
        )
        AlertDialog.Builder(this)
            .setTitle("运行预览")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> openVirtualUiPreview("float")
                    1 -> openVirtualUiPreview("virtual")
                    else -> showCustomVirtualDialog()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    @Suppress("TooGenericExceptionCaught")
    private fun showCustomVirtualDialog() {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        val pad = (16 * resources.displayMetrics.density).toInt()
        box.setPadding(pad, pad, pad, 0)
        fun field(hint: String, value: String): EditText {
            val e = EditText(this)
            e.hint = hint
            e.setText(value)
            e.inputType = InputType.TYPE_CLASS_NUMBER
            box.addView(e)
            return e
        }
        val widthField = field("宽（320-2048）", "1080")
        val heightField = field("高（320-4096）", "1920")
        val dpiField = field("DPI（120-640）", "420")
        AlertDialog.Builder(this)
            .setTitle("虚拟屏分辨率")
            .setView(box)
            .setPositiveButton("运行") { _, _ ->
                val w = widthField.text.toString().trim().toIntOrNull()
                val h = heightField.text.toString().trim().toIntOrNull()
                val d = dpiField.text.toString().trim().toIntOrNull()
                if (w == null || h == null || d == null) {
                    Toast.makeText(this, "请输入整数", Toast.LENGTH_SHORT).show()
                } else {
                    openVirtualUiPreview("virtual", w, h, d)
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /**
     * 统一运行预览：mode=float 走对话框主题悬浮 Activity（默认交互入口）；
     * mode=virtual 走独立的 :ui_virtual 进程（VirtualDisplay + Presentation + 悬浮预览），
     * 可传宽高/DPI 自定义分辨率（0 = 默认 1080×1920@420）。实现走 core-api 的 VirtualUiDebug。
     */
    @Suppress("TooGenericExceptionCaught") // UI 边界：任何启动失败都转成 Toast，不能让编辑器崩
    private fun openVirtualUiPreview(mode: String, width: Int = 0, height: Int = 0, dpi: Int = 0) {
        val path = currentFilePath ?: run {
            Toast.makeText(this, "没有打开的文件", Toast.LENGTH_SHORT).show()
            return
        }
        if (!path.endsWith(".ui.py")) {
            Toast.makeText(this, "UI 调试只支持 .ui.py 界面脚本", Toast.LENGTH_SHORT).show()
            return
        }
        documentAction {
            if (!save()) return@documentAction
            val api = ServiceRegistry.INSTANCE.getOrNull(com.wumin.core.VirtualUiDebug::class.java)
            if (api == null) {
                Toast.makeText(this@EditorActivity, "当前构建不提供 UI 调试", Toast.LENGTH_SHORT).show()
                return@documentAction
            }
            val launching = if (mode == "float") "正在启动悬浮界面…" else "正在启动虚拟屏预览…"
            Toast.makeText(this@EditorActivity, launching, Toast.LENGTH_SHORT).show()
            val message = withContext(Dispatchers.IO) {
                try {
                    val result = org.json.JSONObject(
                        api.start(this@EditorActivity, path, false, mode, width, height, dpi),
                    )
                    if (result.optBoolean("ok", false)) {
                        val session = result.optJSONObject("session")
                        val sessionMode = session?.optString("mode", mode) ?: mode
                        if (sessionMode == "float") {
                            "悬浮界面已启动（拖标题移动，─/＋ 或右下角 ◢ 缩放，✕ 关闭；可直接打字/弹窗）"
                        } else if (session != null && session.optBoolean("previewShowing", false)) {
                            "虚拟屏预览已启动（可拖动标题移动，点 — 最小化，✕ 关闭）"
                        } else {
                            "虚拟屏已运行（预览未显示：缺悬浮窗权限；View 树/截图/MCP 仍可用）"
                        }
                    } else {
                        "启动失败：" + result.optString("error", "未知错误")
                    }
                } catch (t: Throwable) {
                    "启动失败：" + (t.message ?: t.javaClass.simpleName)
                }
            }
            Toast.makeText(this@EditorActivity, message, Toast.LENGTH_LONG).show()
        }
    }

    /**
     * 把当前文件交给「打包 APK」页。
     *
     * <p>打包页在 app 模块，编辑器在 codeeditor 模块，不能直接 new Intent，
     * 走 core-api 的 ApkBuildNavigation（AppServiceInstaller 注册）。</p>
     */
    private fun buildSingleFileApk() {
        val path = currentFilePath ?: run {
            Toast.makeText(this, "没有打开的文件", Toast.LENGTH_SHORT).show()
            return
        }
        if (!File(path).exists()) {
            Toast.makeText(this, "文件不存在", Toast.LENGTH_SHORT).show()
            return
        }
        // ServiceRegistry 是 Java enum，取不到时用 getOrNull 而不是让它抛异常
        val nav = com.wumin.core.ServiceRegistry.INSTANCE.getOrNull(
            com.wumin.core.ApkBuildNavigation::class.java
        )
        if (nav == null) {
            Toast.makeText(this, "打包入口未就绪", Toast.LENGTH_SHORT).show()
            return
        }
        nav.open(this, path, null)
    }

    private fun shareFile() {
        val path = currentFilePath ?: run {
            Toast.makeText(this, "没有打开的文件", Toast.LENGTH_SHORT).show()
            return
        }
        val file = File(path)
        if (!file.exists()) {
            Toast.makeText(this, "文件不存在", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val uri = FileProvider.getUriForFile(
                this, "$packageName.fileprovider", file
            )
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/*"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "分享文件"))
        } catch (e: Exception) {
            // Fallback: share as plain text
            webViewManager.getEditorContent { content ->
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, content)
                }
                startActivity(Intent.createChooser(intent, "分享文件"))
            }
        }
    }

    private fun showThemeDialog() {
        webViewManager.getThemeNames { names ->
            if (names.isEmpty()) {
                Toast.makeText(this, "主题列表加载失败", Toast.LENGTH_SHORT).show()
                return@getThemeNames
            }
            val prefs = getSharedPreferences("editor_prefs", MODE_PRIVATE)
            val options = listOf(THEME_SYSTEM) + names
            val current = prefs.getString(PREF_EDITOR_THEME, THEME_SYSTEM) ?: THEME_SYSTEM
            val displayNames = options.map { name ->
                when (name) {
                    THEME_SYSTEM -> "跟随应用主题"
                    "light" -> "亮色 (Light)"
                    "dark" -> "暗色 (One Dark)"
                    "monokai" -> "Monokai"
                    "github" -> "GitHub Light"
                    "solarized-dark" -> "Solarized Dark"
                    "dracula" -> "Dracula"
                    "nord" -> "Nord"
                    "tokyo-night" -> "Tokyo Night"
                    "gruvbox-dark" -> "Gruvbox Dark"
                    "ayu-mirage" -> "Ayu Mirage"
                    else -> name
                }
            }
            val checkedIndex = options.indexOf(current).coerceAtLeast(0)

            AlertDialog.Builder(this)
                .setTitle("编辑器主题")
                .setSingleChoiceItems(
                    displayNames.toTypedArray(), checkedIndex
                ) { dialog, which ->
                    val theme = options[which]
                    prefs.edit().putString(PREF_EDITOR_THEME, theme).apply()
                    applyEditorTheme(theme)
                    dialog.dismiss()
                }
                .setNegativeButton("取消", null)
                .show()
        }
    }

    private fun showFileInfo() {
        val path = currentFilePath
        if (path == null) {
            Toast.makeText(this, "没有打开的文件", Toast.LENGTH_SHORT).show()
            return
        }
        lifecycleScope.launch {
            val file = File(path)
            val fileSize = withContext(Dispatchers.IO) { file.length() }
            val sizeStr = when {
                fileSize < 1024 -> "${fileSize} B"
                fileSize < 1024 * 1024 -> "${fileSize / 1024} KB"
                else -> "${"%.1f".format(fileSize.toDouble() / (1024 * 1024))} MB"
            }
            val stats = webViewManager.documentStats()
            if (path != currentFilePath) return@launch
            if (stats == null) {
                Toast.makeText(this@EditorActivity, "读取文件信息失败", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val msg = "文件: ${file.name}\n" +
                    "大小: $sizeStr\n" +
                    "字符: ${stats.chars}\n" +
                    "单词: ${stats.words}\n" +
                    "行数: ${stats.lines}"
            AlertDialog.Builder(this@EditorActivity)
                .setTitle("文件信息")
                .setMessage(msg)
                .setPositiveButton("确定", null)
                .show()
        }
    }

    private fun searchPackage(type: String) {
        val localPackages = if (type == "python") {
            PackageData.getPythonPackages()
        } else {
            PackageData.getAndroidClasses()
        }
        val isJava = type != "python"
        val title = if (isJava) "可用 Java 类" else "Python 常用包"

        val view = layoutInflater.inflate(R.layout.code_dialog_package_browser, null)
        val etFilter = view.findViewById<EditText>(R.id.etPackageFilter)
        val rvPackages = view.findViewById<RecyclerView>(R.id.rvPackages)
        val btnOnline = view.findViewById<Button>(R.id.btnOnlineSearch)
        val pbLoading = view.findViewById<ProgressBar>(R.id.pbSearchLoading)
        val tvEmpty = view.findViewById<TextView>(R.id.tvEmptyHint)

        rvPackages.layoutManager = LinearLayoutManager(this)
        etFilter.hint = if (isJava) "筛选 Java 类..." else "筛选 Python 包..."
        btnOnline.text = if (isJava) "扫描APP类" else "在线搜索"

        var currentList: List<PackageInfo> = localPackages

        fun refreshAdapter(filter: String = etFilter.text?.toString() ?: "") {
            val adapter = PackageAdapter(currentList, filter)
            rvPackages.adapter = adapter
            tvEmpty.visibility = if (adapter.itemCount == 0) View.VISIBLE else View.GONE
        }

        refreshAdapter()

        etFilter.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                refreshAdapter(s?.toString() ?: "")
            }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })

        btnOnline.setOnClickListener {
            val query = etFilter.text?.toString()?.trim() ?: ""
            if (query.isBlank()) {
                Toast.makeText(this, "请输入搜索关键字", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (isJava) {
                pbLoading.visibility = View.VISIBLE
                btnOnline.isEnabled = false
                ClassScanner.scanClasses(this, query) { results ->
                    pbLoading.visibility = View.GONE
                    btnOnline.isEnabled = true
                    if (results.isEmpty()) {
                        Toast.makeText(this@EditorActivity, "未找到匹配的类", Toast.LENGTH_SHORT).show()
                    } else {
                        currentList = results
                        refreshAdapter()
                        Toast.makeText(this@EditorActivity, "找到 ${results.size} 个类", Toast.LENGTH_SHORT).show()
                    }
                }
            } else {
                openPythonSearchDialog(query)
            }
        }

        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(view)
            .setPositiveButton("关闭", null)
            .show()
    }

    private fun openPythonSearchDialog(query: String) {
        val encoded = java.net.URLEncoder.encode(query, "UTF-8")
        val webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.userAgentString = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
            loadUrl("https://pypi.org/search/?q=$encoded")
        }
        AlertDialog.Builder(this)
            .setTitle("PyPI 在线搜索: $query")
            .setView(webView)
            .setPositiveButton("关闭") { _, _ -> webView.destroy() }
            .setOnDismissListener { webView.destroy() }
            .show()
    }

    private fun showFontSizeDialog() {
        val prefs = getSharedPreferences("editor_prefs", MODE_PRIVATE)
        val currentSize = prefs.getInt("font_size", 14)
        val input = EditText(this).apply {
            setText(currentSize.toString())
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = "字体大小 (10-30)"
        }
        AlertDialog.Builder(this)
            .setTitle("编辑器字体大小")
            .setView(input)
            .setPositiveButton("确定") { _, _ ->
                val size = input.text.toString().toIntOrNull()?.coerceIn(10, 30) ?: currentSize
                prefs.edit().putInt("font_size", size).apply()
                webViewManager.setFontSize(size)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun applyEditorFontSize() {
        val prefs = getSharedPreferences("editor_prefs", MODE_PRIVATE)
        val size = prefs.getInt("font_size", 14)
        webViewManager.setFontSize(size)
    }


    override fun onPause() {
        super.onPause()
        if (isFinishing || discardingChanges || !documents.loaded) return
        if (!debuggerController.isDebugging && displayedFilePath == currentFilePath) {
            saveDraft()
        }
    }

    override fun onResume() {
        super.onResume()
        if (::webViewManager.isInitialized) {
            syncEditorTheme()
        }
    }

    private fun clearDraft(path: String) {
        draftGeneration++
        pendingDraft?.cancel()
        getDraftFile(path).delete()
    }

    private fun saveDraft() {
        val path = currentFilePath ?: return
        val generation = ++draftGeneration
        pendingDraft?.cancel()
        pendingDraft = lifecycleScope.launch {
            try {
                val content = webViewManager.draftContent() ?: return@launch
                if (generation != draftGeneration || path != currentFilePath) return@launch
                var temp: File? = null
                try {
                    withContext(Dispatchers.IO) {
                        val file = File.createTempFile("editor_draft_", ".tmp", cacheDir)
                        temp = file
                        file.writeText(content, Charsets.UTF_8)
                    }
                    if (generation == draftGeneration && path == currentFilePath) {
                        if (temp?.renameTo(getDraftFile(path)) != true) throw java.io.IOException("草稿写入失败")
                    }
                } finally {
                    temp?.delete()
                }
            } catch (error: java.io.IOException) {
                android.util.Log.w("EditorActivity", "无法保存编辑草稿", error)
            }
        }
    }

    private fun checkDraft() {
        val path = currentFilePath ?: return
        val generation = draftGeneration
        if (isShowingDraftDialog) return
        lifecycleScope.launch {
            val draftFile = getDraftFile(path)
            val available = withContext(Dispatchers.IO) {
                draftFile.isFile && draftFile.lastModified() > File(path).lastModified()
            }
            if (!available || generation != draftGeneration || path != currentFilePath) return@launch
            if (documents.busy || isShowingDraftDialog || isFinishing) return@launch
            isShowingDraftDialog = true
            AlertDialog.Builder(this@EditorActivity)
                .setTitle("恢复未保存内容")
                .setMessage("检测到上次编辑的草稿。是否恢复？")
                .setPositiveButton("恢复") { _, _ ->
                    documentAction {
                        if (generation != draftGeneration || currentFilePath != path) return@documentAction
                        val content = fileManager.readFile(draftFile.path).getOrThrow()
                        if (webViewManager.replace(content, force = false, draft = true)) {
                            markModified(true)
                        } else {
                            Toast.makeText(this@EditorActivity, "内容已变化，未覆盖当前编辑", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                .setNegativeButton("丢弃") { _, _ -> clearDraft(path) }
                .setOnDismissListener { isShowingDraftDialog = false }
                .show()
        }
    }

    private fun getDraftFile(filePath: String): File {
        val hash = filePath.hashCode().toUInt().toString(16)
        return File(cacheDir, ".editor_draft_$hash")
    }

    override fun onDestroy() {
        if (::debuggerController.isInitialized) {
            debuggerController.release()
        }
        webViewManager.onDestroy()
        gitIntegration?.close()
        coderNavigationImpl.destroy()
        super.onDestroy()
    }
}
