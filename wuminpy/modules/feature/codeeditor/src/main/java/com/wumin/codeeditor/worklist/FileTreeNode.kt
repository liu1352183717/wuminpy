package com.wumin.codeeditor.worklist

import java.io.File
// FileTreeNode.kt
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