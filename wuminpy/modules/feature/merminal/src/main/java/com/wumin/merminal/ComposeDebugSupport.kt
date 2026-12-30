@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package com.wumin.merminal

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.compose.ui.platform.AndroidComposeView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.state.ToggleableState
import kotlin.math.roundToInt

private const val MAX_NODES = 300
private const val MAX_DEPTH = 40
private const val TOUCH_TAP_HOLD_MS = 40L
private const val TOUCH_LONG_PRESS_MS = 600L
private const val TOUCH_FALLBACK = "touch_fallback"

/**
 * Compose 语义树读取与动作支持（供 MCP app_* 调试桥使用）。
 *
 * 只依赖 Compose 语义 API，不引用具体页面；所有方法需在主线程调用（或在主线程 post 后调用）。
 */
object ComposeDebugSupport {
    @JvmStatic
    fun isComposeView(view: View?): Boolean = view is AndroidComposeView

    @JvmStatic
    fun describe(view: View?): Map<String, Any?>? {
        val compose = view as? AndroidComposeView ?: return null
        val owner = compose.semanticsOwner ?: return null
        val nodes = ArrayList<Map<String, Any?>>()
        collect(owner.rootSemanticsNode, nodes, 0)
        val out = LinkedHashMap<String, Any?>()
        out["type"] = "compose"
        out["node_count"] = nodes.size
        out["nodes"] = nodes
        return out
    }

    @JvmStatic
    fun performAction(view: View?, action: String, args: Map<String, Any?>?): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        if (!isComposeView(view)) {
            out["ok"] = false
            out["error"] = "当前界面没有 Compose 根视图"
            return out
        }
        val compose = view as AndroidComposeView
        val safeArgs = args ?: emptyMap()
        val query = NodeQuery(
            nodeId = parseNodeId(safeArgs),
            text = (safeArgs["text"] as? String).orEmpty(),
            desc = (safeArgs["desc"] as? String).orEmpty(),
            testTag = (safeArgs["test_tag"] as? String).orEmpty(),
            contains = safeArgs["contains"] as? Boolean ?: false,
            index = (safeArgs["index"] as? Number)?.toInt() ?: 0
        )
        val node = findNode(compose, query)
        if (node == null) {
            out["ok"] = false
            out["error"] = "未找到匹配的 Compose 语义节点"
            out["node_count"] = describe(compose)?.get("node_count")
            return out
        }
        val result = executeNodeAction(compose, node, action, safeArgs)
        if (result.error != null) {
            out["ok"] = false
            out["error"] = result.error
            if (result.includeNode) out["node"] = snapshot(node)
            return out
        }
        out["ok"] = result.executed
        out["action"] = action
        if (result.method != null) out["method"] = result.method
        out["node"] = snapshot(node)
        if (!result.executed) out["error"] = "Compose 语义动作执行返回 false（节点可能已禁用）"
        return out
    }
}

private data class NodeQuery(
    val nodeId: Int?,
    val text: String,
    val desc: String,
    val testTag: String,
    val contains: Boolean,
    val index: Int
)

private data class ActionResult(
    val executed: Boolean = false,
    val method: String? = null,
    val error: String? = null,
    val includeNode: Boolean = false
)

private fun collect(node: SemanticsNode, out: MutableList<Map<String, Any?>>, depth: Int) {
    if (out.size >= MAX_NODES || depth > MAX_DEPTH) return
    if (!node.isRoot) {
        val item = describeNode(node)
        if (item != null) {
            out.add(item)
            if (out.size >= MAX_NODES) return
        }
    }
    for (child in node.children) {
        collect(child, out, depth + 1)
        if (out.size >= MAX_NODES) return
    }
}

private fun <T> prop(config: SemanticsConfiguration, key: SemanticsPropertyKey<T>): T? =
    if (config.contains(key)) config[key] else null

