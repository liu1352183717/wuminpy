// StackPanel.kt — displays call stack during debug pause
package com.wumin.codeeditor.debug

import com.wumin.core.debug.StackFrame

import android.content.Context
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class StackPanel @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : ScrollView(context, attrs, defStyleAttr) {

    private val container = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(8), dp(4), dp(8), dp(4))
    }

    init {
        addView(container)
    }

    fun updateStack(frames: List<StackFrame>) {
        container.removeAllViews()
        if (frames.isEmpty()) {
            container.addView(emptyText("没有调用栈"))
            return
        }
        for ((i, f) in frames.withIndex()) {
            container.addView(frameRow(i, f))
        }
    }

    private fun frameRow(index: Int, frame: StackFrame): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(3), dp(4), dp(3))
            // separator
            if (index > 0) {
                val sep = android.view.View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(1)
                    )
                    setBackgroundColor(getColor(android.R.attr.divider) and 0xffffff or 0x20000000.toInt())
                }
                addView(sep)
            }
        }

        val nameView = TextView(context).apply {
            text = frame.name
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(getColor(android.R.attr.textColorPrimary))
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }

        val locView = TextView(context).apply {
            val src = frame.sourcePath
            val fileName = src?.substringAfterLast('/') ?: src ?: "<unknown>"
            text = "$fileName : ${frame.line}"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setTextColor(getColor(android.R.attr.textColorSecondary))
        }

        row.addView(nameView)
        row.addView(locView)
        return row
    }

    private fun emptyText(msg: String): TextView {
        return TextView(context).apply {
            text = msg
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(getColor(android.R.attr.textColorSecondary))
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, dp(16))
        }
    }

    private fun getColor(attr: Int): Int {
        val ta = context.theme.obtainStyledAttributes(intArrayOf(attr))
        val color = ta.getColor(0, 0)
        ta.recycle()
        return color
    }

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).toInt()
}
