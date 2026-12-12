package com.wumin.codeeditor

import android.content.Context
import dalvik.system.DexFile
import java.util.concurrent.Executors

object ClassScanner {

    private val executor = Executors.newSingleThreadExecutor()

    fun scanClasses(context: Context, query: String, onResult: (List<PackageInfo>) -> Unit) {
        executor.execute {
            val result = mutableListOf<PackageInfo>()
            try {
                val dexFile = DexFile(context.packageCodePath)
                val entries = dexFile.entries()
                val queryLower = query.lowercase().trim()
                while (entries.hasMoreElements()) {
                    val className = entries.nextElement()
                    if (className.lowercase().contains(queryLower)) {
                        val shortName = className.substringAfterLast('.')
                        result.add(PackageInfo(
                            name = className,
                            description = shortName,
                            installCommand = className,
                            copyText = className
                        ))
                    }
                    if (result.size >= 150) break
                }
                dexFile.close()
            } catch (_: Exception) {}
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                onResult(result.sortedBy { it.name.lowercase() })
            }
        }
    }
}
