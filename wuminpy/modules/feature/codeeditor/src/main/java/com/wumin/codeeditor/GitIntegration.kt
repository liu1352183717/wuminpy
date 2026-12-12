// GitIntegration.kt
package com.wumin.codeeditor

import android.app.AlertDialog
import android.content.Context
import com.wumin.logger.AppLog
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import com.wumin.git.GitManager
import com.wumin.git.StatusType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class GitIntegration(
    private val context: EditorActivity,
    private val repoRoot: String
) {
    private val gitManager = GitManager(repoRoot)

    suspend fun init(): Result<Unit> = gitManager.initOrOpen()

    fun setupUI() {
        // 刷新状态显示
        refreshStatus()

        // 按钮监听
        context.findViewById<Button>(R.id.btnGitCommit)?.setOnClickListener { showCommitDialog() }
        context.findViewById<Button>(R.id.btnGitDiff)?.setOnClickListener { showDiffDialog() }
        context.findViewById<Button>(R.id.btnGitHistory)?.setOnClickListener { showHistory() }
        context.findViewById<Button>(R.id.btnGitBranch)?.setOnClickListener { showBranchDialog() }
        context.findViewById<Button>(R.id.btnGitConfig)?.setOnClickListener { showConfigDialog() }
    }

    suspend fun getFileStatusMap(): Map<String, com.wumin.git.FileStatus> {
        return gitManager.getStatus().getOrNull() ?: emptyMap()
    }

    suspend fun restoreFile(relativePath: String): Boolean = withContext(Dispatchers.IO) {
        try {
            gitManager.restoreFile(relativePath)
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    fun refreshStatus() {
        context.lifecycleScope.launch {
            val branchesResult = gitManager.getBranches()
            val currentBranch = branchesResult.getOrNull()?.find { it.isCurrent }?.name ?: "未知"
            val statusResult = gitManager.getStatus()
            val statusMap = statusResult.getOrNull() ?: emptyMap()

//            val statusMap = statusResult.getOrNull() ?: emptyMap()
            statusMap.forEach { (path, fileStatus) ->
                AppLog.d("GitStatus", "$path -> ${fileStatus.type}")
            }

            // 只统计非 UNTRACKED 的变更
            val uncommittedCount = statusMap.count { it.value.type != StatusType.UNTRACKED }
            val untrackedCount = statusMap.count { it.value.type == StatusType.UNTRACKED }

            withContext(Dispatchers.Main) {
                context.findViewById<TextView>(R.id.tvCurrentBranch)?.text = "分支: $currentBranch"
                val text = if (untrackedCount > 0) {
                    "$uncommittedCount 未提交 (+$untrackedCount 未跟踪)"
                } else {
                    "$uncommittedCount 未提交"
                }
                context.findViewById<TextView>(R.id.tvUncommittedCount)?.text = text
            }
        }
    }

    private fun showCommitDialog() {
        val input = EditText(context).apply {
            hint = "提交信息"
            setSingleLine()
        }
        AlertDialog.Builder(context)
            .setTitle("提交变更")
            .setView(input)
            .setPositiveButton("提交") { _, _ ->
                val message = input.text.toString().trim()
                if (message.isEmpty()) {
                    Toast.makeText(context, "提交信息不能为空", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                context.lifecycleScope.launch {
                    val addResult = gitManager.add(".")
                    if (addResult.isFailure) {
                        Toast.makeText(
                            context,
                            "添加文件失败: ${addResult.exceptionOrNull()?.message}",
                            Toast.LENGTH_SHORT
                        ).show()
                        return@launch
                    }
                    val commitResult = gitManager.commit(message)
                    if (commitResult.isSuccess) {
                        Toast.makeText(context, "提交成功", Toast.LENGTH_SHORT).show()
                        refreshStatus()
                        (context as? EditorActivity)?.refreshFileTree()
                    } else {
                        Toast.makeText(
                            context,
                            "提交失败: ${commitResult.exceptionOrNull()?.message}",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showHistory() {
        val intent = android.content.Intent(context, HistoryActivity::class.java).apply {
            putExtra("repo_path", repoRoot)
        }
        context.startActivity(intent)
    }

    private fun showBranchDialog() {
        context.lifecycleScope.launch {
            val branchesResult = gitManager.getBranches()
            if (branchesResult.isFailure) {
                Toast.makeText(context, "获取分支失败", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val branches = branchesResult.getOrNull()!!
            val items =
                branches.map { "${if (it.isCurrent) "✓ " else "  "}${it.name}" }.toTypedArray()
            AlertDialog.Builder(context)
                .setTitle("分支管理")
                .setItems(items) { _, which ->
                    val selectedBranch = branches[which]
                    if (selectedBranch.isCurrent) {
                        Toast.makeText(context, "已经是当前分支", Toast.LENGTH_SHORT).show()
                        return@setItems
                    }
                    context.lifecycleScope.launch {
                        val result = gitManager.checkoutBranch(selectedBranch.name)
                        if (result.isSuccess) {
                            Toast.makeText(
                                context,
                                "已切换到 ${selectedBranch.name}",
                                Toast.LENGTH_SHORT
                            ).show()
                            if (result.isSuccess) {
                                Toast.makeText(
                                    context,
                                    "已切换到 ${selectedBranch.name}",
                                    Toast.LENGTH_SHORT
                                ).show()
                                refreshStatus()
                                (context as? EditorActivity)?.refreshFileTree()
                            }
                        } else {
                            Toast.makeText(
                                context,
                                "切换失败: ${result.exceptionOrNull()?.message}",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
                .setNeutralButton("新建分支") { _, _ -> showCreateBranchDialog() }
                .setNegativeButton("关闭", null)
                .show()
        }
    }

    private fun showCreateBranchDialog() {
        val input = EditText(context).apply { hint = "新分支名" }
        AlertDialog.Builder(context)
            .setTitle("新建分支")
            .setView(input)
            .setPositiveButton("创建") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isEmpty()) return@setPositiveButton
                context.lifecycleScope.launch {
                    val result = gitManager.createBranch(name)
                    if (result.isSuccess) {
                        Toast.makeText(context, "分支 $name 创建成功", Toast.LENGTH_SHORT).show()
                        refreshStatus()
                    } else {
                        AppLog.e(
                            "showCreateBranchDialog",
                            "创建失败: ${result.exceptionOrNull()?.message}"
                        )
                        Toast.makeText(
                            context,
                            "创建失败: ${result.exceptionOrNull()?.message}",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showConfigDialog() {
        context.lifecycleScope.launch {
            val configResult = gitManager.getUserConfig()
            val (currentName, currentEmail) = configResult.getOrNull() ?: Pair(null, null)
            val nameInput = EditText(context).apply {
                setText(currentName ?: "")
                hint = "用户名"
            }
            val emailInput = EditText(context).apply {
                setText(currentEmail ?: "")
                hint = "邮箱"
                inputType = android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            }
            val container = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(nameInput)
                addView(emailInput)
            }
            AlertDialog.Builder(context)
                .setTitle("Git 配置")
                .setView(container)
                .setPositiveButton("保存") { _, _ ->
                    val name = nameInput.text.toString().trim()
                    val email = emailInput.text.toString().trim()
                    if (name.isEmpty() || email.isEmpty()) {
                        Toast.makeText(context, "用户名和邮箱不能为空", Toast.LENGTH_SHORT).show()
                        return@setPositiveButton
                    }
                    context.lifecycleScope.launch {
                        val result = gitManager.setUserInfo(name, email)
                        if (result.isSuccess) {
                            Toast.makeText(context, "配置已保存", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(
                                context,
                                "保存失败: ${result.exceptionOrNull()?.message}",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
                .setNegativeButton("取消", null)
                .show()
        }
    }

    fun showDiffDialog(filePath: String? = null) {
        context.lifecycleScope.launch(Dispatchers.IO) {
            val diffResult = gitManager.getDiff(filePath)
            if (diffResult.isFailure) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        context,
                        "获取 diff 失败: ${diffResult.exceptionOrNull()?.message}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                return@launch
            }
            val diffText = diffResult.getOrNull() ?: ""
            // 截断过大的 diff 文本，避免 TextView 渲染卡死
            val displayText = when {
                diffText.isBlank() -> "没有未暂存的变更"
                diffText.length > 50000 -> diffText.take(50000) + "\n\n... (diff 过长，已截断)"
                else -> diffText
            }
            withContext(Dispatchers.Main) {
                val view = context.layoutInflater.inflate(R.layout.code_dialog_diff, null)
                val tvDiff = view.findViewById<TextView>(R.id.tvDiffContent)
                tvDiff.text = displayText

                val title = if (filePath != null) "差异 - $filePath" else "工作区差异"
                val dialog = AlertDialog.Builder(context)
                    .setTitle(title)
                    .setView(view)
                    .setPositiveButton("关闭", null)
                    .create()
                dialog.show()
                // Resize to 90% of screen
                dialog.window?.let { win ->
                    val dm = context.resources.displayMetrics
                    win.setLayout((dm.widthPixels * 0.92).toInt(), (dm.heightPixels * 0.85).toInt())
                }
            }
        }
    }

    fun close() {
        gitManager.close()
    }
}