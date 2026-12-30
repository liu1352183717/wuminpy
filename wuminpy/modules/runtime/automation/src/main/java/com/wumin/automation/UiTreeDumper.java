package com.wumin.automation;

import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

public class UiTreeDumper {

    // 模式 2：给 VS Code 投屏用的完整节点树（含 bounds、层级结构）
    public static JSONObject dumpFullTreeForVSCode(List<AccessibilityWindowInfo> windows) {
        JSONObject result = new JSONObject();
        JSONArray windowTrees = new JSONArray();
        if (windows == null) {
            try { result.put("windows", windowTrees); } catch (Exception ignored) {}
            return result;
        }

        for (AccessibilityWindowInfo window : windows) {
            AccessibilityNodeInfo root = window.getRoot();
            if (root != null) {
                try {
                    JSONObject windowJson = new JSONObject();
                    windowJson.put("windowType", window.getType());
                    windowJson.put("windowLayer", window.getLayer());
                    windowJson.put("root", buildNodeTree(root));
                    windowTrees.put(windowJson);
                } catch (Exception ignored) {} finally {
                    // 子节点在 buildNodeTree 内逐个回收，这里只回收调用方拥有的根节点。
                    AccessibilityNodes.recycle(root);
                }
            }
        }
        try { result.put("windows", windowTrees); } catch (Exception ignored) {}
        return result;
    }

    private static JSONObject buildNodeTree(AccessibilityNodeInfo node) {
        JSONObject json = new JSONObject();
        if (node == null) return json;

        // 提前生成 nodeId 和 children，确保即使属性读取失败，树结构也不丢失
        // 🌟 使用 generateNodeId() 替代 cacheNode()，避免将一次性导出节点缓存在全局 Map 中
        String nodeId = NodeCacheManager.generateNodeId();
        try { json.put("nodeId", nodeId != null ? nodeId : ""); } catch (Exception ignored) {}

        JSONArray children = new JSONArray();
        int childCount = node.getChildCount();
        if (childCount > 0) {
            for (int i = 0; i < childCount; i++) {
                AccessibilityNodeInfo child = null;
                try {
                    child = node.getChild(i);
                    if (child != null) {
                        children.put(buildNodeTree(child));
                    }
                } catch (Exception e) {
                    // 单个子节点获取失败不影响其他子节点
                } finally {
                    AccessibilityNodes.recycle(child);
                }
            }
        }
        try { json.put("children", children); } catch (Exception ignored) {}

        try {
            json.put("className", safeStr(node.getClassName()));
            json.put("text", safeStr(node.getText()));
            json.put("contentDescription", safeStr(node.getContentDescription()));
            json.put("resourceId", safeStr(node.getViewIdResourceName()));
            json.put("packageName", safeStr(node.getPackageName()));
            json.put("clickable", node.isClickable());
            json.put("longClickable", node.isLongClickable());
            json.put("contextClickable", node.isContextClickable());
            json.put("scrollable", node.isScrollable());
            json.put("checkable", node.isCheckable());
            json.put("focusable", node.isFocusable());
            json.put("focused", node.isFocused());
            json.put("accessibilityFocused", node.isAccessibilityFocused());
            json.put("editable", node.isEditable());
            json.put("enabled", node.isEnabled());
            json.put("checked", node.isChecked());
            json.put("selected", node.isSelected());
            json.put("dismissable", node.isDismissable());
            json.put("password", node.isPassword());
            json.put("multiLine", node.isMultiLine());
            json.put("drawingOrder", node.getDrawingOrder());
            json.put("windowId", node.getWindowId());
            json.put("maxTextLength", node.getMaxTextLength());
            json.put("inputType", node.getInputType());
            json.put("liveRegion", node.getLiveRegion());

            // API 28+ 属性
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                json.put("tooltipText", safeStr(node.getTooltipText()));
                json.put("paneTitle", safeStr(node.getPaneTitle()));
            }

            // API 30+ 属性
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                json.put("error", safeStr(node.getError()));
                json.put("stateDescription", safeStr(node.getStateDescription()));
            }

