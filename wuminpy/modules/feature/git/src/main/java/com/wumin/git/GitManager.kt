package com.wumin.git

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.eclipse.jgit.api.CheckoutCommand
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.api.errors.GitAPIException
import org.eclipse.jgit.diff.DiffEntry
import org.eclipse.jgit.lib.Repository
import org.eclipse.jgit.revwalk.RevCommit
import org.eclipse.jgit.storage.file.FileRepositoryBuilder
import org.eclipse.jgit.treewalk.CanonicalTreeParser
import java.io.File
import java.util.Date

/**
 * Git 操作管理器，所有操作均需在协程中调用（自动切换到 IO 线程）
 * @param repoPath Git 仓库根目录的绝对路径
 */
class GitManager(private val repoPath: String) {

    private lateinit var repository: Repository
    private lateinit var git: Git
    private var isOpen = false

    // 在 GitManager 中
    fun checkout(): CheckoutCommand = git.checkout()

    /**
     * 初始化或打开仓库（如果 .git 已存在则打开，否则 init）
     */
    suspend fun initOrOpen(): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val repoDir = File(repoPath)
            val gitDir = File(repoDir, ".git")
            if (gitDir.exists()) {
                // 打开已有仓库
                val builder = FileRepositoryBuilder()
                repository = builder.setGitDir(gitDir).readEnvironment().findGitDir().build()
            } else {
                // 初始化新仓库
                git = Git.init().setDirectory(repoDir).call()
                repository = git.repository
            }
            if (!::git.isInitialized) git = Git(repository)
            isOpen = true
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * 添加文件到暂存区
     * @param pattern 文件模式，可以是具体文件路径或 "."（全部）
     */
    suspend fun add(pattern: String = "."): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            ensureOpen()
            git.add().addFilepattern(pattern).call()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * 提交暂存区的修改
     * @param message 提交信息
     */
    suspend fun commit(message: String): Result<RevCommit> = withContext(Dispatchers.IO) {
        try {
            ensureOpen()
            val revCommit = git.commit().setMessage(message).call()
            Result.success(revCommit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * 获取仓库状态（文件变更状态）
     */
    suspend fun getStatus(): Result<Map<String, FileStatus>> = withContext(Dispatchers.IO) {
        try {
            ensureOpen()
            val status = git.status().call()
            val map = mutableMapOf<String, FileStatus>()

            // 已修改但未暂存
            status.modified.forEach { path ->
                map[path] = FileStatus(path, StatusType.MODIFIED)
            }
            // 新增未跟踪
            status.untracked.forEach { path ->
                map[path] = FileStatus(path, StatusType.UNTRACKED)
            }
            // 已暂存（新增）
            status.added.forEach { path ->
                map[path] = FileStatus(path, StatusType.STAGED_ADDED)
            }
            // 已暂存（修改）
            status.changed.forEach { path ->
                map[path] = FileStatus(path, StatusType.STAGED_MODIFIED)
            }
            // 已暂存（删除）
            status.removed.forEach { path ->
                map[path] = FileStatus(path, StatusType.STAGED_REMOVED)
            }
            // 工作区已删除但未暂存
            status.missing.forEach { path ->
                map[path] = FileStatus(path, StatusType.MISSING)
            }
            Result.success(map)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * 获取提交历史
     * @param maxCount 最大条数
     */
    suspend fun getCommitHistory(maxCount: Int = 50): Result<List<CommitInfo>> =
        withContext(Dispatchers.IO) {
            try {
                ensureOpen()
                val commits = mutableListOf<CommitInfo>()
                val log = git.log().setMaxCount(maxCount).call()
                for (revCommit in log) {
                    commits.add(
                        CommitInfo(
                            id = revCommit.name,
                            shortId = revCommit.name.substring(0, 7),
                            message = revCommit.fullMessage.trim(),
                            authorName = revCommit.authorIdent.name,
                            authorEmail = revCommit.authorIdent.emailAddress,
                            date = Date(revCommit.commitTime * 1000L)
                        )
                    )
                }
                Result.success(commits)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    /**
     * 获取分支列表
     */
    suspend fun getBranches(): Result<List<BranchInfo>> = withContext(Dispatchers.IO) {
        try {
            ensureOpen()
            val currentBranch = repository.branch
            val branches = git.branchList().call().map { ref ->
                val name = ref.name.substringAfter("refs/heads/")
                BranchInfo(name, name == currentBranch)
            }
            Result.success(branches)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * 切换分支
     * @param branchName 分支名
     */
    suspend fun checkoutBranch(branchName: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            ensureOpen()
            git.checkout().setName(branchName).call()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * 创建新分支（基于当前 HEAD）
     * @param branchName 新分支名
     */
    suspend fun createBranch(branchName: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            ensureOpen()
            // 检查是否有提交
            val hasCommits = git.log().setMaxCount(1).call().iterator().hasNext()
            if (!hasCommits) {
                // 创建一个空提交
                git.commit().setMessage("Initial commit").setAllowEmpty(true).call()
            }
            git.branchCreate().setName(branchName).call()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * 删除分支
     * @param branchName 要删除的分支名
     */
    suspend fun deleteBranch(branchName: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            ensureOpen()
            git.branchDelete().setBranchNames(branchName).call()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * 设置仓库级用户信息（覆盖全局配置）
     */
    suspend fun setUserInfo(name: String, email: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                ensureOpen()
                val config = repository.config
                config.setString("user", null, "name", name)
                config.setString("user", null, "email", email)
                config.save()
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    /**
     * 获取仓库级用户信息
     */
    suspend fun getUserConfig(): Result<Pair<String?, String?>> = withContext(Dispatchers.IO) {
        try {
            ensureOpen()
            val config = repository.config
            val name = config.getString("user", null, "name")
            val email = config.getString("user", null, "email")
            Result.success(Pair(name, email))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * 获取文件或全部未暂存变更的 unified diff
     * @param filePath 为 null 时返回全部文件的 diff，否则只返回指定文件
     */
    suspend fun getDiff(filePath: String? = null): Result<String> = withContext(Dispatchers.IO) {
        try {
            ensureOpen()
            val out = java.io.ByteArrayOutputStream()
            val cmd = git.diff()
            if (!filePath.isNullOrEmpty()) {
                cmd.setPathFilter(org.eclipse.jgit.treewalk.filter.PathFilter.create(filePath))
            }
            cmd.setOutputStream(out).call()
            Result.success(out.toString("UTF-8"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // GitManager.kt
    suspend fun restoreFile(relativePath: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            ensureOpen()
            git.checkout().addPath(relativePath).call()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * 关闭仓库释放资源
     */
    fun close() {
        if (::repository.isInitialized) repository.close()
        if (::git.isInitialized) git.close()
        isOpen = false
    }

    private fun ensureOpen() {
        if (!isOpen) throw IllegalStateException("Git repository not opened. Call initOrOpen() first.")
    }


//    // GitManager.kt
//    suspend fun getCommitDetail(commitId: String): Result<CommitDetail> = withContext(Dispatchers.IO) {
//        try {
//            ensureOpen()
//            val objId = repository.resolve(commitId)
//            if (objId == null) {
//                return@withContext Result.failure(Exception("无效的 commit ID: $commitId"))
//            }
//            val commit = repository.parseCommit(objId)
//            val parentCommit = commit.parents.firstOrNull()
//
//            // 创建 TreeParser
//            val newTreeParser = CanonicalTreeParser()
//            val reader = repository.newObjectReader()
//            newTreeParser.reset(reader, commit.tree)
//
//            val oldTreeParser = if (parentCommit != null) {
//                CanonicalTreeParser().also {
//                    it.reset(reader, parentCommit.tree)
//                }
//            } else {
//                null // 初始提交，没有父提交
//            }
//
//            val diffEntries = if (oldTreeParser != null) {
//                git.diff()
//                    .setOldTree(oldTreeParser)
//                    .setNewTree(newTreeParser)
//                    .call()
//            } else {
//                // 初始提交，所有文件都是新增
//                git.diff()
//                    .setNewTree(newTreeParser)
//                    .call()
//            }
//
//            val changes = diffEntries.map { entry ->
//                FileChange(
//                    path = entry.newPath.ifEmpty { entry.oldPath },
//                    changeType = entry.changeType.name,
//                    oldPath = entry.oldPath,
//                    newPath = entry.newPath
//                )
//            }
//
//            Result.success(CommitDetail(
//                id = commit.name,
//                fullMessage = commit.fullMessage,
//                authorName = commit.authorIdent.name,
//                authorEmail = commit.authorIdent.emailAddress,
//                date = Date(commit.commitTime * 1000L),
//                changes = changes
//            ))
//        } catch (e: Exception) {
//            Result.failure(e)
//        }
//    }

    // GitManager.kt
    suspend fun getCommitDetail(commitId: String): Result<CommitDetail> =
        withContext(Dispatchers.IO) {
            try {
                ensureOpen()
                val objId = repository.resolve(commitId)
                if (objId == null) {
                    return@withContext Result.failure(Exception("无效的 commit ID: $commitId"))
                }
                val commit = repository.parseCommit(objId)
                val parentCommit = commit.parents.firstOrNull()

                val reader = repository.newObjectReader()

                // 获取新树的迭代器
                val newTreeParser = CanonicalTreeParser().apply {
                    try {
                        reset(reader, commit.tree)
                    } catch (e: Exception) {
                        throw Exception("无法解析新树: ${e.message}")
                    }
                }

                // 获取旧树的迭代器（如果有父提交）
                val oldTreeParser = if (parentCommit != null) {
                    try {
                        CanonicalTreeParser().apply {
                            reset(reader, parentCommit.tree)
                        }
                    } catch (e: Exception) {
                        null // 父树解析失败，视为无旧树
                    }
                } else {
                    null
                }

                val diffEntries = try {
                    if (oldTreeParser != null) {
                        git.diff()
                            .setOldTree(oldTreeParser)
                            .setNewTree(newTreeParser)
                            .call()
                    } else {
                        // 初始提交，所有文件都是新增
                        git.diff()
                            .setNewTree(newTreeParser)
                            .call()
                    }
                } catch (e: Exception) {
                    // diff 失败时返回空列表，至少不崩溃
                    emptyList()
                }

                val changes = diffEntries.map { entry ->
                    val displayPath = when (entry.changeType) {
                        DiffEntry.ChangeType.DELETE -> entry.oldPath          // 删除的文件显示原路径
                        DiffEntry.ChangeType.ADD -> entry.newPath             // 新增的文件显示新路径
                        DiffEntry.ChangeType.RENAME -> "${entry.oldPath} -> ${entry.newPath}" // 重命名特殊处理
                        else -> entry.newPath.ifEmpty { entry.oldPath }       // 修改等情况
                    }
                    FileChange(
                        path = displayPath,
                        changeType = entry.changeType.name,
                        oldPath = entry.oldPath,
                        newPath = entry.newPath
                    )
                }

                Result.success(
                    CommitDetail(
                        id = commit.name,
                        fullMessage = commit.fullMessage,
                        authorName = commit.authorIdent.name,
                        authorEmail = commit.authorIdent.emailAddress,
                        date = Date(commit.commitTime * 1000L),
                        changes = changes
                    )
                )
            } catch (e: Exception) {
                Log.e("GitManager", "获取提交详情失败", e)
                Result.failure(e)
            }
        }

    data class CommitDetail(
        val id: String,
        val fullMessage: String,
        val authorName: String,
        val authorEmail: String,
        val date: Date,
        val changes: List<FileChange>
    )

    data class FileChange(
        val path: String,
        val changeType: String, // ADD, MODIFY, DELETE, RENAME 等
        val oldPath: String,
        val newPath: String
    )
}


/**
 * 文件状态类型
 */
enum class StatusType {
    MODIFIED,          // 已修改未暂存
    UNTRACKED,         // 未跟踪
    STAGED_ADDED,      // 已暂存（新增）
    STAGED_MODIFIED,   // 已暂存（修改）
    STAGED_REMOVED,    // 已暂存（删除）
    MISSING            // 工作区已删除
}

data class FileStatus(
    val path: String,
    val type: StatusType
)

data class CommitInfo(
    val id: String,
    val shortId: String,
    val message: String,
    val authorName: String,
    val authorEmail: String,
    val date: Date
)

data class BranchInfo(
    val name: String,
    val isCurrent: Boolean
)