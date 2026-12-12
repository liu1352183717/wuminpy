// EditorActivity.kt (重构后)
package com.wumin.codeeditor

import com.wumin.core.ui.BaseHostActivity
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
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
import com.wumin.codeeditor.debug.DapClient
import com.wumin.core.ScriptRuntime
import com.wumin.core.ServiceRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class EditorActivity : BaseHostActivity() {

    private var currentRepoRoot: String? = null
    private lateinit var webViewManager: EditorWebViewManager
    private lateinit var fileManager: FileManager
    private lateinit var bottomSheetLogManager: BottomSheetLogManager
    private var gitIntegration: GitIntegration? = null
    private lateinit var coderNavigationImpl: CoderNavigationImpl
    private lateinit var drawerLayout: DrawerLayout

    private var currentFilePath: String? = null
    private var isContentModified = false
    private lateinit var logViewModel: LogViewModel

    private lateinit var debuggerController: DebuggerController
    private var displayedFilePath: String? = null  // file currently shown in editor (debug may switch it)

    // 在 EditorActivity 中添加成员
    private lateinit var fileTreeAdapter: FileTreeAdapter
    private var workspaceRoot: File? = null

    companion object {
        private const val SAFE_CONTENT_SIZE = 1024 * 1024
        private const val PREF_EDITOR_THEME = "editor_theme"
        private const val THEME_SYSTEM = "system"

        private val EDITABLE_EXTENSIONS = setOf(
            "py", "java", "kt", "js", "ts", "jsx", "tsx", "html", "css", "json",
            "xml", "yml", "yaml", "md", "txt", "cfg", "ini", "toml", "sh", "bat",
            "c", "cpp", "h", "hpp", "rs", "go", "rb", "php", "swift", "gradle",
            "properties", "csv", "log", "sql"
        )

        private val UI_APP_SNIPPET = """
from wumin.context import show_toast
from wumin_ui import App, Button, State, Text, VStack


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
from wumin.context import show_toast

show_toast("message")
        """.trimIndent()

        private val UI_DIALOG_SNIPPET = """
from wumin.context import show_toast
from wumin_ui import Button, confirm, show_floating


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

        // 打开文件
        currentFilePath = intent.getStringExtra("file_path")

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


        currentFilePath?.let { loadFile(it) }
        checkDraft()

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
        // 如果当前打开的就是该文件，无需重新加载
        if (currentFilePath == path) {
            drawerLayout.closeDrawer(GravityCompat.START)
            return
        }
        // 保存当前修改（如果有）
        if (isContentModified) {
            // 可选：提示保存
            saveFile()
        }
        currentFilePath = path
        loadFile(path)
        // 通知 LSP 更新文档 URI
        if (lspEnabled) {
            webViewManager.updateLspDocumentUri("file://$path")
        }
        // 关闭侧边栏
        drawerLayout.closeDrawer(GravityCompat.START)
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
            onEditorReadyCallback = {
                syncEditorTheme()
                applyEditorFontSize()
                if (lspEnabled) {
                    val docUri = currentFilePath?.let { "file://$it" }
                    val pluginSettings = AppConfig.getLspPluginSettingsJson()
                    webViewManager.enableLSP(AppConfig.lspServer, docUri, pluginSettings)
                } else {
                    webViewManager.disableLSP()
                }
                currentFilePath?.let { loadFile(it) }
                // On first open there's no cursor — focus after content loads
                webView.postDelayed({ webViewManager.focusEditor() }, 400)
            },
            onCursorChangedCallback = { line, column ->
                findViewById<TextView>(R.id.tvCursorPos)?.text = "Ln $line, Col $column"
            },
            onDocChangedCallback = {
                if (!::webViewManager.isInitialized) return@EditorWebViewManager
                isContentModified = true
                updateTitle()
                findViewById<MaterialButton>(R.id.btn_code_save)?.isEnabled = true
            },
            onUndoRedoStateChangedCallback = { canUndo, canRedo ->
                findViewById<MaterialButton>(R.id.btn_code_undo)?.isEnabled = canUndo
                findViewById<MaterialButton>(R.id.btn_code_redo)?.isEnabled = canRedo
            }
        )

        // WebView 渲染进程起不来时不会报错，只会一直白屏：超时后显示可操作的错误态。
        webViewManager.startReadyWatchdog(4000L) { showEditorUnavailable() }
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

    private fun initBottomSheet() {
        val bottomSheet = findViewById<FrameLayout>(R.id.bottomSheetContainer)
        val logEditorView = findViewById<LogEditorView>(R.id.log_view)
        val dragHandle = findViewById<View>(R.id.dragHandle)
        bottomSheetLogManager = BottomSheetLogManager(bottomSheet, logEditorView, dragHandle, this)
        bottomSheetLogManager.onVisibilityChanged = { visible, heightPx ->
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
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    drawerLayout.isDrawerOpen(GravityCompat.START) -> drawerLayout.closeDrawer(
                        GravityCompat.START
                    )

                    bottomSheetLogManager.isShowing() -> bottomSheetLogManager.hide()
                    isContentModified -> showSaveDialog()
                    else -> finish()
                }
            }
        })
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
        currentFilePath?.let { getDraftFile(it).delete() }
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
            webViewManager.startReadyWatchdog(4000L) { showEditorUnavailable() }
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
                textSize = 13f
                setTextIsSelectable(true)
                setPadding(48, 48, 48, 48)
            }
            val scroll = android.widget.ScrollView(this@EditorActivity).apply { addView(text) }
            AlertDialog.Builder(this@EditorActivity)
                .setTitle("${File(path).name}（纯文本）")
                .setView(scroll)
                .setPositiveButton("关闭", null)
                .show()
        }
    }

    private fun loadFile(path: String) {
        displayedFilePath = path
        lifecycleScope.launch {
            val result = fileManager.readFile(path)
            if (result.isSuccess) {
                webViewManager.setEditorContent(result.getOrNull() ?: "") {
                    isContentModified = false
                    updateTitle()
                    findViewById<MaterialButton>(R.id.btn_code_save)?.isEnabled = false
                }
            } else {
                Toast.makeText(this@EditorActivity, "读取文件失败", Toast.LENGTH_LONG).show()
            }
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
                openFileInEditor(node.file!!.absolutePath)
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
        if (workspaceRoot == null) return
        lifecycleScope.launch(Dispatchers.IO) {
            val rootNodes = buildFileTreeWithGitStatus(workspaceRoot!!)
            expandPathToCurrentFile(rootNodes, workspaceRoot!!)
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
        val relative = runCatching {
            File(current).relativeTo(workspace).path
        }.getOrNull() ?: return
        if (relative.startsWith("..")) return  // 当前文件不在工作区内

        var level: List<FileTreeNode> = nodes
        for (part in relative.split("/")) {
            val node = level.firstOrNull { it.name == part } ?: return
            if (!node.isDirectory) return  // 走到文件本身，结束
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
        insertMissingNodes(realTree, missingPaths, root)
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

    // 将已删除文件节点插入到现有树中
    private fun insertMissingNodes(
        rootNodes: MutableList<FileTreeNode>,
        missingPaths: Set<String>,
        workspaceRoot: File
    ) {
        for (path in missingPaths) {
            val parts = path.split("/")
            val fileName = parts.last()
            val parentRelativePath = parts.dropLast(1).joinToString("/")
            if (parentRelativePath.isEmpty()) {
                // 根级文件，直接添加到 rootNodes
                val exists = rootNodes.any { it.name == fileName && it.isDeleted }
                if (!exists) {
                    rootNodes.add(FileTreeNode(
                        file = null,
                        name = fileName,
                        isDirectory = false,
                        relativePath = path,
                        isDeleted = true
                    ))
                }
            } else {
                val parentNode = findNodeByRelativePath(rootNodes, parentRelativePath)
                if (parentNode != null) {
                    val exists = parentNode.children.any { it.name == fileName && it.isDeleted }
                    if (!exists) {
                        parentNode.addChild(FileTreeNode(
                            file = null,
                            name = fileName,
                            isDirectory = false,
                            relativePath = path,
                            isDeleted = true
                        ))
                    }
                }
            }
        }
    }

    // 根据相对路径查找节点（递归）
    private fun findNodeByRelativePath(
        nodes: List<FileTreeNode>,
        relativePath: String
    ): FileTreeNode? {
        if (relativePath.isEmpty()) return nodes.firstOrNull()
        val parts = relativePath.split("/")
        var currentNodes = nodes
        for (part in parts) {
            val found = currentNodes.firstOrNull { it.name == part && it.isDirectory }
            if (found == null) return null
            if (part == parts.last()) return found
            currentNodes = found.children
        }
        return null
    }


    private fun saveFile() {
        webViewManager.getEditorContent { content ->
            performSave(content, onSuccess = null)
        }
    }

    private fun performSave(content: String, onSuccess: (() -> Unit)?) {
        val targetPath = currentFilePath ?: run {
            Toast.makeText(this, "保存失败：未指定文件路径", Toast.LENGTH_SHORT).show()
            return
        }
        if (content.length > SAFE_CONTENT_SIZE) {
            AlertDialog.Builder(this)
                .setTitle("文件较大")
                .setMessage("当前文件超过 1MB，保存过程可能稍慢，是否继续？")
                .setPositiveButton("确定") { _, _ ->
                    saveInBackground(content, targetPath, onSuccess)
                }
                .setNegativeButton("取消", null)
                .show()
        } else {
            saveInBackground(content, targetPath, onSuccess)
        }
    }

    private fun saveInBackground(content: String, path: String, onSuccess: (() -> Unit)?) {
        lifecycleScope.launch {
            val result = fileManager.writeFile(path, content)
            withContext(Dispatchers.Main) {
                if (result.isSuccess) {
                    isContentModified = false
                    updateTitle()
                    findViewById<MaterialButton>(R.id.btn_code_save)?.isEnabled = false
                    getDraftFile(path).delete()
                    onSuccess?.invoke()
                    gitIntegration?.refreshStatus()  // 刷新Git状态
                } else {
                    Toast.makeText(
                        this@EditorActivity,
                        "保存失败: ${result.exceptionOrNull()?.message}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun saveFileAndFinish() {
        webViewManager.getEditorContent { content ->
            performSave(content) { finish() }
        }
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
        webViewManager.getEditorContent { content ->
            if (currentFilePath.isNullOrEmpty()) {
                Toast.makeText(this, "请先保存文件再运行", Toast.LENGTH_SHORT).show()
                return@getEditorContent
            }
            performSave(content) {
                bottomSheetLogManager.show()
                coderNavigationImpl.runPythonFile(this, currentFilePath!!)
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
        findViewById<TextView>(R.id.tvFileName)?.text = fileName
    }

    private fun syncEditorTheme() {
        val prefs = getSharedPreferences("editor_prefs", MODE_PRIVATE)
        val themeName = prefs.getString(PREF_EDITOR_THEME, THEME_SYSTEM) ?: THEME_SYSTEM
        webViewManager.setEditorTheme(resolveEditorTheme(themeName))
    }

    private fun resolveEditorTheme(themeName: String): String {
        if (themeName != THEME_SYSTEM) return themeName
        return if (isNightMode()) "dark" else "light"
    }

    private fun isNightMode(): Boolean {
        val nightMode = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return nightMode == Configuration.UI_MODE_NIGHT_YES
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
                    DapClient.State.TERMINATED -> {
                        toolbar.visibility = View.GONE
                        webViewManager.clearDebugLine()
                        webViewManager.setReadOnly(false)
                        webViewManager.setNestedScrollingEnabled(true)
                        bottomSheetLogManager.hideDebugTabs()
                        restoreOriginalFileAfterDebug()
                    }
                    DapClient.State.DISCONNECTED -> {
                        // Transient disconnects during DAP connect retries; don't alter panel or read-only state.
                        webViewManager.clearDebugLine()
                    }
                    else -> {}
                }
            }
        }

        debuggerController.onStoppedAtLine = { line, filePath ->
            runOnUiThread {
                if (line > 0) {
                    if (filePath.isNotEmpty() && filePath != displayedFilePath) {
                        // Debugger landed in a different file — load it with its breakpoints
                        displayedFilePath = filePath
                        val bps = debuggerController.getBreakpoints(filePath)
                        webViewManager.loadDebugFile(filePath, line, bps.toList())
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

        // Wire breakpoint toggle from JS gutter clicks
        webViewManager.setOnToggleBreakpointCallback { line, enabled ->
            val path = currentFilePath ?: return@setOnToggleBreakpointCallback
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
        webViewManager.setReadOnly(true)

        val rootView = findViewById<View>(android.R.id.content)
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        var pending = true

        val doStart = Runnable {
            if (!pending) return@Runnable
            pending = false
            bottomSheetLogManager.showDebugTabs()
            webViewManager.setNestedScrollingEnabled(false)
            webViewManager.getEditorContent { content ->
                performSave(content) {
                    displayedFilePath = currentFilePath
                    val bps = debuggerController.getBreakpoints(currentFilePath!!)
                    webViewManager.setBreakpoints(bps.toList())
                    debuggerController.startDebug(currentFilePath!!)
                }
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

    private fun restoreOriginalFileAfterDebug() {
        val original = currentFilePath ?: return
        if (displayedFilePath != original) {
            displayedFilePath = original
            lifecycleScope.launch {
                val result = fileManager.readFile(original)
                if (result.isSuccess) {
                    webViewManager.setEditorContent(result.getOrNull() ?: "") {
                        isContentModified = false
                        updateTitle()
                        findViewById<MaterialButton>(R.id.btn_code_save)?.isEnabled = false
                        // Restore breakpoints for the original file after content loads
                        val bps = debuggerController.getBreakpoints(original)
                        if (bps.isNotEmpty()) {
                            webViewManager.setBreakpoints(bps.toList())
                        }
                    }
                }
            }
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
                        val path = currentFilePath
                        if (path != null) {
                            // Toggle: if breakpoint exists, remove; if not, add
                            val bps = debuggerController.getBreakpoints(path)
                            if (bps.contains(line)) {
                                debuggerController.removeBreakpoint(path, line)
                                webViewManager.setBreakpoints(debuggerController.getBreakpoints(path).toList())
                            } else {
                                debuggerController.addBreakpoint(path, line)
                                webViewManager.setBreakpoints(debuggerController.getBreakpoints(path).toList())
                            }
                        }
                    }
                    true
                }
                R.id.debug_popup_del_all_breakpoint -> {
                    debuggerController.clearAllBreakpoints(currentFilePath)
                    webViewManager.setBreakpoints(emptyList())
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
                else -> {}
            }
            true
        }
        popup.show()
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
            com.wumin.core.ApkBuildNavigation::class.java)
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
                    webViewManager.setEditorTheme(resolveEditorTheme(theme))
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
        lifecycleScope.launch(Dispatchers.IO) {
            val file = File(path)
            val fileSize = if (file.exists()) file.length() else 0L
            val sizeStr = when {
                fileSize < 1024 -> "${fileSize} B"
                fileSize < 1024 * 1024 -> "${fileSize / 1024} KB"
                else -> "${"%.1f".format(fileSize.toDouble() / (1024 * 1024))} MB"
            }
            withContext(Dispatchers.Main) {
                webViewManager.getEditorContent { content ->
                    val charCount = content.length
                    val lineCount = content.lines().size
                    // Count non-whitespace runs as approximate "words"
                    val wordCount = content.split(Regex("\\s+")).filter { it.isNotEmpty() }.size
                    val msg = "文件: ${file.name}\n" +
                            "大小: $sizeStr\n" +
                            "字符: $charCount\n" +
                            "单词: $wordCount\n" +
                            "行数: $lineCount"
                    AlertDialog.Builder(this@EditorActivity)
                        .setTitle("文件信息")
                        .setMessage(msg)
                        .setPositiveButton("确定", null)
                        .show()
                }
            }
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
        if (!discardingChanges && isContentModified && currentFilePath != null) {
            saveDraft()
        }
    }

    override fun onResume() {
        super.onResume()
        if (::webViewManager.isInitialized) {
            syncEditorTheme()
        }
    }

    private fun saveDraft() {
        val path = currentFilePath ?: return
        webViewManager.getEditorContent { content ->
            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val draftFile = getDraftFile(path)
                    draftFile.writeText(content, Charsets.UTF_8)
                } catch (_: Exception) {}
            }
        }
    }

    private fun checkDraft() {
        val path = currentFilePath ?: return
        if (isShowingDraftDialog) return
        lifecycleScope.launch(Dispatchers.IO) {
            val draftFile = getDraftFile(path)
            if (!draftFile.exists() || draftFile.length() == 0L) return@launch
            val draftTime = draftFile.lastModified()
            val srcTime = File(path).lastModified()
            if (draftTime <= srcTime) return@launch
            withContext(Dispatchers.Main) {
                if (isShowingDraftDialog) return@withContext
                isShowingDraftDialog = true
                AlertDialog.Builder(this@EditorActivity)
                    .setTitle("恢复未保存内容")
                    .setMessage("检测到上次编辑的草稿。是否恢复？")
                    .setPositiveButton("恢复") { _, _ ->
                        isShowingDraftDialog = false
                        lifecycleScope.launch(Dispatchers.IO) {
                            val content = draftFile.readText(Charsets.UTF_8)
                            withContext(Dispatchers.Main) {
                                webViewManager.setEditorContent(content)
                                isContentModified = true
                                updateTitle()
                            }
                        }
                    }
                    .setNegativeButton("丢弃") { _, _ ->
                        isShowingDraftDialog = false
                        draftFile.delete()
                    }
                    .setOnDismissListener { isShowingDraftDialog = false }
                    .show()
            }
        }
    }

    private fun getDraftFile(filePath: String): File {
        val hash = filePath.hashCode().toUInt().toString(16)
        return File(cacheDir, ".editor_draft_$hash")
    }

    override fun onDestroy() {
        if (::debuggerController.isInitialized) debuggerController.release()
        webViewManager.onDestroy()
        gitIntegration?.close()
        coderNavigationImpl.destroy()
        cacheDir.listFiles()?.forEach {
            val name = it.name
            if (name.startsWith("temp_") || name.startsWith("editor_content_")) it.delete()
        }
        super.onDestroy()
    }
}
