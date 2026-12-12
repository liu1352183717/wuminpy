package com.wumin.git

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.ConcurrentHashMap

/**
 * 供 Python 端通过 JavaClass 调用的 Git 静态桥接层。
 *
 * 所有方法均为同步阻塞（内部用 runBlocking 包装 GitManager 的 suspend API），
 * 直接返回 JSON 字符串，Python 端用 json.loads() 解析。
 *
 * 使用方式（Python）:
 *     GitBridge = JavaClass("com.wumin.git.GitBridge")
 *     result = GitBridge.open(repo_path)
 */
object GitBridge {

    private val managers = ConcurrentHashMap<String, GitManager>()

    @JvmStatic
    fun open(repoPath: String): String = runBlocking(Dispatchers.IO) {
        val gm = GitManager(repoPath)
        gm.initOrOpen().fold(
            onSuccess = { managers[repoPath] = gm; """{"status":"ok"}""" },
            onFailure = { """{"status":"error","msg":"${it.message}"}""" }
        )
    }

    @JvmStatic
    fun status(repoPath: String): String = runBlocking(Dispatchers.IO) {
        val gm = managers[repoPath]
        if (gm == null) {
            val ok = ensureOpened(repoPath)
            if (!ok) return@runBlocking """{"status":"error","msg":"仓库未打开"}"""
        }
        val g = managers[repoPath]!!
        g.getStatus().fold(
            onSuccess = { statusMap ->
                val arr = JSONArray()
                for ((path, fs) in statusMap) {
                    val obj = JSONObject()
                    obj.put("path", path)
                    obj.put("type", fs.type.name)
                    arr.put(obj)
                }
                JSONObject().apply {
                    put("status", "ok")
                    put("files", arr)
                }.toString()
            },
            onFailure = { """{"status":"error","msg":"${it.message}"}""" }
        )
    }

    @JvmStatic
    fun diff(repoPath: String, filePath: String?): String = runBlocking(Dispatchers.IO) {
        val gm = managers[repoPath]
        if (gm == null) {
            val ok = ensureOpened(repoPath)
            if (!ok) return@runBlocking """{"status":"error","msg":"仓库未打开"}"""
        }
        val g = managers[repoPath]!!
        val path = if (filePath.isNullOrEmpty() || filePath == "null") null else filePath
        g.getDiff(path).fold(
            onSuccess = { diffText ->
                JSONObject().apply {
                    put("status", "ok")
                    put("diff", diffText)
                }.toString()
            },
            onFailure = { """{"status":"error","msg":"${it.message}"}""" }
        )
    }

    @JvmStatic
    fun commit(repoPath: String, message: String): String = runBlocking(Dispatchers.IO) {
        val gm = managers[repoPath]
        if (gm == null) {
            val ok = ensureOpened(repoPath)
            if (!ok) return@runBlocking """{"status":"error","msg":"仓库未打开"}"""
        }
        val g = managers[repoPath]!!
        if (message.isNullOrBlank()) {
            return@runBlocking """{"status":"error","msg":"提交信息不能为空"}"""
        }
        val addR = g.add(".")
        if (addR.isFailure) {
            return@runBlocking """{"status":"error","msg":"暂存失败: ${addR.exceptionOrNull()?.message}"}"""
        }
        g.commit(message).fold(
            onSuccess = { """{"status":"ok","msg":"提交成功"}""" },
            onFailure = { """{"status":"error","msg":"${it.message}"}""" }
        )
    }

    @JvmStatic
    fun log(repoPath: String, maxCount: Int): String = runBlocking(Dispatchers.IO) {
        val gm = managers[repoPath]
        if (gm == null) {
            val ok = ensureOpened(repoPath)
            if (!ok) return@runBlocking """{"status":"error","msg":"仓库未打开"}"""
        }
        val g = managers[repoPath]!!
        val count = if (maxCount <= 0) 20 else maxCount
        g.getCommitHistory(count).fold(
            onSuccess = { commits ->
                val arr = JSONArray()
                val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                for (c in commits) {
                    val obj = JSONObject()
                    obj.put("id", c.shortId)
                    obj.put("fullId", c.id)
                    obj.put("message", c.message)
                    obj.put("author", c.authorName)
                    obj.put("date", fmt.format(c.date))
                    arr.put(obj)
                }
                JSONObject().apply {
                    put("status", "ok")
                    put("commits", arr)
                }.toString()
            },
            onFailure = { """{"status":"error","msg":"${it.message}"}""" }
        )
    }

    @JvmStatic
    fun branches(repoPath: String): String = runBlocking(Dispatchers.IO) {
        val gm = managers[repoPath]
        if (gm == null) {
            val ok = ensureOpened(repoPath)
            if (!ok) return@runBlocking """{"status":"error","msg":"仓库未打开"}"""
        }
        val g = managers[repoPath]!!
        g.getBranches().fold(
            onSuccess = { branches ->
                val arr = JSONArray()
                for (b in branches) {
                    val obj = JSONObject()
                    obj.put("name", b.name)
                    obj.put("current", b.isCurrent)
                    arr.put(obj)
                }
                JSONObject().apply {
                    put("status", "ok")
                    put("branches", arr)
                }.toString()
            },
            onFailure = { """{"status":"error","msg":"${it.message}"}""" }
        )
    }

    @JvmStatic
    fun close(repoPath: String): String {
        managers.remove(repoPath)?.close()
        return """{"status":"ok"}"""
    }

    private suspend fun ensureOpened(repoPath: String): Boolean {
        val gm = GitManager(repoPath)
        val r = gm.initOrOpen()
        if (r.isSuccess) {
            managers[repoPath] = gm
            return true
        }
        return false
    }
}
