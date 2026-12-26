package com.wumin.codeeditor

import java.io.IOException

/** The visible document owns its path until the replacement has been accepted. */
internal class EditorDocuments(
    initialPath: String?,
    private val view: DocumentView,
    private val read: suspend (String) -> Result<String>,
    private val write: suspend (String, String) -> Result<Unit>,
    private val confirm: suspend (String) -> Boolean,
    private val onSaved: (String) -> Unit
) {
    var path = initialPath
        private set
    var loaded = false
        private set
    var busy = false
        private set

    fun invalidate() {
        loaded = false
    }

    // All entries run on the main thread. Never queue a second action that
    // might end up running against a different file.
    suspend fun perform(action: suspend EditorDocuments.() -> Unit) {
        if (busy) return
        busy = true
        try {
            action()
        } finally {
            busy = false
        }
    }

    suspend fun open(target: String, reload: Boolean = false): Boolean {
        if (loaded && !reload) {
            if (view.modified() && !save()) return false
        }
        val text = read(target).getOrThrow()
        if (!view.replace(text, force = !loaded || reload)) {
            throw IOException("内容已变化或加载失败，未切换文件")
        }
        path = target
        loaded = true
        return true
    }

    private fun writablePath(): String {
        val target = path ?: throw IOException("未指定文件路径")
        if (!loaded) throw IOException("文件尚未加载完成")
        return target
    }

    suspend fun save(): Boolean {
        val target = writablePath()
        val content = view.capture()
        var written = false
        try {
            if (!confirm(content)) return false
            write(target, content).getOrThrow()
            written = true
        } finally {
            if (!written) view.finishSave(false)
        }
        if (!view.finishSave(true)) throw IOException("保存期间又有修改，已保留当前编辑内容，请再次保存")
        onSaved(target)
        return true
    }
}

interface DocumentView {
    suspend fun modified(): Boolean
    suspend fun capture(): String
    suspend fun finishSave(success: Boolean): Boolean
    suspend fun replace(text: String, force: Boolean, draft: Boolean = false): Boolean
}
