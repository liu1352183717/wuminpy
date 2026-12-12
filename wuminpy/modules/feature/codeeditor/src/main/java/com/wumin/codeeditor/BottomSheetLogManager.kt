// BottomSheetLogManager.kt
package com.wumin.codeeditor

import android.annotation.SuppressLint
import android.content.Intent
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.wumin.codeeditor.debug.VariablePanel
import com.wumin.codeeditor.debug.StackPanel
import com.wumin.codeeditor.log.LogEditorView
import com.wumin.codeeditor.log.LogViewModel

enum class DebugTab { LOG, VARIABLES, STACK }

@SuppressLint("ClickableViewAccessibility")
class BottomSheetLogManager(
    private val bottomSheet: FrameLayout,
    private val logEditorView: LogEditorView,
    private val dragHandle: View,
    private val activity: EditorActivity
) {
    private val behavior: BottomSheetBehavior<FrameLayout> = BottomSheetBehavior.from(bottomSheet)
    private var isUserScrollingUp = false
    private var lastScrollY = 0

    // Tab views
    private val tabBar: LinearLayout = bottomSheet.findViewById(R.id.debugTabBar)
    private val tabLog: TextView = bottomSheet.findViewById(R.id.tabLog)
    private val tabVariables: TextView = bottomSheet.findViewById(R.id.tabVariables)
    private val tabStack: TextView = bottomSheet.findViewById(R.id.tabStack)
    private val tabLogIndicator: View = bottomSheet.findViewById(R.id.tabLogIndicator)
    private val tabVariablesIndicator: View = bottomSheet.findViewById(R.id.tabVariablesIndicator)
    private val tabStackIndicator: View = bottomSheet.findViewById(R.id.tabStackIndicator)
    val variablePanel: VariablePanel = bottomSheet.findViewById(R.id.variablePanel)
    val stackPanel: StackPanel = bottomSheet.findViewById(R.id.stackPanel)

    private var currentTab: DebugTab = DebugTab.LOG
    private var debugTabsActive = false
    private val tabActiveColor = resolveThemeColor("colorPrimary", 0xFF2979FF.toInt())
    private val tabInactiveColor = resolveThemeColor("colorOnSurfaceVariant", 0xFF777777.toInt())

    init {
        behavior.apply {
            state = BottomSheetBehavior.STATE_HIDDEN
            isHideable = true
            isDraggable = true
            peekHeight = 0
        }
        behavior.isDraggable = false

        dragHandle.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> behavior.isDraggable = true
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> behavior.isDraggable = false
            }
            false
        }

        logEditorView.setOnTouchListener { _, _ ->
            behavior.isDraggable = false
            false
        }

        logEditorView.setOnScrollListener { scrollY ->
            if (scrollY < lastScrollY) isUserScrollingUp = true
            else if (scrollY > lastScrollY) isUserScrollingUp = false
            lastScrollY = scrollY
            if (logEditorView.isAtBottom()) isUserScrollingUp = false
        }

        bottomSheet.findViewById<ImageView>(R.id.btnCloseLog).setOnClickListener {
            hide()
        }
        bottomSheet.findViewById<ImageView>(R.id.btn_open_log).setOnClickListener {
            activity.startActivity(Intent(activity, LogActivity::class.java))
            hide()
        }

        // Tab click listeners
        tabLog.setOnClickListener { showTab(DebugTab.LOG) }
        tabVariables.setOnClickListener { showTab(DebugTab.VARIABLES) }
        tabStack.setOnClickListener { showTab(DebugTab.STACK) }
    }

    var onVisibilityChanged: ((visible: Boolean, heightPx: Int) -> Unit)? = null

    private val debugLockCallback = object : BottomSheetBehavior.BottomSheetCallback() {
        override fun onStateChanged(bottomSheet: View, newState: Int) {
            if (newState == BottomSheetBehavior.STATE_HIDDEN ||
                newState == BottomSheetBehavior.STATE_COLLAPSED) {
                behavior.state = BottomSheetBehavior.STATE_EXPANDED
            }
        }
        override fun onSlide(bottomSheet: View, slideOffset: Float) {}
    }

    fun show() {
        behavior.state = BottomSheetBehavior.STATE_EXPANDED
        onVisibilityChanged?.invoke(true, bottomSheet.height.coerceAtLeast(1))
    }

    fun hide() {
        if (debugTabsActive) return
        behavior.state = BottomSheetBehavior.STATE_HIDDEN
        onVisibilityChanged?.invoke(false, 0)
    }

    fun isDebugTabsActive(): Boolean = debugTabsActive

    @SuppressLint("UseKtx")
    fun isShowing(): Boolean = behavior.state == BottomSheetBehavior.STATE_EXPANDED

    fun shouldAutoScroll(): Boolean = !logEditorView.isSelecting() && !isUserScrollingUp

    fun showDebugTabs() {
        debugTabsActive = true
        tabBar.visibility = View.VISIBLE
        behavior.skipCollapsed = true
        behavior.isHideable = false
        behavior.isDraggable = false
        behavior.addBottomSheetCallback(debugLockCallback)
        show()
        showTab(DebugTab.LOG)
    }

    fun hideDebugTabs() {
        debugTabsActive = false
        tabBar.visibility = View.GONE
        behavior.isHideable = true
        behavior.isDraggable = false
        behavior.removeBottomSheetCallback(debugLockCallback)
        hide()
        showTab(DebugTab.LOG)
    }

    fun showTab(tab: DebugTab) {
        currentTab = tab

        tabLog.setTextColor(if (tab == DebugTab.LOG) tabActiveColor else tabInactiveColor)
        tabVariables.setTextColor(if (tab == DebugTab.VARIABLES) tabActiveColor else tabInactiveColor)
        tabStack.setTextColor(if (tab == DebugTab.STACK) tabActiveColor else tabInactiveColor)

        tabLogIndicator.visibility = if (tab == DebugTab.LOG) View.VISIBLE else View.GONE
        tabVariablesIndicator.visibility = if (tab == DebugTab.VARIABLES) View.VISIBLE else View.GONE
        tabStackIndicator.visibility = if (tab == DebugTab.STACK) View.VISIBLE else View.GONE

        logEditorView.visibility = if (tab == DebugTab.LOG) View.VISIBLE else View.GONE
        variablePanel.visibility = if (tab == DebugTab.VARIABLES) View.VISIBLE else View.GONE
        stackPanel.visibility = if (tab == DebugTab.STACK) View.VISIBLE else View.GONE
    }

    private fun resolveThemeColor(attrName: String, fallback: Int): Int {
        val attrId = activity.resources.getIdentifier(attrName, "attr", activity.packageName)
        if (attrId == 0) return fallback
        val typedValue = TypedValue()
        return if (activity.theme.resolveAttribute(attrId, typedValue, true)) typedValue.data else fallback
    }

}
