package com.wumin.codeeditor

import com.wumin.core.ui.BaseHostActivity
import android.os.Bundle
import com.wumin.logger.AppLog
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.wumin.codeeditor.git.FileChangeAdapter
import com.wumin.git.CommitInfo
import com.wumin.git.GitManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.*

class HistoryActivity : BaseHostActivity() {

    private lateinit var recyclerView: RecyclerView
    private lateinit var adapter: CommitAdapter
    private lateinit var gitManager: GitManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.code_activity_history)
        applyPageChrome()
        findViewById<TextView>(com.wumin.core.ui.R.id.tv_page_title).text = "提交历史"
        findViewById<TextView>(com.wumin.core.ui.R.id.tv_page_subtitle).text = "当前仓库的 Git 提交记录"
        findViewById<View>(com.wumin.core.ui.R.id.btn_page_back).setOnClickListener { finish() }

        val repoPath = intent.getStringExtra("repo_path") ?: run {
            Toast.makeText(this, "未提供仓库路径", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        gitManager = GitManager(repoPath)
        recyclerView = findViewById(R.id.rvCommits)
        recyclerView.layoutManager = LinearLayoutManager(this)
        adapter = CommitAdapter { commit ->
            showCommitDetail(commit)
        }
        recyclerView.adapter = adapter

        loadCommitHistory()
    }

    private fun loadCommitHistory() {
        lifecycleScope.launch {
            val initResult = gitManager.initOrOpen()
            if (initResult.isFailure) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        this@HistoryActivity,
                        "打开仓库失败: ${initResult.exceptionOrNull()?.message}",
                        Toast.LENGTH_SHORT
                    ).show()
                    finish()
                }
                return@launch
            }
            val historyResult = gitManager.getCommitHistory(maxCount = 100)
            if (historyResult.isSuccess) {
                val commits = historyResult.getOrNull() ?: emptyList()
                withContext(Dispatchers.Main) {
                    adapter.submitList(commits)
                    if (commits.isEmpty()) {
                        Toast.makeText(this@HistoryActivity, "暂无提交记录", Toast.LENGTH_SHORT)
                            .show()
                    }
                }
            } else {
                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        this@HistoryActivity,
                        "获取历史失败: ${historyResult.exceptionOrNull()?.message}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }
    private fun showCommitDetail(commit: CommitInfo) {
        lifecycleScope.launch {
            val detailResult = gitManager.getCommitDetail(commit.id)
            if (detailResult.isFailure) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@HistoryActivity, "获取详情失败: ${detailResult.exceptionOrNull()?.message}", Toast.LENGTH_SHORT).show()
                }
                return@launch
            }
            val detail = detailResult.getOrNull()!!
            withContext(Dispatchers.Main) {
                val view = layoutInflater.inflate(R.layout.code_dialog_commit_detail, null)
                val tvMessage = view.findViewById<TextView>(R.id.tvFullMessage)
                val rvChanges = view.findViewById<RecyclerView>(R.id.rvChanges)
                tvMessage.text = detail.fullMessage
                rvChanges.layoutManager = LinearLayoutManager(this@HistoryActivity)
                rvChanges.adapter = FileChangeAdapter(detail.changes)

                AlertDialog.Builder(this@HistoryActivity)
                    .setTitle("提交详情 - ${commit.shortId}")
                    .setView(view)
                    .setPositiveButton("关闭", null)
                    .show()
            }
        }
    }
    override fun onDestroy() {
        super.onDestroy()
        gitManager.close()
    }

    // 内部适配器类
    inner class CommitAdapter(private val onItemClick: (CommitInfo) -> Unit) :
        RecyclerView.Adapter<CommitAdapter.ViewHolder>() {

        private var commits: List<CommitInfo> = emptyList()
        private val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())

        fun submitList(list: List<CommitInfo>) {
            commits = list
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.code_item_commit, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val commit = commits[position]
            holder.bind(commit, dateFormat)
            holder.itemView.setOnClickListener { onItemClick(commit) }
        }

        override fun getItemCount() = commits.size

        inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
            private val tvShortId = itemView.findViewById<TextView>(R.id.tvCommitShortId)
            private val tvMessage = itemView.findViewById<TextView>(R.id.tvCommitMessage)
            private val tvAuthor = itemView.findViewById<TextView>(R.id.tvAuthor)
            private val tvDate = itemView.findViewById<TextView>(R.id.tvDate)

            fun bind(commit: CommitInfo, dateFormat: SimpleDateFormat) {
                tvShortId.text = commit.shortId
                tvMessage.text = commit.message
                tvAuthor.text = "${commit.authorName} <${commit.authorEmail}>"
                tvDate.text = dateFormat.format(commit.date)
            }
        }
    }
}
