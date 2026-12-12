package com.wumin.codeeditor

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.RecyclerView

class PackageAdapter(
    private val allPackages: List<PackageInfo>,
    filterText: String = ""
) : RecyclerView.Adapter<PackageAdapter.ViewHolder>() {

    private val filteredPackages: List<PackageInfo> = if (filterText.isBlank()) {
        allPackages
    } else {
        val query = filterText.lowercase().trim()
        allPackages.filter {
            it.name.lowercase().contains(query) ||
            it.description.lowercase().contains(query)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.code_item_package, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val pkg = filteredPackages[position]
        holder.bind(pkg)
        holder.itemView.setOnClickListener {
            val ctx = holder.itemView.context
            val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("package_install", pkg.copyText))
            Toast.makeText(ctx, "已复制: ${pkg.copyText}", Toast.LENGTH_SHORT).show()
        }
    }

    override fun getItemCount(): Int = filteredPackages.size

    inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvName: TextView = itemView.findViewById(R.id.tvPackageName)
        private val tvDesc: TextView = itemView.findViewById(R.id.tvPackageDesc)

        fun bind(pkg: PackageInfo) {
            tvName.text = pkg.name
            tvDesc.text = pkg.description
        }
    }
}
