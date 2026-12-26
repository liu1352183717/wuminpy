// VariablePanel.kt — displays local variables during debug pause
package com.wumin.codeeditor.debug

import com.wumin.core.debug.Variable

import android.content.Context
import android.graphics.Typeface
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat

class VariablePanel @JvmOverloads constructor(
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

    fun updateVariables(variables: List<Variable>) {
        container.removeAllViews()
        if (variables.isEmpty()) {
            container.addView(emptyText("没有局部变量"))
            return
        }
        for (v in variables) {
            container.addView(variableRow(v))
        }
    }

    private fun variableRow(v: Variable): LinearLayout {
        // Scope header row
        if (v.name.startsWith("──") && v.value.isEmpty()) {
            return LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(6), 0, dp(2))
                addView(TextView(context).apply {
                    text = v.name
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(getColor(android.R.attr.textColorSecondary))
                    setPadding(dp(4), 0, 0, 0)
                })
            }
        }

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), dp(2), 0, dp(2))
        }

        val nameView = TextView(context).apply {
            text = v.name
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(getColor(android.R.attr.textColorPrimary))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.35f)
        }

        val valueView = TextView(context).apply {
            text = v.value
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(getColor(android.R.attr.textColorSecondary))
            setSingleLine(false)
            maxLines = 3
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.65f)
        }

        row.addView(nameView)
        row.addView(valueView)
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