            Rect bounds = new Rect();
            node.getBoundsInScreen(bounds);
            JSONObject boundsJson = new JSONObject();
            boundsJson.put("left", bounds.left);
            boundsJson.put("top", bounds.top);
            boundsJson.put("right", bounds.right);
            boundsJson.put("bottom", bounds.bottom);
            json.put("bounds", boundsJson);
        } catch (Exception ignored) {}

        return json;
    }

    /**
     * 单遍原生前序遍历，直接生成与旧 ui_dump（dumpAgentTree(Math.max(1,maxNodes)) + prune + uiDump
     * 逐窗口循环）完全一致的 windows 数组：每项 {"windowType":..., "root":prunedNode}。
     * 前序尝试计数达到 budget=Math.max(1,maxNodes) 后不再 getChild/getRoot 后续节点/窗口；
     * prune keep 规则、输出字段与顺序、缺省/异常语义均与旧 AgentUiTree.prune 对齐。
     * truncatedOut 非空且长度>0 时写入 truncated 标记（等价旧 prune 结束后的 budget<=0）。
     * root/子节点由本方法回收恰好一次。
     */
    public static JSONArray dumpAgentWindowsPruned(List<AccessibilityWindowInfo> windows,
                                                   boolean interactiveOnly, int maxNodes,
                                                   String packageFilter, boolean[] truncatedOut) {
        JSONArray result = new JSONArray();
        int budgetLimit = Math.max(1, maxNodes);
        int[] attempts = new int[]{0};
        int[] success = new int[]{0};
        boolean filter = packageFilter != null && !packageFilter.isEmpty();
        if (windows != null) {
            for (AccessibilityWindowInfo window : windows) {
                if (attempts[0] >= budgetLimit) break;
                if (window == null) continue;
                AccessibilityNodeInfo root = window.getRoot();
                if (root == null) continue;
                int attemptsBefore = attempts[0];
                int successBefore = success[0];
                try {
                    int windowType = window.getType();
                    window.getLayer();
                    JSONObject pruned = buildPrunedAgentNode(root, interactiveOnly, budgetLimit,
                            attempts, success);
                    if (pruned != null) {
                        if (!filter || packageFilter.equals(pruned.optString("packageName", ""))) {
                            JSONObject item = new JSONObject();
                            item.put("windowType", windowType);
                            item.put("root", pruned);
                            result.put(item);
                        }
                    }
                } catch (Exception ignored) {
                    // 整窗构建失败：旧 dumpFullTreeForAgent 会回滚该窗计数并忽略此窗。
                    attempts[0] = attemptsBefore;
                    success[0] = successBefore;
                } finally {
                    AccessibilityNodes.recycle(root);
                }
            }
        }
        if (truncatedOut != null && truncatedOut.length > 0) {
            // 旧 phase2 prune 遍历的是 phase1 成功构建的节点集合 T_B，其预算 B 仅在 |T_B|>=B 时耗尽；
            // 正常路径 success==attempts（均为 min(N,B)），异常路径 |T_B|<=attempts 保持等价。
            truncatedOut[0] = budgetLimit - success[0] <= 0;
        }
        return result;
    }

    // 单遍剪枝节点构建：attempts 用于前序预算截断（每进入一个节点 +1，含被 keep 丢弃的节点）；
    // success 对应旧 dumpFullTreeForAgent 成功写入 T_B 的节点数（用于 truncated 判定）。
    private static JSONObject buildPrunedAgentNode(AccessibilityNodeInfo node,
                                                   boolean interactiveOnly, int budgetLimit,
                                                   int[] attempts, int[] success) {
        if (node == null || attempts[0] >= budgetLimit) return null;
        attempts[0]++;

        // 字段读取顺序与 buildAgentNodeTree 一致；异常时保留已读字段、其余保持 opt* 缺省值。
        String className = "";
        String text = "";
        String desc = "";
        String resourceId = "";
        String pkg = "";
        boolean clickable = false;
        boolean scrollable = false;
        boolean editable = false;
        Rect bounds = null;
        try {
            className = safeStr(node.getClassName());
            text = safeStr(node.getText());
            desc = safeStr(node.getContentDescription());
            resourceId = safeStr(node.getViewIdResourceName());
            pkg = safeStr(node.getPackageName());
            clickable = node.isClickable();
            scrollable = node.isScrollable();
            editable = node.isEditable();
            Rect r = new Rect();
            node.getBoundsInScreen(r);
            bounds = r;
        } catch (Exception ignored) {
        }

        // 与旧 prune 一致：先按 keep 规则计算（在递归 children 之前），再递归收集 kept 子节点。
        boolean keep = !interactiveOnly || clickable || !text.isEmpty() || !desc.isEmpty();
        JSONArray kept = new JSONArray();
        int childCount = node.getChildCount();
        if (childCount > 0) {
            for (int i = 0; i < childCount; i++) {
                if (attempts[0] >= budgetLimit) break;
                AccessibilityNodeInfo child = null;
                int childSuccessBefore = success[0];
                try {
                    child = node.getChild(i);
                    if (child != null) {
                        JSONObject cp = buildPrunedAgentNode(child, interactiveOnly, budgetLimit,
                                attempts, success);
                        if (cp != null) kept.put(cp);
                    }
                } catch (Exception ignored) {
                    // 单个子节点获取/构建失败不影响其他子节点；失败子树不计入 T_B。
                    success[0] = childSuccessBefore;
                } finally {
                    AccessibilityNodes.recycle(child);
                }
            }
        }
        // 节点在旧 phase1 已成功生成 JSON（即使随后被 prune 丢弃也计入 T_B），先记入成功计数。
        success[0]++;
        if (!keep && kept.length() == 0) return null;

        JSONObject out = new JSONObject();
        try {
            String nodeId = NodeCacheManager.generateNodeId();
            out.put("nodeId", nodeId != null ? nodeId : "");
            out.put("className", className);
            out.put("text", text);
            out.put("contentDescription", desc);
            out.put("resourceId", resourceId);
            out.put("packageName", pkg);
            out.put("clickable", clickable);
            out.put("scrollable", scrollable);
            out.put("editable", editable);
            if (bounds != null) {
                JSONObject boundsJson = new JSONObject();
                boundsJson.put("left", bounds.left);
                boundsJson.put("top", bounds.top);
                boundsJson.put("right", bounds.right);
                boundsJson.put("bottom", bounds.bottom);
                out.put("bounds", boundsJson);
            }
            if (kept.length() > 0) out.put("children", kept);
        } catch (Exception ignored) {
        }
        return out;
    }

    // 字段集合固定为 AgentUiTree 实际读取的 11 个：nodeId、children、className、text、
    // contentDescription、resourceId、packageName、clickable、scrollable、editable、bounds。
    // 插入顺序与 buildNodeTree 保持一致。
    private static JSONObject buildAgentNodeTree(AccessibilityNodeInfo node) {
        return buildAgentNodeTree(node, 0, new int[]{0});
    }

    // maxNodes <= 0 不限；否则按前序遍历计数（本节点计 1），达到上限后不再获取后续子节点。
    private static JSONObject buildAgentNodeTree(AccessibilityNodeInfo node, int maxNodes, int[] count) {
        JSONObject json = new JSONObject();
        if (node == null) return json;
        if (maxNodes > 0 && count[0] >= maxNodes) return json;
        count[0]++;

        // 提前生成 nodeId 和 children，确保即使属性读取失败，树结构也不丢失
        // 使用 generateNodeId() 替代 cacheNode()，避免将一次性导出节点缓存在全局 Map 中
        String nodeId = NodeCacheManager.generateNodeId();
        try { json.put("nodeId", nodeId != null ? nodeId : ""); } catch (Exception ignored) {}

        JSONArray children = new JSONArray();
        int childCount = node.getChildCount();
        if (childCount > 0) {
            for (int i = 0; i < childCount; i++) {
                if (maxNodes > 0 && count[0] >= maxNodes) break;
                AccessibilityNodeInfo child = null;
                try {
                    child = node.getChild(i);
                    if (child != null) {
                        children.put(buildAgentNodeTree(child, maxNodes, count));
                    }
                } catch (Exception e) {
                    // 单个子节点获取失败不影响其他子节点
                } finally {
                    AccessibilityNodes.recycle(child);
                }
            }
        }
        try { json.put("children", children); } catch (Exception ignored) {}

        try {
            json.put("className", safeStr(node.getClassName()));
            json.put("text", safeStr(node.getText()));
            json.put("contentDescription", safeStr(node.getContentDescription()));
            json.put("resourceId", safeStr(node.getViewIdResourceName()));
            json.put("packageName", safeStr(node.getPackageName()));
            json.put("clickable", node.isClickable());
            json.put("scrollable", node.isScrollable());
            json.put("editable", node.isEditable());

            Rect bounds = new Rect();
            node.getBoundsInScreen(bounds);
            JSONObject boundsJson = new JSONObject();
            boundsJson.put("left", bounds.left);
            boundsJson.put("top", bounds.top);
            boundsJson.put("right", bounds.right);
            boundsJson.put("bottom", bounds.bottom);
            json.put("bounds", boundsJson);
        } catch (Exception ignored) {}

        return json;
    }

    /**
     * 原生遍历窗口树直接生成 ui_text 的 lines（{text,package,x,y,clickable}），
     * 语义与旧 AgentUiTree.collectText(JSONObject tree) 一致：按窗口顺序从 root 递归全部节点；
     * packageName 过滤；text 为空回退 contentDescription；非空且包名匹配时输出，
     * 中心坐标取 getBoundsInScreen 的 (left+right)/2、(top+bottom)/2。
     * root 与子节点由本方法回收；windows==null 返回空数组。
     */
    public static JSONArray collectAgentText(List<AccessibilityWindowInfo> windows, String packageFilter) {
        JSONArray lines = new JSONArray();
        if (windows == null) return lines;
        for (AccessibilityWindowInfo window : windows) {
            if (window == null) continue;
            AccessibilityNodeInfo root = window.getRoot();
            if (root != null) {
                try {
                    collectAgentTextFrom(root, lines, packageFilter);
                } finally {
                    AccessibilityNodes.recycle(root);
                }
            }
        }
        return lines;
    }

    // 字段读取顺序与 buildAgentNodeTree 一致：若某属性读取抛异常，已读字段保留、
    // 后续字段按缺省值处理，对应旧 JSON 树中字段缺失时 opt* 的缺省语义。
    private static void collectAgentTextFrom(AccessibilityNodeInfo node, JSONArray out,
                                             String packageFilter) {
        if (node == null) return;

        String text = "";
        String desc = "";
        String pkg = "";
        boolean clickable = false;
        Rect bounds = null;
        try {
            node.getClassName();
            text = safeStr(node.getText());
            desc = safeStr(node.getContentDescription());
            node.getViewIdResourceName();
            pkg = safeStr(node.getPackageName());
            clickable = node.isClickable();
            node.isScrollable();
            node.isEditable();
            Rect r = new Rect();
            node.getBoundsInScreen(r);
            bounds = r;
        } catch (Exception ignored) {
        }

        String shown = !text.isEmpty() ? text : desc;
        boolean match = packageFilter == null || packageFilter.isEmpty()
                || packageFilter.equals(pkg);
        if (!shown.isEmpty() && match) {
            try {
                JSONObject o = new JSONObject();
                o.put("text", shown);
                o.put("package", pkg);
                if (bounds != null) {
                    o.put("x", (bounds.left + bounds.right) / 2);
                    o.put("y", (bounds.top + bounds.bottom) / 2);
                }
                o.put("clickable", clickable);
                out.put(o);
            } catch (Exception ignored) {
            }
        }

        int childCount = 0;
        try {
            childCount = node.getChildCount();
        } catch (Exception ignored) {
        }
        for (int i = 0; i < childCount; i++) {
            AccessibilityNodeInfo child = null;
            try {
                child = node.getChild(i);
                if (child != null) {
                    collectAgentTextFrom(child, out, packageFilter);
                }
            } catch (Exception ignored) {
                // 单个子节点获取失败不影响其他子节点
            } finally {
                AccessibilityNodes.recycle(child);
            }
        }
    }

    /**
     * 原生遍历查找包含 (px, py) 的命中节点，语义同旧 AgentUiTree.deeperNodeAt：
     * 按窗口顺序 DFS 前序访问，bounds 闭区间包含坐标时更新 best，后访问的节点覆盖先前结果
     * （实际即全树 DFS 顺序的最后一个命中节点）。命中后重新从该窗口 root 沿路径走到该节点，
     * 返回其完整 agent 节点子树 JSON（含 children）；无命中返回 null。
     * 窗口由调用方回收；本方法回收自己获取的 root/子节点/路径节点。
     */
    public static JSONObject dumpAgentNodeAt(List<AccessibilityWindowInfo> windows, int px, int py) {
        if (windows == null) return null;
        DeepestAt hit = new DeepestAt(px, py);
        for (int wi = 0; wi < windows.size(); wi++) {
            AccessibilityWindowInfo window = windows.get(wi);
            if (window == null) continue;
            AccessibilityNodeInfo root = window.getRoot();
            if (root == null) continue;
            try {
                findDeepestAt(root, 0, wi, hit);
            } finally {
                AccessibilityNodes.recycle(root);
            }
        }
        if (hit.bestDepth < 0 || hit.bestWindow < 0) return null;

        AccessibilityWindowInfo window = windows.get(hit.bestWindow);
        if (window == null) return null;
        AccessibilityNodeInfo root = null;
        AccessibilityNodeInfo cur = null;
        try {
            root = window.getRoot();
            if (root == null) return null;
            cur = root;
            for (int i = 0; i < hit.bestDepth; i++) {
                AccessibilityNodeInfo next = null;
                try {
                    next = cur.getChild(hit.bestPath[i]);
                } catch (Exception ignored) {
                }
                if (next == null) return null;
                if (cur != root) AccessibilityNodes.recycle(cur);
                cur = next;
            }
            return buildAgentNodeTree(cur);
        } catch (Exception ignored) {
            return null;
        } finally {
            if (cur != null && cur != root) AccessibilityNodes.recycle(cur);
            AccessibilityNodes.recycle(root);
        }
    }

    private static final class DeepestAt {
        final int px;
        final int py;
        final Rect bounds = new Rect();
        int[] path = new int[32];
        int[] bestPath = new int[32];
        int bestDepth = -1;
        int bestWindow = -1;

        DeepestAt(int px, int py) {
            this.px = px;
            this.py = py;
        }
    }

    // 调用方拥有 node；本方法只回收自己 getChild 得到的子节点。
    private static void findDeepestAt(AccessibilityNodeInfo node, int depth, int windowIndex,
                                      DeepestAt hit) {
        if (node == null) return;
        try {
            node.getBoundsInScreen(hit.bounds);
            if (hit.px >= hit.bounds.left && hit.px <= hit.bounds.right
                    && hit.py >= hit.bounds.top && hit.py <= hit.bounds.bottom) {
                if (depth > hit.bestPath.length - 1) {
                    hit.bestPath = Arrays.copyOf(hit.bestPath,
                            Math.max(depth + 1, hit.bestPath.length * 2));
                }
                if (depth > 0) System.arraycopy(hit.path, 0, hit.bestPath, 0, depth);
                hit.bestDepth = depth;
                hit.bestWindow = windowIndex;
            }
        } catch (Exception ignored) {
        }

        int childCount = 0;
        try {
            childCount = node.getChildCount();
        } catch (Exception ignored) {
        }
        if (childCount > 0 && depth >= hit.path.length) {
            hit.path = Arrays.copyOf(hit.path, Math.max(depth + 1, hit.path.length * 2));
        }
        for (int i = 0; i < childCount; i++) {
            AccessibilityNodeInfo child = null;
            try {
                child = node.getChild(i);
                if (child != null) {
                    hit.path[depth] = i;
                    findDeepestAt(child, depth + 1, windowIndex, hit);
                }
            } catch (Exception ignored) {
                // 单个子节点获取失败不影响其他子节点
            } finally {
                AccessibilityNodes.recycle(child);
            }
        }
    }

    /**
     * 原生遍历搜索节点，等价旧 ui_find 的 dumpAgentTree + filterTreeByPackage + findHit：
     * packageFilter 非空时只保留 root.packageName 相等的窗口；按窗口顺序 DFS 前序；
     * 以 toLowerCase(Locale.ROOT) 匹配 text/contentDescription/resourceId（exact 相等，
     * 否则 contains），命中第 index 个（index 从 0 起，<=0 视为第一个）时返回
     * {"node":节点子树, "clickable":最近可点击祖先子树}；clickable 与 node 为同一 JSONObject
     * 实例表示同一节点（节点自身可点击或路径上无可点击祖先）。无命中或 windows==null 返回 null。
     * root/子节点/命中子树构建中的临时句柄均由本方法回收。
     */
    public static JSONObject findAgentHit(List<AccessibilityWindowInfo> windows, String text,
                                          boolean exact, int index, String packageFilter) {
        if (windows == null || text == null) return null;
        AgentHitState st = new AgentHitState(text.toLowerCase(Locale.ROOT), exact, index);
        boolean filter = packageFilter != null && !packageFilter.isEmpty();
        for (AccessibilityWindowInfo window : windows) {
            if (window == null) continue;
            AccessibilityNodeInfo root = window.getRoot();
            if (root == null) continue;
            try {
                if (filter) {
                    String pkg = "";
                    try { pkg = safeStr(root.getPackageName()); } catch (Exception ignored) {}
                    if (!packageFilter.equals(pkg)) continue;
                }
                if (findAgentHitIn(root, null, st)) {
                    JSONObject result = new JSONObject();
                    try {
                        result.put("node", st.node);
                        result.put("clickable", st.clickable);
                    } catch (Exception ignored) {}
                    return result;
                }
            } finally {
                AccessibilityNodes.recycle(root);
            }
        }
        return null;
    }

    private static final class AgentHitState {
        final String target;
        final boolean exact;
        int remaining;
        JSONObject node;
        JSONObject clickable;

        AgentHitState(String target, boolean exact, int index) {
            this.target = target;
            this.exact = exact;
            this.remaining = index;
        }
    }

    // 调用方拥有 node；本方法回收自己 getChild 得到的子节点与命中子树构建中的临时子节点。
    // clickableNode 为最近可点击祖先（可能为 null），节点自身可点击时以自身替换。
    private static boolean findAgentHitIn(AccessibilityNodeInfo node,
                                          AccessibilityNodeInfo clickableNode,
                                          AgentHitState st) {
        if (node == null) return false;
        String text = "";
        String desc = "";
        String resourceId = "";
        boolean clickable = false;
        // 读取顺序与 buildAgentNodeTree 一致，异常时已读字段保留、后续按缺省值处理。
        try {
            node.getClassName();
            text = safeStr(node.getText());
            desc = safeStr(node.getContentDescription());
            resourceId = safeStr(node.getViewIdResourceName());
            clickable = node.isClickable();
        } catch (Exception ignored) {
        }
        AccessibilityNodeInfo currentClickable = clickable ? node : clickableNode;

        boolean matched = matchesAgentText(text, st)
                || matchesAgentText(desc, st)
                || matchesAgentText(resourceId, st);
        if (matched) {
            if (st.remaining <= 0) {
                JSONObject nodeJson = buildAgentNodeTree(node);
                JSONObject clickableJson;
                if (currentClickable == null || currentClickable == node) {
                    clickableJson = nodeJson;
                } else {
                    clickableJson = buildAgentNodeTree(currentClickable);
                }
                st.node = nodeJson;
                st.clickable = clickableJson;
                return true;
            }
            st.remaining--;
        }

        int childCount = 0;
        try {
            childCount = node.getChildCount();
        } catch (Exception ignored) {
        }
        for (int i = 0; i < childCount; i++) {
            AccessibilityNodeInfo child = null;
            try {
                child = node.getChild(i);
                if (child != null && findAgentHitIn(child, currentClickable, st)) {
                    return true;
                }
            } catch (Exception ignored) {
                // 单个子节点获取失败不影响其他子节点
            } finally {
                AccessibilityNodes.recycle(child);
            }
        }
        return false;
    }

    private static boolean matchesAgentText(String field, AgentHitState st) {
        String v = field.toLowerCase(Locale.ROOT);
        if (v.isEmpty()) return false;
        return st.exact ? v.equals(st.target) : v.contains(st.target);
    }

    private static String safeStr(CharSequence cs) {
        if (cs == null) return "";
        String s = cs.toString();
        return s != null ? s : "";
    }

    private static final int MAX_AI_NODES = 100;
    private static final int MAX_AI_DEPTH = 12;

    // 包内快速路径：直接拼接与 dumpAllWindows(windows).toString() 等价的 JSON 数组文本，
    // 避免为每个节点构造 JSONObject/JSONArray。字段顺序、缺省规则与 traverseForAI 一致。
    static String dumpAllWindowsJson(List<AccessibilityWindowInfo> windows) {
        StringBuilder out = new StringBuilder(256);
        out.append('[');
        int[] count = new int[]{0};
        if (windows == null) {
            out.append(']');
            return out.toString();
        }

        for (AccessibilityWindowInfo window : windows) {
            if (window == null) continue;
            if (count[0] >= MAX_AI_NODES) break;
            // Skip overlay windows (keyboard, status bar, etc.)
            if (window.getType() == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY
                    || window.getType() == AccessibilityWindowInfo.TYPE_SYSTEM) continue;
            AccessibilityNodeInfo root = window.getRoot();
            if (root != null) {
                try {
                    traverseForAIRaw(root, out, 0, count);
                } finally {
                    AccessibilityNodes.recycle(root);
                }
            }
        }
        if (count[0] >= MAX_AI_NODES) {
            if (count[0] > 0) out.append(',');
            out.append("{\"_truncated\":true,\"_note\":");
            NodeMatcher.appendJsonString(out, "节点过多，已截断到 " + MAX_AI_NODES + " 个");
            out.append('}');
        }
        out.append(']');
        return out.toString();
    }

    // 调用方拥有 node 与它的子节点；本方法不回收传入的 node。
    private static void traverseForAIRaw(AccessibilityNodeInfo node, StringBuilder out,
                                         int depth, int[] count) {
        if (node == null || count[0] >= MAX_AI_NODES || depth > MAX_AI_DEPTH) return;

        // 过滤逻辑与字段读取顺序和 traverseForAI 保持一致。
        CharSequence textCs = node.getText();
        boolean hasText = textCs != null && textCs.length() > 0;
        CharSequence descCs = node.getContentDescription();
        boolean hasDesc = descCs != null && descCs.length() > 0;
        boolean clickable = node.isClickable();
        boolean editable = node.isEditable();
        boolean isActionable = clickable || editable || node.isScrollable()
                || node.isCheckable() || node.isLongClickable();

        if (hasText || hasDesc || isActionable) {
            int start = out.length();
            try {
                if (count[0] > 0) out.append(',');
                appendActionableNodeJson(out, node, textCs, hasText, descCs, hasDesc,
                        clickable, editable);
                count[0]++;
            } catch (Exception ignored) {
                // 单个节点序列化失败不输出半截 JSON，也不计入 limit。
                out.setLength(start);
            }
        }

        int childCount = node.getChildCount();
        for (int i = 0; i < childCount && count[0] < MAX_AI_NODES; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try {
                traverseForAIRaw(child, out, depth + 1, count);
            } finally {
                AccessibilityNodes.recycle(child);
            }
        }
    }

    // 字段顺序固定为 id/class/text/desc/clickable/editable，与 traverseForAI 的 put 顺序一致。
    private static void appendActionableNodeJson(StringBuilder out, AccessibilityNodeInfo node,
                                                 CharSequence textCs, boolean hasText,
                                                 CharSequence descCs, boolean hasDesc,
                                                 boolean clickable, boolean editable) {
        out.append('{');
        boolean first = true;
        first = appendRawStringMember(out, first, "id", NodeCacheManager.cacheNode(node));
        CharSequence classNameCs = node.getClassName();
        if (classNameCs != null) {
            first = appendRawStringMember(out, first, "class", classNameCs.toString());
        }
        if (hasText) first = appendRawStringMember(out, first, "text", textCs.toString());
        if (hasDesc) first = appendRawStringMember(out, first, "desc", descCs.toString());
        if (clickable) {
            if (!first) out.append(',');
            out.append("\"clickable\":true");
            first = false;
        }
        if (editable) {
            if (!first) out.append(',');
            out.append("\"editable\":true");
            first = false;
        }
        out.append('}');
    }

    private static boolean appendRawStringMember(StringBuilder out, boolean first,
                                                 String key, String value) {
        if (value == null) return first;
        if (!first) out.append(',');
        out.append('"').append(key).append("\":");
        NodeMatcher.appendJsonString(out, value);
        return false;
    }
}
