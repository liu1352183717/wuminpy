package com.wumin.codeeditor.git

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.wumin.codeeditor.R
import com.wumin.git.GitManager

class FileChangeAdapter(private val changes: List<GitManager.FileChange>) :
    RecyclerView.Adapter<FileChangeAdapter.ViewHolder>() {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.code_item_file_change, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val change = changes[position]
        holder.tvPath.text = change.path
        holder.tvType.text = when (change.changeType) {
            "ADD" -> "新增"
            "MODIFY" -> "修改"
            "DELETE" -> "删除"
            "RENAME" -> "重命名"
            else -> change.changeType
        }
    }

    override fun getItemCount() = changes.size

    class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val tvPath: TextView = itemView.findViewById(R.id.tvFilePath)
        val tvType: TextView = itemView.findViewById(R.id.tvChangeType)
    }
}