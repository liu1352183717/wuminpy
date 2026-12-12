package com.wumin.codeeditor.worklist
// FileTreeAdapter.kt
import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.wumin.codeeditor.R
import com.wumin.git.FileStatus
import com.wumin.git.StatusType
import java.io.File

// FileTreeAdapter.kt
class FileTreeAdapter(
    private val onFileClick: (FileTreeNode) -> Unit
) : RecyclerView.Adapter<FileTreeAdapter.ViewHolder>() {

    private var rootNodes: List<FileTreeNode> = emptyList()
    private var gitStatusMap: Map<String, FileStatus> = emptyMap()
    private var flatList: List<FileTreeNode> = emptyList()

    fun setRootNodes(nodes: List<FileTreeNode>) {
        this.rootNodes = nodes
        rebuildFlatList()
        notifyDataSetChanged()
    }

    fun updateGitStatus(statusMap: Map<String, FileStatus>) {
        this.gitStatusMap = statusMap
        notifyDataSetChanged()
    }

    private fun rebuildFlatList() {
        val list = mutableListOf<FileTreeNode>()
        fun collect(nodes: List<FileTreeNode>) {
            for (node in nodes) {
                list.add(node)
                if (node.isDirectory && node.isExpanded) collect(node.children)
            }
        }
        collect(rootNodes)
        flatList = list
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.code_item_file_tree, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val node = flatList.getOrNull(position) ?: return
        holder.bind(node, gitStatusMap)
        holder.itemView.setOnClickListener {
            if (node.isDeleted) {
                onFileClick(node)
            } else if (node.isDirectory) {
                node.isExpanded = !node.isExpanded
                rebuildFlatList()
                notifyDataSetChanged()
            } else {
                onFileClick(node)
            }
        }
    }

    override fun getItemCount(): Int = flatList.size

    inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val ivIcon: ImageView = itemView.findViewById(R.id.ivFileIcon)
        private val ivExpand: ImageView = itemView.findViewById(R.id.ivExpand)
        private val ivGuides: IndentGuideView = itemView.findViewById(R.id.ivGuides)
        private val tvName: TextView = itemView.findViewById(R.id.tvFileName)
        private val tvStatus: TextView = itemView.findViewById(R.id.tvGitStatus)
        private val basePaddingStart = itemView.paddingStart
        private val basePaddingTop = itemView.paddingTop
        private val basePaddingEnd = itemView.paddingEnd
        private val basePaddingBottom = itemView.paddingBottom
        // 缩进必须按 dp 换算。原来写的是 `getDepth(node) * 20`——20 是裸像素，
        // 在 440dpi 屏上每层只有 7.3dp，层级几乎读不出来；换到低密度屏又会变很宽。
        private val indentStepPx = itemView.resources.getDimensionPixelSize(R.dimen.code_tree_indent)
        private val normalTextColor = resolveThemeColor(
            com.google.android.material.R.attr.colorOnSurface,
            tvName.currentTextColor
        )
        private val mutedTextColor = resolveThemeColor(
            com.google.android.material.R.attr.colorOnSurfaceVariant,
            tvName.currentTextColor
        )

        fun bind(node: FileTreeNode, gitStatusMap: Map<String, FileStatus>) {
            tvName.text = node.name.ifBlank { node.file?.name ?: node.relativePath }

            // 折叠箭头：文件夹给出明确的展开/折叠指示；
            // 文件用 INVISIBLE 而不是 GONE，否则同级的文件名会比文件夹名左移 20dp。
            if (node.isDirectory) {
                ivExpand.visibility = View.VISIBLE
                ivExpand.setImageResource(
                    if (node.isExpanded) R.drawable.code_ic_chevron_down
                    else R.drawable.code_ic_chevron_right
                )
            } else {
                ivExpand.visibility = View.INVISIBLE
            }

            // 根据是否删除设置样式
            if (node.isDeleted) {
                tvName.paintFlags =
                    tvName.paintFlags or android.graphics.Paint.STRIKE_THRU_TEXT_FLAG
                tvName.setTextColor(mutedTextColor)
                ivIcon.setImageResource(R.drawable.code_ic_tree_file_deleted)
                tvStatus.text = "已删除"
                tvStatus.visibility = View.VISIBLE
            } else {
                tvName.paintFlags =
                    tvName.paintFlags and android.graphics.Paint.STRIKE_THRU_TEXT_FLAG.inv()
                tvName.setTextColor(normalTextColor)
                val iconRes = if (node.isDirectory) {
                    if (node.isExpanded) R.drawable.code_ic_tree_folder_open else R.drawable.code_ic_tree_folder
                } else {
                    R.drawable.code_ic_tree_file
                }
                ivIcon.setImageResource(iconRes)
                // Git 状态显示
                val status = gitStatusMap[node.relativePath]
                tvStatus.text = when (status?.type) {
                    StatusType.MODIFIED -> "已修改"
                    StatusType.UNTRACKED -> "未跟踪"
                    StatusType.STAGED_ADDED -> "已添加"
                    StatusType.STAGED_MODIFIED -> "已修改(暂存)"
                    StatusType.STAGED_REMOVED -> "已删除(暂存)"
                    else -> ""
                }
                tvStatus.visibility = if (tvStatus.text.isNotEmpty()) View.VISIBLE else View.GONE
            }

            // 层级：缩进交给引导线视图承担（它本身占 depth×12dp 宽），
            // 行恢复基础内边距。之前用 padding 缩进只能给"偏移"，给不出连续的竖线。
            val depth = getDepth(node)
            ivGuides.layoutParams = ivGuides.layoutParams.also {
                it.width = depth * indentStepPx
            }
            ivGuides.setGuides(depth, indentStepPx)
            itemView.setPaddingRelative(
                basePaddingStart,
                basePaddingTop,
                basePaddingEnd,
                basePaddingBottom
            )
        }

        private fun getDepth(node: FileTreeNode): Int {
            var depth = 0
            var parent = node.parent
            while (parent != null) {
                depth++
                parent = parent.parent
            }
            return depth
        }

        private fun resolveThemeColor(attr: Int, fallback: Int): Int {
            val typedValue = android.util.TypedValue()
            if (!itemView.context.theme.resolveAttribute(attr, typedValue, true)) {
                return fallback
            }
            return if (typedValue.resourceId != 0) {
                ContextCompat.getColor(itemView.context, typedValue.resourceId)
            } else {
                typedValue.data
            }
        }
    }
}
