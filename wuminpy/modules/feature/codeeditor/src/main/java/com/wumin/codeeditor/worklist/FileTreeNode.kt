package com.wumin.codeeditor.worklist

import java.io.File

data class FileTreeNode(
    val file: File?,                      // 已删除的文件可为 null
    val name: String,                     // 显示名称
    val isDirectory: Boolean,
    val relativePath: String,
    var isExpanded: Boolean = false,
    val isDeleted: Boolean = false,       // 是否为已删除的文件
    val children: MutableList<FileTreeNode> = mutableListOf()
) {
    var parent: FileTreeNode? = null

    fun addChild(child: FileTreeNode) {
        children.add(child)
        child.parent = this
    }
}

/** Git 路径相对于工作区。沿每一级目录查找，避免在同名的祖先目录提前停止。 */
internal fun MutableList<FileTreeNode>.insertMissingFiles(paths: Set<String>) {
    for (path in paths) {
        val name = path.substringAfterLast('/')
        val directory = path.substringBeforeLast('/', "")
        val parent = if (directory.isEmpty()) null else findDirectory(directory) ?: continue
        val siblings = parent?.children ?: this
        if (siblings.none { it.name == name }) {
            val missing = FileTreeNode(null, name, isDirectory = false, relativePath = path, isDeleted = true)
            if (parent == null) add(missing) else parent.addChild(missing)
        }
    }
}

private fun List<FileTreeNode>.findDirectory(path: String): FileTreeNode? {
    var children = this
    var current: FileTreeNode? = null
    for (part in path.split('/')) {
        current = children.firstOrNull { it.isDirectory && it.name == part } ?: return null
        children = current.children
    }
    return current
}
