package com.wumin.core.debug

import java.io.File
import java.io.IOException

/** Commit edits and enqueue their DAP messages in the same order, including empty lists. */
internal class BreakpointStore(private val publish: (String, List<Int>) -> Unit) {
    private val files = linkedMapOf<String, Set<Int>>()

    fun path(file: String): String = try {
        File(file).canonicalPath
    } catch (_: IOException) {
        File(file).absoluteFile.normalize().path
    }

    fun lines(file: String): Set<Int> {
        val key = path(file)
        return synchronized(this) { files[key].orEmpty().toSet() }
    }

    @Synchronized
    fun snapshot(): Map<String, List<Int>> = files.mapValues { it.value.sorted() }

    fun edit(file: String, transform: (Set<Int>) -> Collection<Int>): Set<Int> {
        val key = path(file)
        return synchronized(this) {
            val before = files[key].orEmpty()
            val after = transform(before).filter { it > 0 }.toSortedSet()
            if (after != before) {
                if (after.isEmpty()) files.remove(key) else files[key] = after
                publish(key, after.toList())
            }
            after.toSet()
        }
    }

    @Synchronized
    fun clear() {
        val paths = files.keys.toList()
        files.clear()
        paths.forEach { publish(it, emptyList()) }
    }
}
