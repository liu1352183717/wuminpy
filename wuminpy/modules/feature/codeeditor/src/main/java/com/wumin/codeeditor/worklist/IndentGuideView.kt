package com.wumin.codeeditor.worklist

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import com.wumin.codeeditor.R

/**
 * 文件树的层级引导线。
 *
 * 只靠缩进表达层级在小屏上很难读：缩进 12dp 时，深一层和浅一层看起来都像"稍微偏右"。
 * 这里给每一层祖先画一条 1dp 竖线，让父子关系有连续的视觉连接。
 *
 * 宽度由调用方设为 `depth × indentStep`（见 [FileTreeAdapter]），
 * 竖线画在每一层槽位的中线上。
 */
class IndentGuideView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var depth = 0
    private var stepPx = 0

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ContextCompat.getColor(context, R.color.code_tree_guide)
    }

    /** 1dp 线宽（px） */
    private val lineWidth = resources.displayMetrics.density

    fun setGuides(depth: Int, stepPx: Int) {
        if (this.depth == depth && this.stepPx == stepPx) return
        this.depth = depth
        this.stepPx = stepPx
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (depth <= 0 || stepPx <= 0) return
        val h = height.toFloat()
        val halfStep = stepPx / 2f
        // 每一层祖先一条竖线，连出父子关系
        for (level in 1..depth) {
            val cx = level * stepPx - halfStep
            canvas.drawRect(cx - lineWidth / 2f, 0f, cx + lineWidth / 2f, h, paint)
        }
        // 再给本行补一段横线，从最后一条竖线接到缩进区右缘，
        // 形成 ├─ 那种连接感——只有竖线时，最内层那一行像是"飘"在右边。
        val cx = depth * stepPx - halfStep
        val cy = h / 2f
        canvas.drawRect(cx, cy - lineWidth / 2f, width.toFloat(), cy + lineWidth / 2f, paint)
    }
}
