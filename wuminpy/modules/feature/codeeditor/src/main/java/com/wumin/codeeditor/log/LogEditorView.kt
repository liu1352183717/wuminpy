package com.wumin.codeeditor.log

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import com.wumin.codeeditor.R
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.text.LineBreaker
import android.text.Layout
import android.text.Spannable
import android.text.SpannableString
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan.LeadingMarginSpan2
import android.util.AttributeSet
import com.wumin.logger.AppLog
import android.util.TypedValue
import android.view.ActionMode
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.OverScroller
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import androidx.core.content.withStyledAttributes
import com.wumin.logger.LogEntry
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale


@SuppressLint("ResourceType")
class LogEditorView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private var onScrollListener: ((Int) -> Unit)? = null

    fun setOnScrollListener(listener: (Int) -> Unit) {
        onScrollListener = listener
    }

    /** 空列表时居中显示的一行提示，默认「暂无日志」，崩溃日志页会换成别的文案。 */
    private var emptyText: String = "暂无日志"

    /**
     * 续行是否缩进到正文列（两列排版的「严格右列」）。
     * 日志行有 [时间] [来源] 前缀，续行缩进才对得齐；
     * 崩溃堆栈没有前缀概念，缩进只会把长栈挤成窄条，那些页面要关掉它。
     */
    private var hangingIndentEnabled: Boolean = true

    private val logs = mutableListOf<LogEntry>()
    private val layouts = mutableListOf<StaticLayout?>()
    private val heights = mutableListOf<Int>()
    private val prefixHeights = mutableListOf<Int>()
    private var validPrefix = 0

    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 30f
        // 系统等宽字体（Droid Sans Mono）字距偏松、中文回退成全角，看起来"一个字占两格"。
        // 改用工程自带的 JetBrainsMono：拉丁字符更紧凑、等宽更规整；
        // 中文没有字形会回退到系统字体，但正文主体是英文堆栈，整体观感明显改善。
        // 优先用窄等宽 Inconsolata（字身比 JetBrainsMono 窄约 15%），
        // 拿不到时退回 JetBrainsMono，再不行用系统等宽。
        typeface = logTypeface("Inconsolata.ttf")
            ?: logTypeface("JetBrainsMono-Regular.ttf")
            ?: Typeface.MONOSPACE
    }

    private fun logTypeface(name: String): Typeface? =
        runCatching { Typeface.createFromAsset(context.assets, "fonts/$name") }.getOrElse { failure ->
            if (failure !is RuntimeException) throw failure
            AppLog.w("LogEditorView", "无法加载日志字体 $name", failure)
            null
        }

    private val selectPaint = Paint().apply { color = context.getColor(R.color.code_log_selection) }

    // 视觉增强 Paint
    private val separatorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.code_log_separator)
        strokeWidth = 1f
    }
    private val emptyTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 36f
        color = context.getColor(R.color.code_log_empty)
        textAlign = Paint.Align.CENTER
    }

    private val scroller = OverScroller(context)
    private val gesture = GestureDetector(context, GestureListener())

    private var isSelecting = false
    private var selAnchor: Position? = null
    private var selHead: Position? = null
    private var actionMode: ActionMode? = null

    private var handleLeft: Drawable? = null
    private var handleRight: Drawable? = null
    private val handleWidth: Int
    private val handleHeight: Int
    private var draggingHandle: Int = 0
    private val handleTouchSlop = 80f

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var lastY = 0
    private var isDragging = false
    private val autoScrollHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var autoScrollTimer: Runnable? = null
    private val edge = 100
    private val SCROLL_STEP = 25
    private var textWidth = 0

    private val normalColor = context.getColor(R.color.code_log_normal)
    private val errorColor = context.getColor(R.color.code_log_error)
    private val aiColor = context.getColor(R.color.code_log_ai)
    private val scriptColor = context.getColor(R.color.code_log_script)
    private val pluginColor = context.getColor(R.color.code_log_plugin)
    private val nativeColor = context.getColor(R.color.code_log_native)
    private val systemColor = context.getColor(R.color.code_log_system)
    private val timestampColor = context.getColor(R.color.code_log_timestamp)

    private data class Position(var line: Int, var offset: Int)
    val logCount: Int get() = logs.size
    init {
        overScrollMode = OVER_SCROLL_NEVER
        val attrsArray = intArrayOf(
            android.R.attr.textSelectHandleLeft, android.R.attr.textSelectHandleRight
        )
        context.withStyledAttributes(null, attrsArray) {
            handleLeft = getDrawable(0)
            handleRight = getDrawable(1)
        }
        AppLog.d("LogEditorView", "handleLeft = $handleLeft, handleRight = $handleRight")
        val density = context.resources.displayMetrics.density
        handleWidth = (28 * density).toInt()
        handleHeight = (24 * density).toInt()

        val fallback = context.getColor(R.color.code_log_surface)
        setBackgroundColor(themeColor(com.google.android.material.R.attr.colorSurface, fallback))
    }

    fun setTextSize(sizeSp: Float) {
        textPaint.textSize = sizeSp * resources.displayMetrics.scaledDensity
        validPrefix = 0
        for (i in layouts.indices) {
            layouts[i] = null
            heights[i] = 0
        }
        requestLayout()
        invalidate()
    }

    fun isSelecting(): Boolean = isSelecting

    /** 覆盖空列表提示文案（默认「暂无日志」） */
    fun setEmptyText(text: String?) {
        emptyText = text ?: "暂无日志"
        invalidate()
    }

    /** 关掉续行缩进：崩溃堆栈这类没有「[时间] [来源]」前缀的正文用它，换行才能贴左边 */
    fun setHangingIndentEnabled(enabled: Boolean) {
        if (hangingIndentEnabled == enabled) return
        hangingIndentEnabled = enabled
        validPrefix = 0
        for (i in layouts.indices) {
            layouts[i] = null
            heights[i] = 0
        }
        requestLayout()
        invalidate()
    }

    fun isAtBottom(): Boolean {
        val maxY = max(0, (prefixHeights.lastOrNull() ?: 0) - height)
        return scrollY >= maxY - 5
    }

    private fun themeColor(attr: Int, fallback: Int): Int {
        val value = TypedValue()
        if (!context.theme.resolveAttribute(attr, value, true)) {
            return fallback
        }
        return if (value.resourceId != 0) context.getColor(value.resourceId) else value.data
    }

    private val timestampFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private fun getSourceColor(source: com.wumin.logger.LogSource): Int {
        return when (source) {
            com.wumin.logger.LogSource.AI_AGENT -> aiColor
            com.wumin.logger.LogSource.SCRIPT -> scriptColor
            com.wumin.logger.LogSource.PLUGIN -> pluginColor
            com.wumin.logger.LogSource.NATIVE -> nativeColor
            else -> systemColor
        }
    }

    private fun buildDisplaySpannable(entry: LogEntry): SpannableString {
        val timestamp = timestampFormat.format(Date(entry.timestamp))
        // 标签补齐到固定显示宽度，正文才能从同一列开始（脚本/系统/AI 宽度不同会让每行参差）
        // 前缀越短越好：用来源短标签（脚本/系统/AI），文件名交给正文。
        // 文件名放进前缀会把正文列压窄一半，长堆栈要翻好几行。
        val sourceLabel = padTag(entry.source.displayName)
        val displayText = "[$timestamp] [$sourceLabel] ${entry.text}"
        val spannable = SpannableString(displayText)

        // 时间戳颜色
        val tsEnd = timestamp.length + 2  // "[timestamp]"
        spannable.setSpan(ForegroundColorSpan(timestampColor), 0, tsEnd, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)

        // 来源标签颜色
        val srcStart = tsEnd + 2  // " ["
        val srcEnd = srcStart + sourceLabel.length
        spannable.setSpan(ForegroundColorSpan(getSourceColor(entry.source)), srcStart, srcEnd, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)

        // 正文颜色
        val textColor = if (entry.isError) errorColor else normalColor
        val textStart = srcEnd + 2  // "] "
        spannable.setSpan(ForegroundColorSpan(textColor), textStart, displayText.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)

        // 续行缩进到正文列。前缀变短后（约 18 字符）正文仍有 ~630px，
        // 缩进才不会把长堆栈挤成窄条。用 span 实现，不改文本，选择/复制不受影响。
        // 严格两列：左列时间戳+标签，右列正文。续行一律对齐到正文列，
        // 不允许"跑回左边"——换字体后前缀只剩约 300px，右列还有 ~750px，够用。
        val restIndent = textPaint.measureText(displayText.substring(0, textStart)).toInt()
        if (restIndent > 0 && hangingIndentEnabled) {
            val hangingIndent = object : LeadingMarginSpan2 {
                override fun getLeadingMarginLineCount(): Int = 1
                override fun getLeadingMargin(firstLine: Boolean): Int = if (firstLine) 0 else restIndent
                override fun drawLeadingMargin(
                    c: Canvas?,
                    p: Paint?,
                    x: Int,
                    dir: Int,
                    top: Int,
                    baseline: Int,
                    bottom: Int,
                    text: CharSequence?,
                    start: Int,
                    end: Int,
                    first: Boolean,
                    layout: Layout?
                ) = Unit
            }
            spannable.setSpan(hangingIndent, 0, displayText.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }

        return spannable
    }

    /**
     * 把来源标签补齐到固定显示宽度（6 个半角位）。
     *
     * <p>日志是等宽字体，标签宽度不一致会让正文起点每行都不同；
     * 补空格后正文会形成一条整齐的左边缘。CJK 字符按 2 个半角位计。</p>
     */
    /**
     * 把来源标签归一成固定显示宽度（TAG_CELLS 个半角位），让正文从同一列开始。
     *
     * <p>等宽字体 + 前缀等宽 ⇒ 正文左边缘对齐成一条竖线。超长的截断补 `..`，
     * 不足的补空格；CJK 按 2 格计。</p>
     *
     * <p>为什么不拆三列分别绘制：整行只有一个 StaticLayout，文字选择/复制的
     * x→offset 映射建立在它上面，拆列会让选择错位、复制丢时间戳。</p>
     */
    private fun padTag(raw: String): String {
        var cells = 0
        val sb = StringBuilder()
        for (ch in raw) {
            val w = if (ch.code > WIDE_CHAR_THRESHOLD) 2 else 1
            if (cells + w > TAG_CELLS) break
            cells += w
            sb.append(ch)
        }
        if (sb.length < raw.length) {
            while (cells + 2 > TAG_CELLS && sb.isNotEmpty()) {
                val last = sb[sb.length - 1]
                sb.deleteCharAt(sb.length - 1)
                cells -= if (last.code > WIDE_CHAR_THRESHOLD) 2 else 1
            }
            sb.append("..")
            cells += 2
        }
        repeat((TAG_CELLS - cells).coerceAtLeast(0)) { sb.append(' ') }
        return sb.toString()
    }

    fun setLogEntries(list: List<LogEntry>) {
        logs.clear()
        logs.addAll(list)
        layouts.clear()
        heights.clear()
        prefixHeights.clear()
        validPrefix = 0

        logs.forEach { _ ->
            layouts.add(null)
            heights.add(0)
            prefixHeights.add(0)
        }

        clearSelection()
        invalidate()
    }

    /** Keep measured layouts for the overlap of two consecutive ring snapshots. */
    fun slideLogs(removed: Int, appended: List<LogEntry>) {
        if (removed > 0) {
            logs.subList(0, removed).clear()
            layouts.subList(0, removed).clear()
            heights.subList(0, removed).clear()
            prefixHeights.subList(0, removed).clear()
            validPrefix = 0
            invalidate()
        }
        appendLogs(appended)
    }

    fun appendLogs(newLogs: List<LogEntry>) {
        if (newLogs.isEmpty()) return

        logs.addAll(newLogs)
        repeat(newLogs.size) {
            layouts.add(null)
            heights.add(0)
            prefixHeights.add(prefixHeights.lastOrNull() ?: 0)
        }

        invalidate()
    }

    fun appendLog(entry: LogEntry) {
        logs.add(entry)
        layouts.add(null)
        heights.add(0)
        prefixHeights.add(if (prefixHeights.isNotEmpty()) prefixHeights.last() else 0)
        requestLayout()
        invalidate()
    }

    fun scrollToBottom() {
        if (logs.isEmpty()) return
        post {
            updatePrefixHeightsIfNeeded()
            val contentHeight = prefixHeights.lastOrNull() ?: 0
            val maxY = max(0, contentHeight - height)
            scrollTo(0, maxY)
            invalidate()
        }
    }

    private fun copySelected() {
        val s = selAnchor ?: return
        val e = selHead ?: return
        val (start, end) = if (isBefore(s, e)) Pair(s, e) else Pair(e, s)
        val builder = StringBuilder()
        for (line in start.line..end.line) {
            val entry = logs[line]
            val displayText = buildDisplaySpannable(entry).toString()
            when {
                line == start.line && line == end.line -> {
                    val sub = displayText.substring(start.offset, end.offset)
                    builder.append(sub)
                }
                line == start.line -> {
                    val sub = displayText.substring(start.offset)
                    builder.append(sub).append('\n')
                }
                line == end.line -> {
                    val sub = displayText.substring(0, end.offset)
                    builder.append(sub)
                }
                else -> {
                    builder.append(displayText).append('\n')
                }
            }
        }
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("logs", builder.toString()))
    }

    fun selectAll() {
        if (logs.isEmpty()) return
        selAnchor = Position(0, 0)
        val lastLine = logs.lastIndex
        val lastDisplayText = buildDisplaySpannable(logs[lastLine]).toString()
        selHead = Position(lastLine, lastDisplayText.length)
        isSelecting = true
        invalidate()
        showActionMode()
    }

    fun clearSelection() {
        isSelecting = false
        selAnchor = null
        selHead = null
        draggingHandle = 0
        actionMode?.finish()
        invalidate()
    }

    private fun showActionMode() {
        if (actionMode != null) return
        val callback = object : ActionMode.Callback2() {
            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                menu.add(0, android.R.id.copy, 0, android.R.string.copy).setAlphabeticShortcut('c')
                    .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                menu.add(0, android.R.id.selectAll, 0, android.R.string.selectAll)
                    .setAlphabeticShortcut('a').setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                return true
            }

            override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
                return false
            }

            override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                when (item.itemId) {
                    android.R.id.copy -> {
                        copySelected()
                        mode.finish()
                        return true
                    }

                    android.R.id.selectAll -> {
                        selectAll()
                        return true
                    }
                }
                return false
            }

            override fun onDestroyActionMode(mode: ActionMode) {
                actionMode = null
                if (isSelecting && draggingHandle == 0) {
                    clearSelection()
                }
            }

            override fun onGetContentRect(mode: ActionMode, view: View, outRect: Rect) {
                val s = selAnchor ?: return
                val e = selHead ?: return
                val (start, end) = if (isBefore(s, e)) Pair(s, e) else Pair(e, s)
                val startPrevTop = if (start.line > 0) prefixHeights[start.line - 1] else 0
                val top = startPrevTop - scrollY
                val endPrevTop = if (end.line > 0) prefixHeights[end.line - 1] else 0
                val endLayout = layouts.getOrNull(end.line) ?: return
                val bottom = endPrevTop + endLayout.height - scrollY
                var left = paddingLeft
                var right = width - paddingRight
                if (start.line == end.line) {
                    val layout = layouts[start.line]
                    if (layout != null) {
                        left = layout.getPrimaryHorizontal(start.offset).toInt() + paddingLeft
                        right = layout.getPrimaryHorizontal(end.offset).toInt() + paddingLeft
                    }
                }
                outRect.set(
                    min(left, right), top.coerceAtLeast(0),
                    max(left, right), bottom
                )
            }
        }
        actionMode = startActionMode(callback, ActionMode.TYPE_FLOATING)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        textWidth = w - paddingLeft - paddingRight
        validPrefix = 0
        layouts.indices.forEach { i ->
            layouts[i] = null
            heights[i] = 0
            prefixHeights[i] = 0
        }
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val heightSize = MeasureSpec.getSize(heightMeasureSpec)
        val desiredHeight = if (prefixHeights.isNotEmpty()) prefixHeights.last() else 0
        val height = when (MeasureSpec.getMode(heightMeasureSpec)) {
            MeasureSpec.EXACTLY -> heightSize
            MeasureSpec.AT_MOST -> min(desiredHeight, heightSize)
            else -> desiredHeight
        }
        setMeasuredDimension(width, height)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        // 空状态
        if (logs.isEmpty()) {
            drawEmptyState(canvas)
            return
        }
        if (textWidth <= 0) return

        updatePrefixHeightsIfNeeded()
        val scrollY = scrollY
        val first = findFirstVisibleLine(scrollY)
        var top = if (first > 0) prefixHeights[first - 1] else 0
        val viewBottom = scrollY + height
        val selection = orderedSelection()
        for (i in first until logs.size) {
            val h = ensureLayout(i)
            if (top > viewBottom) break
            val layout = layouts[i]!!

            canvas.save()
            canvas.translate(paddingLeft.toFloat(), top.toFloat())
            if (selection != null) drawSelectionForLine(canvas, i, selection)
            layout.draw(canvas)
            canvas.restore()

            // 行间分隔线
            val sepY = (top + h).toFloat()
            canvas.drawLine(
                paddingLeft.toFloat(), sepY,
                (paddingLeft + textWidth).toFloat(), sepY,
                separatorPaint
            )

            top += h
        }
        if (isSelecting && selAnchor != null && selHead != null) {
            drawHandles(canvas)
        }
        if (scroller.computeScrollOffset()) {
            scrollTo(scroller.currX, scroller.currY)
            postInvalidateOnAnimation()
        }
    }

    /** 空状态：居中显示提示 */
    private fun drawEmptyState(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        canvas.drawText(emptyText, cx, cy, emptyTextPaint)
    }

    private fun orderedSelection(): Pair<Position, Position>? {
        val anchor = selAnchor ?: return null
        val head = selHead ?: return null
        return if (isBefore(anchor, head)) anchor to head else head to anchor
    }

    private fun drawSelectionForLine(canvas: Canvas, line: Int, selection: Pair<Position, Position>) {
        val (start, end) = selection
        if (line !in start.line..end.line) return
        val layout = layouts[line] ?: return
        val lineCount = layout.lineCount
        val firstLine = if (line == start.line) {
            layout.getLineForOffset(start.offset)
        } else 0
        val lastLine = if (line == end.line) {
            layout.getLineForOffset(end.offset)
        } else lineCount - 1
        for (l in firstLine..lastLine) {
            val left = if (line == start.line && l == firstLine) {
                layout.getPrimaryHorizontal(start.offset)
            } else 0f
            val right = if (line == end.line && l == lastLine) {
                layout.getPrimaryHorizontal(end.offset)
            } else layout.getLineWidth(l)

            if (right > left) {
                val lineTop = layout.getLineTop(l).toFloat()
                val lineBottom = layout.getLineBottom(l).toFloat()
                canvas.drawRect(left, lineTop, right, lineBottom, selectPaint)
            }
        }
    }

    private fun drawHandles(canvas: Canvas) {
        val (leftPos, rightPos) = orderedSelection() ?: return
        getHandleCoords(leftPos)?.let { (x, y) ->
            canvas.save()
            val drawX = x + paddingLeft - handleWidth * 3 / 4f
            val drawY = y
            canvas.translate(drawX, drawY)
            handleLeft?.setBounds(0, 0, handleWidth, handleHeight)
            handleLeft?.draw(canvas)
            canvas.restore()
        }
        getHandleCoords(rightPos)?.let { (x, y) ->
            canvas.save()
            val drawX = x + paddingLeft - handleWidth / 4f
            val drawY = y
            canvas.translate(drawX, drawY)
            handleRight?.setBounds(0, 0, handleWidth, handleHeight)
            handleRight?.draw(canvas)
            canvas.restore()
        }
    }

    private fun getHandleCoords(pos: Position): Pair<Float, Float>? {
        if (pos.line !in layouts.indices) return null
        updatePrefixHeightsIfNeeded()
        val layout = layouts[pos.line] ?: run {
            ensureLayout(pos.line)
            layouts[pos.line]!!
        }

        val offset = pos.offset.coerceIn(0, layout.text.length)

        val x = layout.getPrimaryHorizontal(offset)
        val prevTop = if (pos.line > 0) prefixHeights[pos.line - 1] else 0
        val lineIndex = layout.getLineForOffset(offset)
        val lineBottom = layout.getLineBottom(lineIndex)
        val docY = prevTop + lineBottom
        return Pair(x, docY.toFloat())
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (textWidth <= 0 || prefixHeights.isEmpty()) {
            return super.onTouchEvent(event)
        }
        val x = event.x
        val y = event.y
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (isSelecting) {
                    draggingHandle = checkTouchHandle(x, y)
                    if (draggingHandle != 0) {
                        parent.requestDisallowInterceptTouchEvent(true)
                        return true
                    }
                    clearSelection()
                    return true
                }
                if (!scroller.isFinished) scroller.forceFinished(true)
                downX = x
                downY = y
                isDragging = false
                lastY = y.toInt()
                stopAutoScroll()
            }

            MotionEvent.ACTION_MOVE -> {
                if (draggingHandle != 0) {
                    val newPos = positionForXY(x, y)
                    val leftPos = getVisualLeftPos()
                    val rightPos = getVisualRightPos()
                    val targetPos = if (draggingHandle == 1) leftPos else rightPos
                    if (newPos != targetPos) {
                        if (draggingHandle == 1) {
                            if (isBefore(newPos, rightPos ?: newPos)) {
                                selAnchor = newPos
                            } else {
                                selAnchor = rightPos
                                selHead = newPos
                            }
                        } else {
                            if (isBefore(leftPos ?: newPos, newPos)) {
                                selHead = newPos
                            } else {
                                selAnchor = newPos
                                selHead = leftPos
                            }
                        }
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)

                        actionMode?.invalidateContentRect()
                        invalidate()
                    }
                    autoScrollIfNeeded(y.toInt(), x)
                    return true
                }
                if (!isSelecting && !isDragging && (abs(x - downX) > touchSlop || abs(y - downY) > touchSlop)) {
                    isDragging = true
                }
                if (isDragging) {
                    scrollBy(0, lastY - y.toInt())
                    lastY = y.toInt()
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                stopAutoScroll()
                if (draggingHandle != 0) {
                    draggingHandle = 0
                    if (actionMode != null) {
                        actionMode?.invalidateContentRect()
                    } else {
                        showActionMode()
                    }
                    return true
                }
                isDragging = false
            }
        }
        gesture.onTouchEvent(event)
        return true
    }


    private fun isPointInSelection(x: Float, y: Float): Boolean {
        val s = selAnchor ?: return false
        val e = selHead ?: return false
        val (start, end) = if (isBefore(s, e)) Pair(s, e) else Pair(e, s)
        val pos = positionForXY(x, y)
        if (pos.line < start.line || pos.line > end.line) return false
        if (pos.line == start.line && pos.offset < start.offset) return false
        if (pos.line == end.line && pos.offset > end.offset) return false
        return true
    }

    private fun getVisualLeftPos(): Position? {
        val a = selAnchor ?: return null
        val h = selHead ?: return null
        return if (isBefore(a, h)) a else h
    }

    private fun getVisualRightPos(): Position? {
        val a = selAnchor ?: return null
        val h = selHead ?: return null
        return if (!isBefore(a, h)) a else h
    }

    private fun checkTouchHandle(x: Float, y: Float): Int {
        val leftPos = getVisualLeftPos() ?: return 0
        val rightPos = getVisualRightPos() ?: return 0
        getHandleCoords(leftPos)?.let { (hx, docHY) ->
            val hy = docHY - scrollY.toFloat()
            val realX = hx + paddingLeft - handleWidth / 2f
            if (abs(x - realX) < handleTouchSlop && abs(y - hy) < handleTouchSlop) return 1
        }
        getHandleCoords(rightPos)?.let { (hx, docHY) ->
            val hy = docHY - scrollY.toFloat()
            val realX = hx + paddingLeft + handleWidth / 2f
            if (abs(x - realX) < handleTouchSlop && abs(y - hy) < handleTouchSlop) return 2
        }
        return 0
    }

    private fun autoScrollIfNeeded(y: Int, x: Float) {
        stopAutoScroll()
        autoScrollTimer = Runnable {
            val scrollAmount = when {
                y < edge -> -SCROLL_STEP
                y > height - edge -> SCROLL_STEP
                else -> 0
            }
            if (scrollAmount != 0) {
                scrollBy(0, scrollAmount)
                val newPos = positionForXY(x, y.toFloat())
                val anchor = selAnchor!!
                val head = selHead!!
                val isAnchorLeft = isBefore(anchor, head)

                if (draggingHandle == 1) {
                    if (isAnchorLeft) selAnchor = newPos else selHead = newPos
                } else {
                    if (!isAnchorLeft) selAnchor = newPos else selHead = newPos
                }
                if (isSelecting) autoScrollHandler.postDelayed(autoScrollTimer!!, 16)
            }
        }
        autoScrollHandler.postDelayed(autoScrollTimer!!, 16)
    }

    private fun stopAutoScroll() {
        autoScrollTimer?.let { autoScrollHandler.removeCallbacks(it) }
        autoScrollTimer = null
    }


    private fun findFirstVisibleLine(scrollY: Int): Int {
        for (i in prefixHeights.indices) {
            if (prefixHeights[i] > scrollY) return i
        }
        return (prefixHeights.size - 1).coerceAtLeast(0)
    }

    private fun ensureLayout(i: Int): Int {
        if (textWidth <= 0) return 0
        var layout = layouts[i]
        if (layout == null) {
            val entry = logs[i]
            val spannable = buildDisplaySpannable(entry)
            layout = StaticLayout.Builder.obtain(spannable, 0, spannable.length, textPaint, textWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setBreakStrategy(LineBreaker.BREAK_STRATEGY_SIMPLE)
                .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
                .setLineSpacing(0f, LINE_SPACING_MULTIPLIER).build()
            layouts[i] = layout
            heights[i] = layout.height
        }
        return heights[i]
    }

    private fun updatePrefixHeightsIfNeeded() {
        if (textWidth <= 0 || validPrefix == logs.size) return
        var sum = if (validPrefix == 0) 0 else prefixHeights[validPrefix - 1]
        for (i in validPrefix until logs.size) {
            if (heights[i] == 0) ensureLayout(i)
            sum += heights[i]
            prefixHeights[i] = sum
        }
        validPrefix = logs.size
    }

    private fun positionForXY(x: Float, y: Float): Position {
        updatePrefixHeightsIfNeeded()
        val globalY = (y + scrollY).toInt()
        val line = prefixHeights.binarySearch(globalY).let {
            if (it < 0) -it - 1 else it
        }.coerceIn(0, logs.lastIndex)
        val layout = layouts[line] ?: run {
            ensureLayout(line)
            layouts[line]!!
        }
        val prevTop = if (line > 0) prefixHeights[line - 1] else 0
        val innerY = globalY - prevTop
        val textLine = layout.getLineForVertical(innerY)
        val offset = layout.getOffsetForHorizontal(
            textLine, (x - paddingLeft).coerceIn(0f, textWidth.toFloat())
        )
        return Position(line, offset)
    }

    private fun isBefore(a: Position, b: Position) =
        (a.line < b.line) || (a.line == b.line && a.offset < b.offset)

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollTo(scroller.currX, scroller.currY)
            postInvalidateOnAnimation()
        }
    }

    override fun scrollTo(x: Int, y: Int) {
        val maxY = max(0, (prefixHeights.lastOrNull() ?: 0) - height)
        super.scrollTo(x, y.coerceIn(0, maxY))
        onScrollListener?.invoke(scrollY)
    }

    private inner class GestureListener : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean {
            if (!scroller.isFinished) scroller.forceFinished(true)
            return true
        }

        override fun onScroll(
            e1: MotionEvent?, e2: MotionEvent, dy: Float, distanceY: Float
        ): Boolean {
            if (!isSelecting && draggingHandle == 0) scrollBy(0, dy.toInt())
            return true
        }

        override fun onFling(
            e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float
        ): Boolean {
            if (isSelecting || draggingHandle != 0) return false
            val maxY = max(0, (prefixHeights.lastOrNull() ?: 0) - height)
            scroller.fling(0, scrollY, 0, -velocityY.toInt(), 0, 0, 0, maxY, 0, 0)
            invalidate()
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            if (textWidth <= 0 || logs.isEmpty()) return
            isSelecting = true
            val pos = positionForXY(e.x, e.y)
            selAnchor = pos

            val layout = layouts[pos.line] ?: run {
                ensureLayout(pos.line)
                layouts[pos.line]!!
            }

            val maxOffset = layout.text.length
            selHead = Position(
                pos.line, min(pos.offset + 1, maxOffset)
            )
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            showActionMode()
            invalidate()
        }

    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility != VISIBLE) {
            actionMode?.finish()
            actionMode = null
            stopAutoScroll()
        }
    }

    override fun onDetachedFromWindow() {
        actionMode?.finish()
        actionMode = null
        stopAutoScroll()
        autoScrollHandler.removeCallbacksAndMessages(null)
        super.onDetachedFromWindow()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (isSelecting && event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
            clearSelection()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private companion object {
        /** 来源标签的固定显示宽度（半角位）。 */
        const val TAG_CELLS = 4
        const val WIDE_CHAR_THRESHOLD = 0x2E80

        /** 行距系数：等宽字体默认行高偏松，日志要密一点才看得多。 */
        const val LINE_SPACING_MULTIPLIER = 0.92f
    }
}