private fun describeNode(node: SemanticsNode): Map<String, Any?>? {
    val bounds = node.boundsInWindow
    if (bounds.width <= 0f || bounds.height <= 0f) return null
    val config = node.config
    val out = LinkedHashMap<String, Any?>()
    out["node_id"] = node.id

    val textParts = ArrayList<String>()
    prop(config, SemanticsProperties.Text)?.forEach { textParts.add(it.text) }
    prop(config, SemanticsProperties.EditableText)?.let { textParts.add(it.text) }
    val text = textParts.joinToString("")
    if (text.isNotEmpty()) out["text"] = text
    prop(config, SemanticsProperties.ContentDescription)?.takeIf { it.isNotEmpty() }?.let {
        out["desc"] = it.joinToString(" ")
    }
    prop(config, SemanticsProperties.TestTag)?.takeIf { it.isNotEmpty() }?.let {
        out["test_tag"] = it
    }
    prop(config, SemanticsProperties.StateDescription)?.takeIf { it.isNotEmpty() }?.let {
        out["state_description"] = it
    }
    prop(config, SemanticsProperties.Role)?.let { out["role"] = it.toString() }
    prop(config, SemanticsProperties.ToggleableState)?.let {
        out["toggleable_state"] = it.name
        out["checked"] = it == ToggleableState.On
    }
    prop(config, SemanticsProperties.Selected)?.let { out["selected"] = it }
    prop(config, SemanticsProperties.Focused)?.let { out["focused"] = it }
    out["disabled"] = config.contains(SemanticsProperties.Disabled)
    out["clickable"] = prop(config, SemanticsActions.OnClick)?.action != null
    out["long_clickable"] = prop(config, SemanticsActions.OnLongClick)?.action != null
    if (prop(config, SemanticsProperties.IsEditable) == true) {
        out["editable"] = true
    }
    out["bounds"] = linkedMapOf(
        "left" to bounds.left.roundToInt(),
        "top" to bounds.top.roundToInt(),
        "right" to bounds.right.roundToInt(),
        "bottom" to bounds.bottom.roundToInt()
    )
    return out
}

private fun snapshot(node: SemanticsNode): Map<String, Any?> {
    val out = LinkedHashMap<String, Any?>()
    out["node_id"] = node.id
    val config = node.config
    val textParts = ArrayList<String>()
    prop(config, SemanticsProperties.Text)?.forEach { textParts.add(it.text) }
    prop(config, SemanticsProperties.EditableText)?.let { textParts.add(it.text) }
    val text = textParts.joinToString("")
    if (text.isNotEmpty()) out["text"] = text
    prop(config, SemanticsProperties.ContentDescription)?.takeIf { it.isNotEmpty() }?.let {
        out["desc"] = it.joinToString(" ")
    }
    prop(config, SemanticsProperties.TestTag)?.takeIf { it.isNotEmpty() }?.let {
        out["test_tag"] = it
    }
    val bounds = node.boundsInWindow
    out["bounds"] = linkedMapOf(
        "left" to bounds.left.roundToInt(),
        "top" to bounds.top.roundToInt(),
        "right" to bounds.right.roundToInt(),
        "bottom" to bounds.bottom.roundToInt()
    )
    return out
}

private fun nodeText(node: SemanticsNode): String {
    val config = node.config
    val parts = ArrayList<String>()
    prop(config, SemanticsProperties.Text)?.forEach { parts.add(it.text) }
    prop(config, SemanticsProperties.EditableText)?.let { parts.add(it.text) }
    prop(config, SemanticsProperties.ContentDescription)?.forEach { parts.add(it) }
    return parts.joinToString(" ")
}

private fun parseNodeId(args: Map<String, Any?>): Int? =
    (args["node_id"] as? Number)?.toInt()
        ?: (args["id"] as? Number)?.toInt()
        ?: (args["node_id"] as? String)?.toIntOrNull()
        ?: (args["id"] as? String)?.toIntOrNull()

private fun findNode(view: View?, query: NodeQuery): SemanticsNode? {
    val compose = view as? AndroidComposeView ?: return null
    val owner = compose.semanticsOwner ?: return null
    val matches = ArrayList<SemanticsNode>()
    search(owner.rootSemanticsNode, query, matches)
    return matches.getOrNull(query.index)
}

private fun search(node: SemanticsNode, query: NodeQuery, out: MutableList<SemanticsNode>) {
    if (out.size >= MAX_NODES) return
    if (matchesNode(node, query)) out.add(node)
    for (child in node.children) {
        if (out.size >= MAX_NODES) return
        search(child, query, out)
    }
}

