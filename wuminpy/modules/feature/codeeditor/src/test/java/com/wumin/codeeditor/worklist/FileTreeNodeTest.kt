package com.wumin.codeeditor.worklist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FileTreeNodeTest {
    @Test fun deletedFileBelongsToTheInnermostRepeatedDirectory() {
        val outer = FileTreeNode(null, "src", true, "src")
        val inner = FileTreeNode(null, "src", true, "src/src")
        outer.addChild(inner)
        val root = mutableListOf(outer)
        val deleted = setOf("src/src/a.py", "top.py", "absent/ignored.py")
        repeat(2) { root.insertMissingFiles(deleted) }
        assertEquals(listOf("src", "top.py"), root.map { it.name })
        assertNull(root.last().parent)
        assertSame(inner, outer.children.single())
        val file = inner.children.single()
        assertEquals("src/src/a.py", file.relativePath)
        assertTrue(file.isDeleted)
        assertSame(inner, file.parent)
    }
}
