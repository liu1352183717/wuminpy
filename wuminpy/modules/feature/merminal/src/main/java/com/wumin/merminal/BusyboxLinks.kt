package com.wumin.merminal

import android.os.Build
import androidx.annotation.RequiresApi
import java.io.File
import java.nio.file.Files

internal object BusyboxLinks {
    private val applet = Regex("""[a-zA-Z0-9_+.-]+|\[\[?""")

    internal fun validName(name: String): Boolean =
        name != "busybox" && name != "." && name != ".." && applet.matches(name)

    // 保留独立工具、其他软件创建的链接和已经指向 usr/bin/busybox 的链接。
    internal fun legacyTarget(target: File, packageName: String): Boolean {
        if (target.name != "libbusybox.so") return false
        val lib = target.parentFile?.parentFile ?: return false
        val apk = lib.parentFile ?: return false
        return lib.name == "lib" && (apk.name == packageName || apk.name.startsWith("$packageName-"))
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    fun install(binDir: File, name: String, packageName: String): Boolean {
        if (!validName(name)) return false
        val path = File(binDir, name).toPath()
        if (Files.isSymbolicLink(path)) {
            if (!legacyTarget(Files.readSymbolicLink(path).toFile(), packageName)) return false
            Files.delete(path)
        } else if (Files.exists(path)) {
            return false
        }
        Files.createSymbolicLink(path, File(binDir, "busybox").toPath())
        return true
    }
}