private fun matchesNode(node: SemanticsNode, query: NodeQuery): Boolean {
    if (node.isRoot) return false
    val bounds = node.boundsInWindow
    if (bounds.width <= 0f || bounds.height <= 0f) return false
    val config = node.config
    val idOk = matchesId(node, query.nodeId)
    val tagOk = matchesRequired(prop(config, SemanticsProperties.TestTag).orEmpty(), query.testTag, false)
    val textOk = matchesRequired(nodeText(node), query.text, query.contains)
    val descOk = matchesDescription(config, query.desc, query.contains)
    return idOk && tagOk && textOk && descOk
}

private fun matchesId(node: SemanticsNode, nodeId: Int?): Boolean =
    nodeId == null || node.id == nodeId

private fun matchesRequired(actual: String, expected: String, contains: Boolean): Boolean =
    expected.isEmpty() || matchesText(actual, expected, contains)

private fun matchesDescription(
    config: SemanticsConfiguration,
    expected: String,
    contains: Boolean
): Boolean {
    if (expected.isEmpty()) return true
    val actual = prop(config, SemanticsProperties.ContentDescription)?.joinToString(" ").orEmpty()
    return matchesText(actual, expected, contains)
}

private fun matchesText(actual: String, expected: String, contains: Boolean): Boolean =
    if (contains) actual.contains(expected) else actual == expected

private fun executeNodeAction(
    compose: AndroidComposeView,
    node: SemanticsNode,
    action: String,
    args: Map<String, Any?>
): ActionResult = when (action) {
    "compose.click" -> clickNode(compose, node)
    "compose.long_click" -> longClickNode(compose, node)
    "compose.set_text" -> setNodeText(node, args)
    else -> ActionResult(error = "未知 Compose 动作: $action（支持 compose.click/long_click/set_text）")
}

private fun clickNode(compose: AndroidComposeView, node: SemanticsNode): ActionResult {
    val click = prop(node.config, SemanticsActions.OnClick)
    val action = click?.action
    if (action != null) return ActionResult(executed = action.invoke())
    // 自定义 pointerInput 手势（例如终端快捷键）没有 OnClick 语义动作，
    // 回退为在节点 bounds 中心向 ComposeView 派发真实触摸。
    pressNode(compose, node, TOUCH_TAP_HOLD_MS)
    return ActionResult(executed = true, method = TOUCH_FALLBACK)
}

private fun longClickNode(compose: AndroidComposeView, node: SemanticsNode): ActionResult {
    val longClick = prop(node.config, SemanticsActions.OnLongClick)
    val action = longClick?.action
    if (action != null) return ActionResult(executed = action.invoke())
    pressNode(compose, node, TOUCH_LONG_PRESS_MS)
    return ActionResult(executed = true, method = TOUCH_FALLBACK)
}

private fun setNodeText(node: SemanticsNode, args: Map<String, Any?>): ActionResult {
    val value = (args["value"] as? String) ?: (args["text_value"] as? String)
    if (value == null) return ActionResult(error = "compose.set_text 需要参数 value")
    val setText = prop(node.config, SemanticsActions.SetText)
    val action = setText?.action
    if (action == null) {
        return ActionResult(error = "节点没有 SetText 语义动作（editable=false）", includeNode = true)
    }
    return ActionResult(executed = action.invoke(AnnotatedString(value)))
}

private fun localCenter(compose: AndroidComposeView, node: SemanticsNode): Pair<Float, Float> {
    val bounds = node.boundsInWindow
    val loc = IntArray(2)
    compose.getLocationOnScreen(loc)
    return Pair(
        (bounds.left + bounds.right) / 2f - loc[0],
        (bounds.top + bounds.bottom) / 2f - loc[1]
    )
}

private fun pressNode(compose: AndroidComposeView, node: SemanticsNode, holdMs: Long) {
    val (x, y) = localCenter(compose, node)
    val downTime = SystemClock.uptimeMillis()
    val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0)
    try {
        compose.dispatchTouchEvent(down)
    } finally {
        down.recycle()
    }
    try {
        Thread.sleep(holdMs)
    } catch (ignored: InterruptedException) {
        Thread.currentThread().interrupt()
    }
    val upTime = SystemClock.uptimeMillis()
    val up = MotionEvent.obtain(downTime, upTime, MotionEvent.ACTION_UP, x, y, 0)
    try {
        compose.dispatchTouchEvent(up)
    } finally {
        up.recycle()
    }
}
