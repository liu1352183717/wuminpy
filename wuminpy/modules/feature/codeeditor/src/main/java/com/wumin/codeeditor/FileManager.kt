// FileManager.kt
package com.wumin.codeeditor

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class FileManager(private val context: Context) {

    suspend fun readFile(path: String): Result<String> = withContext(Dispatchers.IO) {
        try {
            val content = File(path).readText()
            Result.success(content)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun writeFile(path: String, content: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val file = File(path)
            file.parentFile?.mkdirs()
            file.writeText(content)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun findGitRoot(file: File): File? {
        var current = file
        while (current.parentFile != null) {
            if (File(current, ".git").exists()) return current
            current = current.parentFile!!
        }
        return null
    }
}