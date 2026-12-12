package com.wumin.ai;

import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import com.wumin.logger.AppLog;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.lifecycle.Observer;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputEditText;
import com.wumin.core.AIAgentRuntime;
import com.wumin.core.AppConfig;
import com.wumin.core.PythonNavigation;
import com.wumin.core.ScriptRuntime;
import com.wumin.core.ServiceRegistry;
import com.wumin.core.ai.ChatEvent;
import com.wumin.core.ai.ChatMessage;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class ChatContentView extends LinearLayout {

    // UI 组件
    private RecyclerView recyclerChat;
    private TextInputEditText etInput;
    private MaterialButton btnSend;
    private View layoutTyping;
    private TextView tvTypingStatus;

    // 数据
    private ChatAdapter adapter;
    private final List<ChatMessage> messages = new ArrayList<>();
    private String mPendingTaskId = null;
    private final JSONArray mHistory = new JSONArray();

    // 依赖
    private AIAgentRuntime aiAgentRuntime;
    private ScriptRuntime scriptRuntime;
    private PythonNavigation pythonNavigation;
    private FloatingChatView floatingParent;
    // 观察者（用于 LiveData）
    private final Observer<ChatEvent> chatEventObserver = this::onChatEvent;
    // 主线程 Handler
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private String aiAgentId;

    // 流式渲染防抖
    private long mLastChunkTime = 0;
    private static final long CHUNK_DEBOUNCE_MS = 60;  // 每 60ms 最多刷新一次

    // 工具面板跟踪
    private final java.util.Map<String, ToolCallView> mToolPanels = new java.util.LinkedHashMap<>();

    // 对话管理
    private ChatHistoryManager historyManager;
    private String currentSessionId;

    public ChatContentView(Context context) {
        super(context);
        init(context);
    }

    public void setFloatingParent(FloatingChatView parent) {
        this.floatingParent = parent;
    }

    private void init(Context context) {
        Context themedContext = com.wumin.core.ui.ThemedContext.wrap(context);
        LayoutInflater.from(themedContext).inflate(R.layout.activity_ai_chat, this, true);

        recyclerChat = findViewById(R.id.recycler_chat);
        etInput = findViewById(R.id.et_input);
        btnSend = findViewById(R.id.btn_send);
        layoutTyping = findViewById(R.id.layout_typing);
        tvTypingStatus = findViewById(R.id.tv_typing_status);

        adapter = new ChatAdapter(messages);
        recyclerChat.setLayoutManager(new LinearLayoutManager(context));
        recyclerChat.setAdapter(adapter);

        setupInputMethod();
        setTypingVisible(false);
        updateSendButtonState();

        aiAgentRuntime = ServiceRegistry.INSTANCE.get(AIAgentRuntime.class);
        scriptRuntime = ServiceRegistry.INSTANCE.get(ScriptRuntime.class);
        pythonNavigation = ServiceRegistry.INSTANCE.get(PythonNavigation.class);

        ensureAgentRunning();
        observeChatEvents();

        // 初始化对话管理器并开启新会话
        historyManager = new ChatHistoryManager(context);
        startNewChat();
    }

    // ==================== 输入法与焦点管理 ====================

//    private void setupInputMethod() {
//        if (etInput == null) return;
//
//        etInput.setFocusable(true);
//        etInput.setFocusableInTouchMode(true);
//
//        // 1. 点击输入框时：让父窗口获取焦点 -> 自己获取焦点 -> 弹键盘
//        etInput.setOnTouchListener((v, event) -> {
//            if (event.getAction() == MotionEvent.ACTION_UP) {
//                if (floatingParent != null) {
//                    floatingParent.setWindowFocusable(true);
//                }
//                etInput.requestFocus();
//                showSoftInput();
//            }
//            return false;
//        });
//
//        // 2. 失去焦点时：通知父窗口放弃焦点
//        etInput.setOnFocusChangeListener((v, hasFocus) -> {
//            if (!hasFocus && floatingParent != null) {
//                floatingParent.setWindowFocusable(false);
//            }
//        });
//
//        // 3. 点击发送：发消息 -> 清理焦点
//        btnSend.setOnClickListener(v -> {
//            sendMessage();
//            clearInputFocus();
//        });
//    }


    public void stopAIAgent() {
        if (aiAgentRuntime == null) return;
        String targetId = aiAgentId;
        if ((targetId == null || targetId.isEmpty())) {
            targetId = aiAgentRuntime.getAIAgentScriptId();
        }
        if (targetId != null && !targetId.isEmpty()) {
            aiAgentRuntime.stopScript(targetId);
            aiAgentId = null;
        }
    }

    public void stopCurrentResponse() {
        if (mPendingTaskId == null || mPendingTaskId.isEmpty()) {
            showToast("当前没有正在执行的 AI 对话", Toast.LENGTH_SHORT);
            return;
        }
        AIAgentBridge.cancelTask(mPendingTaskId);
        String cancelledTaskId = mPendingTaskId;
        mPendingTaskId = null;
        setTypingVisible(false);
        setBtnEnabled(true);
        addMessage(new ChatMessage(ChatMessage.TYPE_SYSTEM, "已停止当前 AI 对话"));
        AppLog.i("ChatContentView", "已请求停止 AI 任务: " + cancelledTaskId);
    }

//    /**
//     * 呼出软键盘
//     */
//    private void showSoftInput() {
//        etInput.postDelayed(() -> {
//            InputMethodManager imm = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
//            if (imm != null) {
//                imm.showSoftInput(etInput, InputMethodManager.SHOW_IMPLICIT);
//            }
//        }, 100); // 稍微延迟，等待 WindowManager 更新 LayoutParams 生效
//    }

    /**
     * 外部调用：收起键盘并清理焦点（例如按下返回键时）
     */
    public void clearInputFocus() {
        InputMethodManager imm = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(etInput.getWindowToken(), 0);
        }
        etInput.clearFocus();
        if (floatingParent != null) {
            floatingParent.setWindowFocusable(false);
        }
    }

    /**
     * 确保 AI Agent 进程已启动
     */
    private void ensureAgentRunning() {
        if (aiAgentRuntime == null) {
            showToast("AIAgentRuntime 未注册", Toast.LENGTH_SHORT);
            return;
        }
        if (aiAgentRuntime.isAIAgentRunning()) {
            aiAgentId = aiAgentRuntime.getAIAgentScriptId();
            return;
        }
        if (pythonNavigation == null) {
            showToast("PythonNavigation 未注册", Toast.LENGTH_SHORT);
            return;
        }

        String agentPath = new File(getContext().getFilesDir(),
                "usr/lib/python3.14/wumin_ai/ai_agent.py").getAbsolutePath();
        if (!new File(agentPath).exists()) {
            showToast("Agent 脚本不存在: " + agentPath, Toast.LENGTH_LONG);
            return;
        }

        aiAgentId = aiAgentRuntime.ensureAIAgent(pythonNavigation, agentPath);
    }

    /**
     * 开始监听聊天事件
     */
    private void observeChatEvents() {
        if (aiAgentRuntime != null) {
            // Prevent duplicate observers if recreated (e.g., orientation change)
            stopObserving();
            aiAgentRuntime.getChatEventLive().observeForever(chatEventObserver);
        }
    }

    /**
     * 停止监听（在视图销毁时调用）
     */
    private void stopObserving() {
        if (aiAgentRuntime != null) {
            aiAgentRuntime.getChatEventLive().removeObserver(chatEventObserver);
        }
    }


    private void onChatEvent(ChatEvent event) {
        if (event.taskId != null && !event.taskId.equals(mPendingTaskId)) return;

        switch (event.type) {
            case STATUS:
                setTypingVisible(true);
                if (event.text != null) {
                    tvTypingStatus.setText(event.text);
                    handleToolStatus(event.text, event.extra);
                }
                break;

            case CHUNK:
                // Debounce: reduce RecyclerView updates during rapid streaming
                long now = System.currentTimeMillis();
                if (now - mLastChunkTime < CHUNK_DEBOUNCE_MS) {
                    // Accumulate text silently — next non-debounced chunk will flush it
                    ChatMessage lastForDebounce = getLastMessage();
                    if (lastForDebounce != null && lastForDebounce.getType() == ChatMessage.TYPE_AI) {
                        lastForDebounce.appendContent(event.text);
                    } else {
                        // No AI message yet (e.g., tool panel was just inserted) —
                        // create one now so the text isn't lost
                        ChatMessage newAi = new ChatMessage(ChatMessage.TYPE_AI, event.text);
                        messages.add(newAi);
                        int pos = messages.size() - 1;
                        adapter.notifyItemInserted(pos);
                        recyclerChat.post(() -> recyclerChat.scrollToPosition(pos));
                    }
                    break;
                }
                mLastChunkTime = now;

                ChatMessage lastMsg = getLastMessage();
                if (lastMsg == null || lastMsg.getType() != ChatMessage.TYPE_AI) {
                    // First AI reply chunk — create new message
                    // Flush any text accumulated during debounce by creating fresh
                    ChatMessage newAi = new ChatMessage(ChatMessage.TYPE_AI, event.text);
                    messages.add(newAi);
                    int pos = messages.size() - 1;
                    adapter.notifyItemInserted(pos);
                    recyclerChat.post(() -> recyclerChat.scrollToPosition(pos));
                } else {
                    // Existing AI message — append and do lightweight payload refresh
                    lastMsg.appendContent(event.text);
                    adapter.notifyItemChanged(messages.size() - 1, "content");
                }
                break;

            case RESULT:
                setTypingVisible(false);
                mPendingTaskId = null;
                setBtnEnabled(true);

                String finalText = event.text;
                String toolsUsed = event.toolsUsed;
                ChatMessage lastAi = getLastMessage();

                if (lastAi != null && lastAi.getType() == ChatMessage.TYPE_AI) {
                    // 已有 AI 消息（通常是流式累计的），补全最终内容并附加工具痕迹
                    if (finalText != null && !finalText.isEmpty()) {
                        // 如果 Agent 在流式结束后又发了完整文本，追加到现有内容后
                        lastAi.appendContent(finalText);
                    }
                    String formatted = formatAiResponse(lastAi.getContent(), toolsUsed);
                    lastAi.setContent(formatted);
                    adapter.notifyItemChanged(messages.size() - 1, "content");
                } else {
                    // 没有 AI 消息（例如非流式直接返回结果）
                    String formatted = formatAiResponse(finalText != null ? finalText : "", toolsUsed);
                    addMessage(new ChatMessage(ChatMessage.TYPE_AI, formatted));
                }
                appendHistory("assistant", finalText != null ? finalText : "");

                // ⚡️ 保存 AI 最终消息到本地
                if (historyManager != null) {
                    ChatMessage lastAi_ = getLastMessage();
                    if (lastAi_ != null) historyManager.saveMessage(currentSessionId, lastAi_);
                }

                break;

            case RUN_SCRIPT:
                AppLog.e("onChatEvent", "RUN_SCRIPT");
                confirmRunScript(event.text);
                break;

            case PLAN:
                handlePlanEvent(event);
                break;

            case CHOICE:
                handleChoiceEvent(event);
                break;

            case TODO:
                // Todo 更新: 可显示系统消息
                if (event.text != null && !event.text.isEmpty()) {
                    addMessage(new ChatMessage(ChatMessage.TYPE_SYSTEM, event.text));
                }
                break;

            case TOOL_HISTORY:
                // 工具交互历史：将 tool_calls + tool 结果注入 mHistory 并持久化
                handleToolHistory(event);
                break;

            case TOOL_CONFIRM:
                handleToolConfirmEvent(event);
                break;

            case INTERRUPT:
                setTypingVisible(false);
                mPendingTaskId = null;
                setBtnEnabled(true);
                addMessage(new ChatMessage(ChatMessage.TYPE_SYSTEM, "AI 对话已中断"));
                break;
        }
    }

    /**
     * 获取最后一条消息（新增方法）
     */
    private ChatMessage getLastMessage() {
        if (messages.isEmpty()) return null;
        return messages.get(messages.size() - 1);
    }

    /**
     * 发送消息
     */
    private void sendMessage() {

        if (scriptRuntime == null || !scriptRuntime.isRunning(aiAgentId)) {
            showToast("AI 进程已经停止运行！", Toast.LENGTH_SHORT);
            setBtnEnabled(false);
            return;
        }
        String text = etInput.getText() != null ? etInput.getText().toString().trim() : "";
        if (text.isEmpty()) return;

        if (mPendingTaskId != null) {
            showToast("AI 正在忙碌...", Toast.LENGTH_SHORT);
            return;
        }

        addMessage(new ChatMessage(ChatMessage.TYPE_USER, text));
        etInput.setText("");

        // ⚡️ 保存用户消息到本地
        if (historyManager != null) {
            historyManager.saveMessage(currentSessionId, getLastMessage());
        }

        mPendingTaskId = UUID.randomUUID().toString();
        setTypingVisible(true);
        if (tvTypingStatus != null) tvTypingStatus.setText("正在思考...");
        setBtnEnabled(true);

        appendHistory("user", text);
        if (aiAgentRuntime != null) {
            aiAgentRuntime.sendTaskToAI(mPendingTaskId, text, mHistory.toString());
        }
    }

    public void addMessage(ChatMessage msg) {
        messages.add(msg);
        adapter.notifyItemInserted(messages.size() - 1);
        // 延迟滚动，避免与插入动画冲突
        recyclerChat.post(() -> recyclerChat.scrollToPosition(messages.size() - 1));
    }

    /**
     * 处理工具交互历史：解析 tool_history JSON，注入 mHistory 并持久化。
     */
    private void handleToolHistory(ChatEvent event) {
        if (event.extra == null || event.extra.isEmpty()) return;
        try {
            JSONArray toolMsgs = new JSONArray(event.extra);
            for (int i = 0; i < toolMsgs.length(); i++) {
                JSONObject msg = toolMsgs.getJSONObject(i);
                String role = msg.optString("role", "");
                String content = msg.optString("content", "");

                if (role.equals("assistant") && msg.has("tool_calls")) {
                    // Assistant 带 tool_calls → 注入 mHistory（供下轮 LLM 上下文）
                    appendHistory("assistant", content, msg.optJSONArray("tool_calls"));
                    // 不额外保存到 historyManager——工具面板已由 handleToolStatus 管理
                } else if (role.equals("tool")) {
                    // Tool 结果消息 → 注入 mHistory
                    String toolCallId = msg.optString("tool_call_id", "");
                    appendHistory("tool", content, null, toolCallId);
                    // 不额外保存——工具结果已在 handleToolStatus 中作为系统消息保存
                }
            }
        } catch (Exception e) {
            AppLog.e("ChatContentView", "handleToolHistory error", e);
        }
    }

    /**
     * 维护对话历史（纯文本版）
     */
    private void appendHistory(String role, String content) {
        appendHistory(role, content, null, null);
    }

    /**
     * 维护对话历史（支持 tool_calls / tool_call_id）
     */
    private void appendHistory(String role, String content, JSONArray toolCalls) {
        appendHistory(role, content, toolCalls, null);
    }

    private void appendHistory(String role, String content, JSONArray toolCalls, String toolCallId) {
        try {
            JSONObject entry = new JSONObject();
            entry.put("role", role);
            entry.put("content", content != null ? content : "");
            if (toolCalls != null && toolCalls.length() > 0) {
                entry.put("tool_calls", toolCalls);
            }
            if (toolCallId != null && !toolCallId.isEmpty()) {
                entry.put("tool_call_id", toolCallId);
            }
            mHistory.put(entry);
            if (mHistory.length() > 40) mHistory.remove(0);
        } catch (Exception ignored) {
        }
    }

    /**
     * 控制打字指示器
     */
    private void setTypingVisible(boolean visible) {
        if (layoutTyping != null) {
            layoutTyping.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
    }

    /**
     * 启用/禁用发送按钮
     */
    private void setBtnEnabled(boolean enabled) {
        if (btnSend != null) {
            btnSend.setEnabled(enabled);
            updateSendButtonState();
        }
    }

    private void updateSendButtonState() {
        if (btnSend == null) return;
        if (mPendingTaskId != null) {
            btnSend.setIconResource(R.drawable.ai_ic_stop);
            btnSend.setContentDescription("停止当前回复");
        } else {
            btnSend.setIconResource(R.drawable.ai_ic_add);
            btnSend.setContentDescription("发送");
        }
    }

    // 同时修改 formatAiResponse 方法，使其支持空文本
    private String formatAiResponse(String rawText, String toolsJson) {
        StringBuilder sb = new StringBuilder(rawText != null ? rawText : "");
        if (toolsJson != null && !toolsJson.isEmpty() && !toolsJson.equals("[]")) {
            sb.append("\n\n---\n💡 Agent 执行踪迹");
            try {
                JSONArray arr = new JSONArray(toolsJson);
                for (int i = 0; i < arr.length(); i++) {
                    String tool = arr.getString(i);
                    String icon = getToolIcon(tool);
                    sb.append("\n").append(icon).append(" ").append(tool);
                }
            } catch (Exception e) {
                sb.append("\n(工具记录解析错误)");
            }
        }
        return sb.toString();
    }

    /**
     * Handle tool execution status — create/update collapsible tool panels.
     *
     * v3: extra JSON contains structured metadata: {tool_call_id, tool_name, params, duration, result}
     *   tool_call_id provides a unique key, solving the "same tool called twice" problem.
     *   Falls back to tool_name as key for legacy (no-extra) messages.
     *
     * Status text formats:
     *   "[Tool] ▶ tool_name(params)"       — start (extra: {tool_call_id, params})
     *   "[Tool] ✓ tool_name (dur) → res"   — done  (extra: {tool_call_id, duration, result})
     *   "[Tool] ❌ tool_name failed"       — fail
     *   "🔧 …" / "✅ …" / "❌ …"           — legacy
     */
    private void handleToolStatus(String text, String extraJson) {
        if (text == null) return;

        // ── Parse extra JSON for structured metadata (new v3 format) ──
        String extraToolCallId = null;
        String extraToolName = null;
        String extraParams = null;
        String extraDuration = null;
        String extraResult = null;
        if (extraJson != null && !extraJson.isEmpty()) {
            try {
                JSONObject extra = new JSONObject(extraJson);
                extraToolCallId = extra.optString("tool_call_id", "");
                if (extraToolCallId.isEmpty()) extraToolCallId = null;
                extraToolName = extra.optString("tool_name", "");
                if (extraToolName.isEmpty()) extraToolName = null;
                extraParams = extra.optString("params", "");
                if (extraParams.isEmpty()) extraParams = null;
                extraDuration = extra.optString("duration", "");
                if (extraDuration.isEmpty()) extraDuration = null;
                extraResult = extra.optString("result", "");
                if (extraResult.isEmpty()) extraResult = null;
            } catch (Exception ignored) {}
        }

        // -- Pattern 1: "[Tool] ▶ name(params)" start / "[Tool] ✓ name (dur) → result" done --
        if (text.startsWith("[Tool]") || text.startsWith("[tool]")) {
            boolean isDone = text.contains("✓") || text.contains("✔") || text.contains("✅") || text.contains("→");
            boolean isFail = text.contains("❌") || text.contains("✘") || text.contains("✗");
            boolean isStart = !isDone && !isFail && (text.contains("▶") || text.contains("▷"));

            String toolName = "";
            String remaining = text;
            int bracketEnd = remaining.indexOf("]");
            if (bracketEnd >= 0) remaining = remaining.substring(bracketEnd + 1).trim();

            // Strip marker symbols
            String[] markers = {"▶", "▷", "✅", "❌", "✔", "✘", "✓", "✗"};
            for (String m : markers) {
                int idx = remaining.indexOf(m);
                if (idx >= 0) { remaining = remaining.substring(idx + m.length()).trim(); break; }
            }

            // Extract tool name (before first paren or arrow)
            int parenIdx = remaining.indexOf("(");
            int arrowIdx = remaining.indexOf("→");
            int nameEnd = remaining.length();
            if (parenIdx >= 0) nameEnd = Math.min(nameEnd, parenIdx);
            if (arrowIdx >= 0) nameEnd = Math.min(nameEnd, arrowIdx);
            toolName = remaining.substring(0, nameEnd).trim();

            // Prefer tool_name from extra JSON (more reliable than text parsing)
            if (extraToolName != null) toolName = extraToolName;
            if (toolName.isEmpty()) return;

            // ── Map key: prefer unique tool_call_id; fall back to tool_name (legacy) ──
            String mapKey = (extraToolCallId != null) ? extraToolCallId : toolName;

            // Extract inline content from "(...)" — params (start) or duration (done)
            String inlineContent = "";
            if (parenIdx >= 0) {
                int closeIdx = remaining.indexOf(")", parenIdx);
                if (closeIdx >= 0) inlineContent = remaining.substring(parenIdx + 1, closeIdx).trim();
            }

            // Extract result after "→"
            String resultFromText = "";
            if (arrowIdx >= 0) {
                resultFromText = remaining.substring(arrowIdx + 1).trim();
            }

            if (isStart) {
                // Tool start — create or reuse panel
                ToolCallView panel = mToolPanels.get(mapKey);
                if (panel == null) {
                    panel = new ToolCallView(getContext());
                }
                // else: completion arrived first (race) — reuse existing panel

                panel.setTool(toolName, ToolCallView.iconFor(toolName));
                // Don't overwrite "完成" with "执行中..." if completion arrived first
                String curStatus = panel.getCurrentStatus();
                if (curStatus == null || !curStatus.contains("完成")) {
                    panel.setStatus("执行中...");
                }

                // Set params: prefer extra JSON, fall back to inline content
                String paramsToSet = (extraParams != null) ? extraParams : inlineContent;
                if (paramsToSet != null && !paramsToSet.isEmpty() && !"{}".equals(paramsToSet)) {
                    panel.setParams(paramsToSet);
                }

                addOrUpdateToolPanel(mapKey, panel);
            } else {
                // Tool completion
                ToolCallView panel = mToolPanels.get(mapKey);
                if (panel == null) {
                    // No start message (parallel or completion-before-start) — create panel now
                    panel = new ToolCallView(getContext());
                    panel.setTool(toolName, ToolCallView.iconFor(toolName));
                    addOrUpdateToolPanel(mapKey, panel);
                }
                panel.setStatus(isFail ? "❌ 失败" : "✅ 完成");

                // Duration: prefer extra, fall back to inline
                String durToSet = (extraDuration != null) ? extraDuration : inlineContent;
                if (durToSet != null && !durToSet.isEmpty()) panel.setDuration(durToSet);

                // Result: prefer extra, fall back to text after →
                String resToSet = (extraResult != null) ? extraResult : resultFromText;
                if (resToSet != null && !resToSet.isEmpty()) panel.setResult(resToSet);

                // Save tool completion as system message for history
                if (historyManager != null) {
                    StringBuilder sb = new StringBuilder();
                    sb.append(ToolCallView.iconFor(toolName)).append(" ").append(toolName);
                    sb.append(" → ").append(isFail ? "❌" : "✅");
                    if (durToSet != null && !durToSet.isEmpty()) sb.append(" (").append(durToSet).append(")");
                    if (resToSet != null && !resToSet.isEmpty()) {
                        String r = resToSet.length() > 200 ? resToSet.substring(0, 200) + "…" : resToSet;
                        sb.append("\n").append(r);
                    }
                    ChatMessage toolMsg = new ChatMessage(ChatMessage.TYPE_SYSTEM, sb.toString());
                    toolMsg.setTag("tool_call");
                    historyManager.saveMessage(currentSessionId, toolMsg);
                }
            }
            return;
        }


        // Pattern 2: legacy format (no extra JSON in old broadcasts)
        boolean isStart = text.startsWith("🔧");
        boolean isDone = text.startsWith("✅") || text.startsWith("❌");
        if (!isStart && !isDone) return;

        String toolName = "";
        if (text.contains(": ")) {
            toolName = text.substring(text.lastIndexOf(": ") + 2).trim();
        } else if (text.contains("：")) {
            toolName = text.substring(text.lastIndexOf("：") + 1).trim();
        }

        // Legacy: use tool_name as map key (no tool_call_id available)
        if (isStart && !toolName.isEmpty()) {
            ToolCallView panel = mToolPanels.get(toolName);
            if (panel == null) {
                panel = new ToolCallView(getContext());
            }
            panel.setTool(toolName, ToolCallView.iconFor(toolName));
            String curStatus = panel.getCurrentStatus();
            if (curStatus == null || !curStatus.contains("完成")) {
                panel.setStatus("执行中...");
            }
            if (extraJson != null) {
                try {
                    JSONObject extra = new JSONObject(extraJson);
                    String params = extra.optString("params", "");
                    if (!params.isEmpty()) panel.setParams(params);
                } catch (Exception ignored) {}
            }
            addOrUpdateToolPanel(toolName, panel);
        } else if (isDone && !toolName.isEmpty()) {
            ToolCallView panel = mToolPanels.get(toolName);
            if (panel != null) {
                boolean ok = text.startsWith("✅");
                panel.setStatus(ok ? "完成" : "失败");
                if (extraJson != null) {
                    try {
                        JSONObject extra = new JSONObject(extraJson);
                        String result = extra.optString("result", "");
                        if (!result.isEmpty()) panel.setResult(result);
                    } catch (Exception ignored) {}
                }
            }
        }
    }

    /** Add a tool panel as a chat message, or update if key already exists.
     * Key is tool_call_id (new format) or tool_name (legacy fallback). */
    private void addOrUpdateToolPanel(String mapKey, ToolCallView panel) {
        if (mToolPanels.containsKey(mapKey)) {
            mToolPanels.put(mapKey, panel);
            for (int i = messages.size() - 1; i >= 0; i--) {
                ChatMessage msg = messages.get(i);
                if ("tool_call".equals(msg.getTag()) && mapKey.equals(msg.getExtra())) {
                    msg.setCustomView(panel);
                    adapter.notifyItemChanged(i);
                    return;
                }
            }
            return;
        }
        // New panel — add to map and RecyclerView
        mToolPanels.put(mapKey, panel);

        ChatMessage msg = new ChatMessage(ChatMessage.TYPE_SYSTEM, "");
        msg.setTag("tool_call");
        msg.setExtra(mapKey);
        msg.setCustomView(panel);
        messages.add(msg);
        adapter.notifyItemInserted(messages.size() - 1);
        recyclerChat.post(() -> recyclerChat.scrollToPosition(messages.size() - 1));
    }

    /** Clear tool panels on conversation reset. */
    private void clearToolPanels() {
        mToolPanels.clear();
    }

    private String getToolIcon(String toolName) {
        if (toolName.contains("file")) return "📝";
        if (toolName.contains("script")) return "🚀";
        if (toolName.contains("log")) return "📋";
        if (toolName.contains("eval")) return "🔢";
        return "🛠️";
    }

    private void confirmRunScript(String filePath) {
        // 规范化路径：如果传入的是相对路径或仅有文件名，拼接脚本目录
        String resolvedPath = filePath;
        if (resolvedPath == null || resolvedPath.isEmpty()) return;
        File f = new File(resolvedPath);
        if (!f.isAbsolute()) {
            resolvedPath = new File(AIAgentBridge.getScriptsDir(), resolvedPath).getAbsolutePath();
        }
        final String runPath = resolvedPath;
        String fileName = new File(runPath).getName();

        android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(getContext())
                .setTitle("🛡️ 安全授权")
                .setMessage("AI 请求运行脚本：\n" + fileName + "\n\n路径：" + runPath)
                .setPositiveButton("允许", (d, w) -> {
                    if (pythonNavigation != null) {
                        AppLog.e("confirmRunScript", runPath);
                        if (scriptRuntime != null) {
                            scriptRuntime.runScript(runPath, false);
                        }
                        addMessage(new ChatMessage(ChatMessage.TYPE_AI, "▶️ 已启动脚本：" + fileName));
                    }
                })
                .setNegativeButton("拒绝", null)
                .create();
        setDialogOverlayFlag(dialog);
        dialog.show();
    }

    // ==================== Plan / Choice / Todo 事件处理 ====================

    /**
     * 处理 Plan 审批事件 —— 显示计划卡片并等待用户决策
     */
    private void handlePlanEvent(ChatEvent event) {
        if (event.extra == null) return;

        try {
            JSONObject extra = new JSONObject(event.extra);
            String confirmType = extra.optString("confirm_type", "");
            String planId = extra.optString("plan_id", "");
            String summary = extra.optString("summary", "AI 执行计划");
            String planText = extra.optString("plan_text", event.text != null ? event.text : "");

            if (!"plan_approval".equals(confirmType)) return;

            // 显示系统消息
            addMessage(new ChatMessage(ChatMessage.TYPE_SYSTEM, "📋 AI 提交了一个执行计划，等待审批..."));

            // 构建计划展示视图
            LinearLayout planLayout = new LinearLayout(getContext());
            planLayout.setOrientation(LinearLayout.VERTICAL);
            planLayout.setPadding(30, 20, 30, 20);

            TextView tvTitle = new TextView(getContext());
            tvTitle.setText("📋 " + summary);
            tvTitle.setTextSize(16f);
            tvTitle.setTextColor(themeColor("colorOnSurface", 0xFF333333));
            tvTitle.setPadding(0, 0, 0, 10);
            planLayout.addView(tvTitle);

            // 计划正文（可滚动）
            TextView tvPlan = new TextView(getContext());
            tvPlan.setText(planText);
            tvPlan.setTextSize(13f);
            tvPlan.setTextColor(themeColor("colorOnSurfaceVariant", 0xFF555555));
            tvPlan.setMaxHeight(600);
            planLayout.addView(tvPlan);

            android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(getContext())
                    .setTitle("📋 执行计划审批")
                    .setView(planLayout)
                    .setPositiveButton("✅ 批准", (d, w) -> {
                        pushDecision("plan_decision", "approve", planId, "", "");
                        addMessage(new ChatMessage(ChatMessage.TYPE_SYSTEM, "✅ 计划已批准，AI 开始执行..."));
                    })
                    .setNeutralButton("🔄 修改", (d, w) -> {
                        showRefineDialog(planId);
                    })
                    .setNegativeButton("❌ 取消", (d, w) -> {
                        pushDecision("plan_decision", "cancel", planId, "", "");
                        addMessage(new ChatMessage(ChatMessage.TYPE_SYSTEM, "❌ 计划已取消"));
                    })
                    .setCancelable(false)
                    .create();
            setDialogOverlayFlag(dialog);
            dialog.show();

        } catch (Exception e) {
            AppLog.e("ChatContentView", "handlePlanEvent error", e);
        }
    }

    /**
     * 显示修改反馈对话框
     */
    private void showRefineDialog(String planId) {
        android.widget.EditText input = new android.widget.EditText(getContext());
        input.setHint("请输入修改建议（可选）");
        input.setMinLines(2);

        android.widget.FrameLayout container = new android.widget.FrameLayout(getContext());
        android.widget.FrameLayout.LayoutParams params = new android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(50, 20, 50, 0);
        input.setLayoutParams(params);
        container.addView(input);

        android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(getContext())
                .setTitle("🔄 修改建议")
                .setView(container)
                .setPositiveButton("提交", (d, w) -> {
                    String feedback = input.getText().toString().trim();
                    pushDecision("plan_decision", "refine", planId, feedback, "");
                    addMessage(new ChatMessage(ChatMessage.TYPE_SYSTEM,
                            "🔄 修改建议已提交" + (feedback.isEmpty() ? "" : ": " + feedback)));
                })
                .setNegativeButton("取消", null)
                .create();
        setDialogOverlayFlag(dialog);
        dialog.show();

        input.postDelayed(() -> {
            input.requestFocus();
            InputMethodManager imm = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.showSoftInput(input, 0);
        }, 200);
    }

    /**
     * 处理 Choice 选择事件
     */
    private void handleChoiceEvent(ChatEvent event) {
        if (event.extra == null) return;

        try {
            JSONObject extra = new JSONObject(event.extra);
            String question = extra.optString("question", event.text != null ? event.text : "");
            JSONArray options = extra.optJSONArray("options");
            boolean allowCustom = extra.optBoolean("allow_custom", false);

            if (options == null || options.length() == 0) return;

            // 构建选项列表
            List<String> optionLabels = new ArrayList<>();
            final List<String> optionIds = new ArrayList<>();

            for (int i = 0; i < options.length(); i++) {
                JSONObject opt = options.getJSONObject(i);
                String id = opt.optString("id", String.valueOf(i));
                String title = opt.optString("title", id);
                String summary = opt.optString("summary", "");
                optionIds.add(id);
                String label = title;
                if (!summary.isEmpty()) label += "\n  " + summary;
                optionLabels.add(label);
            }

            String[] items = optionLabels.toArray(new String[0]);

            android.app.AlertDialog.Builder builder = new android.app.AlertDialog.Builder(getContext())
                    .setTitle("🤔 " + question)
                    .setItems(items, (d, which) -> {
                        String selected = optionIds.get(which);
                        pushDecision("choice_decision", selected, "", "",
                                optionLabels.get(which));
                        addMessage(new ChatMessage(ChatMessage.TYPE_SYSTEM,
                                "✅ 已选择: " + optionLabels.get(which).replace("\n  ", " — ")));
                    })
                    .setCancelable(false);

            if (allowCustom) {
                builder.setNeutralButton("📝 自定义输入", (d, w) -> {
                    showCustomChoiceDialog(question);
                });
            }

            builder.setNegativeButton("取消", (d, w) -> {
                pushDecision("choice_decision", "cancel", "", "", "取消");
                addMessage(new ChatMessage(ChatMessage.TYPE_SYSTEM, "❌ 选择已取消"));
            });

            android.app.AlertDialog dialog = builder.create();
            setDialogOverlayFlag(dialog);
            dialog.show();

        } catch (Exception e) {
            AppLog.e("ChatContentView", "handleChoiceEvent error", e);
        }
    }

    private void handleToolConfirmEvent(ChatEvent event) {
        try {
            JSONObject extra = event.extra != null ? new JSONObject(event.extra) : new JSONObject();
            String toolCallId = extra.optString("tool_call_id", "");
            String toolName = extra.optString("tool_name", "工具");
            String risk = extra.optString("risk", "需要授权");
            String params = extra.optString("params", "{}");

            LinearLayout content = new LinearLayout(getContext());
            content.setOrientation(LinearLayout.VERTICAL);
            int pad = (int) (16 * getResources().getDisplayMetrics().density);
            content.setPadding(pad, pad / 2, pad, 0);

            TextView tvRisk = new TextView(getContext());
            tvRisk.setText(risk);
            tvRisk.setTextColor(themeColor("colorOnSurface", 0xFF333333));
            tvRisk.setTextSize(14f);
            content.addView(tvRisk);

            TextView tvParams = new TextView(getContext());
            tvParams.setText(params);
            tvParams.setTextColor(themeColor("colorOnSurfaceVariant", 0xFF666666));
            tvParams.setTextSize(12f);
            tvParams.setMaxLines(8);
            tvParams.setPadding(0, pad / 2, 0, 0);
            content.addView(tvParams);

            android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(getContext())
                    .setTitle("授权 AI 执行：" + toolName)
                    .setView(content)
                    .setPositiveButton("允许本次", (d, w) -> {
                        pushToolDecision(toolCallId, toolName, true, "once");
                        addMessage(new ChatMessage(ChatMessage.TYPE_SYSTEM,
                                "已授权执行工具：" + toolName));
                    })
                    .setNeutralButton("本次对话允许", (d, w) -> {
                        pushToolDecision(toolCallId, toolName, true, "session");
                        addMessage(new ChatMessage(ChatMessage.TYPE_SYSTEM,
                                "本次对话已允许工具：" + toolName));
                    })
                    .setNegativeButton("拒绝", (d, w) -> {
                        pushToolDecision(toolCallId, toolName, false, "deny");
                        addMessage(new ChatMessage(ChatMessage.TYPE_SYSTEM,
                                "已拒绝执行工具：" + toolName));
                    })
                    .setCancelable(false)
                    .create();
            setDialogOverlayFlag(dialog);
            dialog.show();
        } catch (Exception e) {
            AppLog.e("ChatContentView", "handleToolConfirmEvent error", e);
        }
    }

    /**
     * 自定义输入选择
     */
    private void showCustomChoiceDialog(String question) {
        android.widget.EditText input = new android.widget.EditText(getContext());
        input.setHint("请输入你的选择...");

        android.widget.FrameLayout container = new android.widget.FrameLayout(getContext());
        android.widget.FrameLayout.LayoutParams params = new android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(50, 20, 50, 0);
        input.setLayoutParams(params);
        container.addView(input);

        android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(getContext())
                .setTitle("📝 " + question)
                .setView(container)
                .setPositiveButton("确定", (d, w) -> {
                    String customText = input.getText().toString().trim();
                    if (!customText.isEmpty()) {
                        pushDecision("choice_decision", "custom", "", "", customText);
                        addMessage(new ChatMessage(ChatMessage.TYPE_SYSTEM,
                                "✅ 自定义输入: " + customText));
                    }
                })
                .setNegativeButton("取消", null)
                .create();
        setDialogOverlayFlag(dialog);
        dialog.show();
    }

    /**
     * 将用户决策推送给 AI Agent
     */
    private void pushDecision(String type, String action, String planId,
                              String feedback, String choiceText) {
        if (aiAgentRuntime == null) return;

        try {
            JSONObject decision = new JSONObject();
            decision.put("type", type);

            if ("plan_decision".equals(type)) {
                decision.put("action", action);
                decision.put("plan_id", planId);
                decision.put("feedback", feedback);
            } else if ("choice_decision".equals(type)) {
                decision.put("selected", action);
                decision.put("custom_text", choiceText);
            }

            String decisionJson = decision.toString();
            String decisionId = UUID.randomUUID().toString();

            AppLog.i("ChatContentView", "推送决策: " + decisionJson);
            aiAgentRuntime.sendTaskToAI(decisionId, decisionJson, "[]");

        } catch (Exception e) {
            AppLog.e("ChatContentView", "pushDecision error", e);
        }
    }

    private void pushToolDecision(String toolCallId, String toolName, boolean approved, String scope) {
        if (aiAgentRuntime == null) return;

        try {
            JSONObject decision = new JSONObject();
            decision.put("type", "tool_decision");
            decision.put("tool_call_id", toolCallId);
            decision.put("tool_name", toolName);
            decision.put("approved", approved);
            decision.put("scope", scope);

            String decisionId = UUID.randomUUID().toString();
            AppLog.i("ChatContentView", "推送工具授权: " + decision);
            aiAgentRuntime.sendTaskToAI(decisionId, decision.toString(), "[]");
        } catch (Exception e) {
            AppLog.e("ChatContentView", "pushToolDecision error", e);
        }
    }

    // ==================== 对话管理核心方法 ====================

    /**
     * 新建对话
     */
    public void startNewChat() {
        if (historyManager == null) return;
        currentSessionId = historyManager.createNewSession();
        messages.clear();
        clearToolPanels();
        adapter.notifyDataSetChanged();

        // 清空发给 Python 的记忆
        while(mHistory.length() > 0) {
            mHistory.remove(0);
        }

        addMessage(new ChatMessage(ChatMessage.TYPE_SYSTEM, "✨ 已开启新对话"));
    }

    /**
     * 加载历史对话
     */
    public void loadChat(String sessionId) {
        currentSessionId = sessionId;
        messages.clear();
        clearToolPanels();

        while(mHistory.length() > 0) {
            mHistory.remove(0);
        }

        // Replace adapter to discard any stale RecyclerView state
        adapter = new ChatAdapter(messages);
        recyclerChat.setAdapter(adapter);

        try {
            JSONArray history = historyManager.loadSession(sessionId);
            for (int i = 0; i < history.length(); i++) {
                JSONObject obj = history.getJSONObject(i);
                int type = obj.getInt("type");
                String content = obj.getString("content");

                ChatMessage msg = new ChatMessage(type, content);
                String tag = obj.optString("tag", "");
                if (!tag.isEmpty()) {
                    msg.setTag(tag);
                }
                messages.add(msg);

                if (type == ChatMessage.TYPE_USER || type == ChatMessage.TYPE_AI) {
                    appendHistory(obj.getString("role"), content);
                }
            }
            adapter.notifyDataSetChanged();
            if (!messages.isEmpty()) {
                recyclerChat.scrollToPosition(messages.size() - 1);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

// ==================== 历史对话与管理 ====================

    /**
     * 弹出历史记录悬浮框 (支持单击加载、长按管理)
     */
    /** Show AI memory management dialog — merges VectorStore (SQLite) + AIMemoryStore (file). */
    public void showMemoryManager() {
        // 合并两个来源的数据
        JSONArray memories = new JSONArray();

        // 1. 向量存储 (smart_remember)
        String rawVector = com.wumin.ai.AIAgentBridge.listAllMemories();
        try {
            JSONArray vecArr = new JSONArray(rawVector);
            for (int i = 0; i < vecArr.length(); i++) {
                JSONObject m = vecArr.getJSONObject(i);
                m.put("_source", "vector");
                memories.put(m);
            }
        } catch (Exception ignored) {}

        // 2. 文件存储 (remember)
        String rawFile = com.wumin.ai.AIAgentBridge.listAllFileMemories();
        try {
            JSONArray fileArr = new JSONArray(rawFile);
            for (int i = 0; i < fileArr.length(); i++) {
                JSONObject m = fileArr.getJSONObject(i);
                m.put("_source", "file");
                memories.put(m);
            }
        } catch (Exception ignored) {}

        if (memories.length() == 0) {
            showToast("暂无 AI 学习记录", Toast.LENGTH_SHORT);
            return;
        }

        // Build display items
        java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA);
        String[] items = new String[memories.length()];
        final String[] ids = new String[memories.length()];
        final String[] sources = new String[memories.length()];

        for (int i = 0; i < memories.length(); i++) {
            try {
                JSONObject m = memories.getJSONObject(i);
                ids[i] = m.optString("id", "");
                sources[i] = m.optString("_source", "file");
                String cat = m.optString("category", "?");
                String summary = m.optString("summary", "").replace("\n", " ");
                int access = m.optInt("access_count", 0);
                float weight = (float) m.optDouble("weight", 1.0);
                String sourceTag = "vector".equals(sources[i]) ? "🔮" : "📁";
                String w = weight >= 2 ? "⭐" : weight < 0.5 ? "💤" : "";
                items[i] = sourceTag + w + "[" + cat + "] " + summary + " (×" + access + ")";
                if (items[i].length() > 60) items[i] = items[i].substring(0, 57) + "...";
            } catch (Exception e) {
                items[i] = "(解析错误)";
            }
        }

        android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(getContext())
                .setTitle("🧠 AI 记忆管理 (" + memories.length() + " 条)")
                .setItems(items, (d, which) -> {
                    showMemoryDetail(ids[which], sources[which], items[which]);
                })
                .setPositiveButton("全部删除", (d, w) -> {
                    new android.app.AlertDialog.Builder(getContext())
                            .setTitle("⚠️ 确认")
                            .setMessage("确定删除全部 AI 学习记录？此操作不可撤销。")
                            .setPositiveButton("确定", (d2, w2) -> {
                                for (int i = 0; i < ids.length; i++) {
                                    if ("vector".equals(sources[i])) {
                                        com.wumin.ai.AIAgentBridge.deleteEmbedding(ids[i]);
                                    } else {
                                        com.wumin.ai.AIMemoryStore.forget(ids[i]);
                                    }
                                }
                                showToast("已清空记忆", Toast.LENGTH_SHORT);
                            })
                            .setNegativeButton("取消", null)
                            .show();
                })
                .setNegativeButton("关闭", null)
                .create();
        setDialogOverlayFlag(dialog);
        dialog.show();
    }

    private void showMemoryDetail(String id, String source, String title) {
        String[] options;
        if ("vector".equals(source)) {
            options = new String[]{"⭐ 标记为重要 (权重+1)", "💤 标记为低价值 (权重0.2)", "🗑️ 删除此记忆", "📋 查看原文"};
        } else {
            options = new String[]{"🗑️ 删除此记忆"};
        }
        int deleteIndex = "vector".equals(source) ? 2 : 0;

        android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(getContext())
                .setTitle(title)
                .setItems(options, (d, w) -> {
                    if ("vector".equals(source)) {
                        switch (w) {
                            case 0: com.wumin.ai.AIAgentBridge.setMemoryWeight(id, 2.0f); showToast("已标记为重要", Toast.LENGTH_SHORT); break;
                            case 1: com.wumin.ai.AIAgentBridge.setMemoryWeight(id, 0.2f); showToast("已标记为低价值", Toast.LENGTH_SHORT); break;
                            case 2: com.wumin.ai.AIAgentBridge.deleteEmbedding(id); showToast("已删除记忆", Toast.LENGTH_SHORT); break;
                            case 3: addMessage(new ChatMessage(ChatMessage.TYPE_SYSTEM, "📋 已标记为待查看（详细查看暂不支持）")); break;
                        }
                    } else {
                        if (w == deleteIndex) {
                            com.wumin.ai.AIMemoryStore.forget(id);
                            showToast("已删除记忆", Toast.LENGTH_SHORT);
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .create();
        setDialogOverlayFlag(dialog);
        dialog.show();
    }

    public void showHistoryDialog() {
        if (historyManager == null) return;

        File[] sessions = historyManager.getAllSessions();
        if (sessions == null || sessions.length == 0) {
            showToast("暂无历史对话", Toast.LENGTH_SHORT);
            return;
        }

        // 按最后修改时间降序排序
        java.util.Arrays.sort(sessions, (f1, f2) -> Long.compare(f2.lastModified(), f1.lastModified()));

        final String[] sessionIds = new String[sessions.length];
        String[] displayItems = new String[sessions.length];
        java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA);

        for (int i = 0; i < sessions.length; i++) {
            String fileName = sessions[i].getName();
            String sessionId = fileName.replace(".json", "");
            sessionIds[i] = sessionId;
            String timeStr = sdf.format(new java.util.Date(sessions[i].lastModified()));

            String title = historyManager.getCustomTitle(sessionId);
            if (title == null || title.isEmpty()) {
                title = "空对话";
                try {
                    org.json.JSONArray historyArray = historyManager.loadSession(sessionId);
                    for (int j = 0; j < historyArray.length(); j++) {
                        org.json.JSONObject obj = historyArray.getJSONObject(j);
                        int type = obj.optInt("type", -1);
                        if (type == ChatMessage.TYPE_USER || type == ChatMessage.TYPE_AI) {
                            title = obj.optString("content", "");
                            break;
                        }
                    }
                } catch (Exception ignored) {}
                title = title.replace("\n", " ").trim();
                if (title.length() > 15) title = title.substring(0, 15) + "...";
            }
            displayItems[i] = "🕒 " + timeStr + " | " + title;
        }

        // ── 构建自定义多选对话框 ──────────────────────────────
        final boolean[] checkedItems = new boolean[sessions.length];
        final boolean[] isSelectMode = {false};

        Context ctx = getContext();

        // 根布局
        LinearLayout rootLayout = new LinearLayout(ctx);
        rootLayout.setOrientation(LinearLayout.VERTICAL);
        rootLayout.setMinimumHeight(800);

        // 标题栏
        LinearLayout titleBar = new LinearLayout(ctx);
        titleBar.setOrientation(LinearLayout.HORIZONTAL);
        titleBar.setPadding(40, 20, 20, 10);

        TextView tvTitle = new TextView(ctx);
        tvTitle.setText("📜 历史对话 (长按可管理)");
        tvTitle.setTextSize(18f);
        tvTitle.setTextColor(themeColor("colorOnSurface", 0xFF333333));
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tvTitle.setLayoutParams(titleParams);
        titleBar.addView(tvTitle);

        // "多选" 按钮
        android.widget.Button btnSelect = new android.widget.Button(ctx);
        btnSelect.setText("☑ 多选");
        btnSelect.setTextSize(12f);
        btnSelect.setPadding(16, 4, 16, 4);
        titleBar.addView(btnSelect);

        rootLayout.addView(titleBar);

        // 列表
        android.widget.ListView listView = new android.widget.ListView(ctx);
        listView.setChoiceMode(android.widget.ListView.CHOICE_MODE_MULTIPLE);
        LinearLayout.LayoutParams listParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        listView.setLayoutParams(listParams);
        listView.setDividerHeight(1);

        android.widget.ArrayAdapter<String> listAdapter = new android.widget.ArrayAdapter<String>(
                ctx, android.R.layout.simple_list_item_multiple_choice, displayItems) {
            @Override
            public View getView(int position, View convertView, android.view.ViewGroup parent) {
                View view = super.getView(position, convertView, parent);
                TextView tv = view.findViewById(android.R.id.text1);
                if (tv != null) {
                    tv.setTextColor(themeColor("colorOnSurface", 0xFF333333));
                    tv.setTextSize(13f);
                    tv.setPadding(20, 20, 20, 20);
                }
                return view;
            }
        };
        listView.setAdapter(listAdapter);
        rootLayout.addView(listView);

        // ── 底部操作栏（选择模式下才显示） ──────────────────────
        LinearLayout bottomBar = new LinearLayout(ctx);
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomBar.setPadding(20, 10, 20, 15);
        bottomBar.setVisibility(View.GONE);

        android.widget.Button btnSelectAll = new android.widget.Button(ctx);
        btnSelectAll.setText("全选");
        btnSelectAll.setTextSize(12f);
        LinearLayout.LayoutParams btnAllParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        btnAllParams.setMargins(0, 0, 10, 0);
        btnSelectAll.setLayoutParams(btnAllParams);
        bottomBar.addView(btnSelectAll);

        android.widget.Button btnDeleteSelected = new android.widget.Button(ctx);
        btnDeleteSelected.setText("删除所选");
        btnDeleteSelected.setTextSize(12f);
        btnDeleteSelected.setTextColor(themeColor("colorOnError", 0xFFFFFFFF));
        btnDeleteSelected.setBackgroundColor(themeColor("colorError", 0xFFC62828));
        LinearLayout.LayoutParams btnDelParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        btnDelParams.setMargins(10, 0, 0, 0);
        btnDeleteSelected.setLayoutParams(btnDelParams);
        bottomBar.addView(btnDeleteSelected);

        rootLayout.addView(bottomBar);

        // ── 创建对话框 ──────────────────────────────────────
        android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(ctx)
                .setView(rootLayout)
                .setPositiveButton("关闭", (d, w) -> d.dismiss())
                .setOnDismissListener(d -> { /* clean up if needed */ })
                .create();

        setDialogOverlayFlag(dialog);

        // ── 列表点击事件 ────────────────────────────────────
        listView.setOnItemClickListener((parent, view, position, id) -> {
            if (isSelectMode[0]) {
                // 选择模式：切换勾选状态
                checkedItems[position] = !checkedItems[position];
                listView.setItemChecked(position, checkedItems[position]);
                updateDeleteButton(btnDeleteSelected, checkedItems);
                updateSelectAllButton(btnSelectAll, checkedItems);
            } else {
                // 普通模式：加载对话
                dialog.dismiss();
                loadChat(sessionIds[position]);
                showToast("已恢复对话", Toast.LENGTH_SHORT);
            }
        });

        // ── 长按事件（普通模式下弹出菜单） ────────────────────
        listView.setOnItemLongClickListener((parent, view, position, id) -> {
            if (isSelectMode[0]) return false;
            showSessionOptionsDialog(sessionIds[position], dialog);
            return true;
        });

        // ── "多选" 按钮 ─────────────────────────────────────
        btnSelect.setOnClickListener(v -> {
            isSelectMode[0] = !isSelectMode[0];
            if (isSelectMode[0]) {
                // 进入多选模式
                tvTitle.setText("📜 多选删除 (点击选择)");
                btnSelect.setText("✕ 取消");
                bottomBar.setVisibility(View.VISIBLE);
                listView.setChoiceMode(android.widget.ListView.CHOICE_MODE_MULTIPLE);
                // 清空之前的选择
                for (int i = 0; i < checkedItems.length; i++) {
                    checkedItems[i] = false;
                    listView.setItemChecked(i, false);
                }
                updateDeleteButton(btnDeleteSelected, checkedItems);
                updateSelectAllButton(btnSelectAll, checkedItems);
            } else {
                // 退出多选模式
                tvTitle.setText("📜 历史对话 (长按可管理)");
                btnSelect.setText("☑ 多选");
                bottomBar.setVisibility(View.GONE);
                for (int i = 0; i < checkedItems.length; i++) {
                    checkedItems[i] = false;
                    listView.setItemChecked(i, false);
                }
                listView.setChoiceMode(android.widget.ListView.CHOICE_MODE_MULTIPLE);
            }
        });

        // ── "全选 / 取消全选" 按钮 ────────────────────────────
        btnSelectAll.setOnClickListener(v -> {
            boolean allSelected = areAllSelected(checkedItems);
            boolean newState = !allSelected;
            for (int i = 0; i < checkedItems.length; i++) {
                checkedItems[i] = newState;
                listView.setItemChecked(i, newState);
            }
            updateDeleteButton(btnDeleteSelected, checkedItems);
            updateSelectAllButton(btnSelectAll, checkedItems);
        });

        // ── "删除所选" 按钮 ──────────────────────────────────
        btnDeleteSelected.setOnClickListener(v -> {
            int count = countSelected(checkedItems);
            if (count == 0) return;

            android.app.AlertDialog confirmDialog = new android.app.AlertDialog.Builder(ctx)
                    .setTitle("⚠️ 批量删除确认")
                    .setMessage("确定删除选中的 " + count + " 条对话记录？\n此操作不可撤销。")
                    .setPositiveButton("确定删除", (d2, w2) -> {
                        for (int i = 0; i < sessionIds.length; i++) {
                            if (checkedItems[i]) {
                                historyManager.deleteSession(sessionIds[i]);
                                // 如果删除的是当前正在看的对话，则清空面板
                                if (sessionIds[i].equals(currentSessionId)) {
                                    startNewChat();
                                }
                            }
                        }
                        showToast("已删除 " + count + " 条对话", Toast.LENGTH_SHORT);
                        dialog.dismiss();
                        showHistoryDialog(); // 刷新列表
                    })
                    .setNegativeButton("取消", null)
                    .create();
            setDialogOverlayFlag(confirmDialog);
            confirmDialog.show();
        });

        dialog.show();
    }

    /** 弹出单条对话操作菜单（重命名/删除） */
    private void showSessionOptionsDialog(String sessionId, android.app.AlertDialog parentHistoryDialog) {
        String[] options = {"📝 重命名对话", "🗑️ 删除该对话"};
        android.app.AlertDialog optDialog = new android.app.AlertDialog.Builder(getContext())
                .setItems(options, (d, w) -> {
                    if (w == 0) {
                        // 关闭选项菜单，直接弹重命名
                        d.dismiss();
                        showRenameDialog(sessionId, parentHistoryDialog);
                    } else if (w == 1) {
                        d.dismiss();
                        historyManager.deleteSession(sessionId);
                        showToast("已删除对话", Toast.LENGTH_SHORT);
                        if (sessionId.equals(currentSessionId)) {
                            startNewChat();
                        }
                        parentHistoryDialog.dismiss();
                        showHistoryDialog(); // 刷新列表
                    }
                })
                .create();
        setDialogOverlayFlag(optDialog);
        optDialog.show();
    }

    // ── 多选辅助方法 ──────────────────────────────────────

    private int countSelected(boolean[] items) {
        int n = 0;
        for (boolean b : items) if (b) n++;
        return n;
    }

    private boolean areAllSelected(boolean[] items) {
        if (items.length == 0) return false;
        for (boolean b : items) if (!b) return false;
        return true;
    }

    private void updateDeleteButton(android.widget.Button btn, boolean[] items) {
        int n = countSelected(items);
        btn.setText(n > 0 ? "删除所选 (" + n + ")" : "删除所选");
        btn.setEnabled(n > 0);
    }

    private void updateSelectAllButton(android.widget.Button btn, boolean[] items) {
        btn.setText(areAllSelected(items) ? "取消全选" : "全选");
    }

    /**
     * 弹出重命名输入框
     */
    private void showRenameDialog(String sessionId, android.app.AlertDialog parentDialog) {
        android.widget.EditText input = new android.widget.EditText(getContext());
        input.setHint("请输入新名称");

        // 如果之前有自定义名称，回显到输入框
        String oldTitle = historyManager.getCustomTitle(sessionId);
        if (oldTitle != null) {
            input.setText(oldTitle);
            input.setSelection(oldTitle.length());
        }

        // 为了美观加一点边距
        android.widget.FrameLayout container = new android.widget.FrameLayout(getContext());
        android.widget.FrameLayout.LayoutParams params = new  android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(50, 20, 50, 0);
        input.setLayoutParams(params);
        container.addView(input);

        android.app.AlertDialog renameDialog = new android.app.AlertDialog.Builder(getContext())
                .setTitle("重命名")
                .setView(container)
                .setPositiveButton("保存", (d, w) -> {
                    String newName = input.getText().toString().trim();
                    if (!newName.isEmpty()) {
                        historyManager.setCustomTitle(sessionId, newName);
                        showToast("已保存", Toast.LENGTH_SHORT);
                        if (parentDialog != null) parentDialog.dismiss();
                        showHistoryDialog(); // 刷新列表
                    }
                })
                .setNegativeButton("取消", null)
                .create();
        setDialogOverlayFlag(renameDialog);
        renameDialog.show();

        // 自动弹出软键盘
        input.postDelayed(() -> {
            input.requestFocus();
            InputMethodManager imm = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.showSoftInput(input, 0);
        }, 200);
    }

    private int themeColor(String attrName, int fallback) {
        int attr = getResources().getIdentifier(attrName, "attr", getContext().getPackageName());
        if (attr == 0) return fallback;
        TypedValue value = new TypedValue();
        return getContext().getTheme().resolveAttribute(attr, value, true) ? value.data : fallback;
    }

    /**
     * 悬浮窗弹窗必须的权限提权提取（代码复用）
     */
    private void setDialogOverlayFlag(android.app.AlertDialog dialog) {
        if (dialog.getWindow() != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                dialog.getWindow().setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
            } else {
                dialog.getWindow().setType(WindowManager.LayoutParams.TYPE_SYSTEM_ALERT);
            }
        }
    }
    // ==================== 输入法与焦点管理 ====================

    private void setupInputMethod() {
        if (etInput == null) return;

        etInput.setFocusable(true);
        etInput.setFocusableInTouchMode(true);

        // 1. 核心修复：将修改 Window 属性的时机提前到 ACTION_DOWN！
        etInput.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_DOWN) {
                // 手指刚碰到输入框，立刻夺取窗口焦点权限
                if (floatingParent != null) {
                    floatingParent.setWindowFocusable(true);
                }
            } else if (event.getAction() == MotionEvent.ACTION_UP) {
                // 手指抬起时，请求输入框焦点，并延迟呼出键盘
                etInput.requestFocus();
                showSoftInput();
            }
            return false;
        });

        // 2. 失去焦点时：通知父窗口放弃焦点，还给底层的编辑器
        etInput.setOnFocusChangeListener((v, hasFocus) -> {
            if (!hasFocus && floatingParent != null) {
                floatingParent.setWindowFocusable(false);
            }
        });

        // 3. 点击发送：发消息 -> 清理焦点
        btnSend.setOnClickListener(v -> {
            if (mPendingTaskId != null) {
                stopCurrentResponse();
            } else {
                sendMessage();
            }
            clearInputFocus();
        });
    }

    // ==================== 悬浮窗焦点终极修复 ====================

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        // 只要用户手指触摸了聊天面板的任何地方，立刻赋予窗口焦点。
        // 这是保证系统自带的“文字选择和复制”弹窗能够正常显示的核心！
        if (ev.getAction() == MotionEvent.ACTION_DOWN) {
            if (floatingParent != null) {
                floatingParent.setWindowFocusable(true);
            }
        }
        return super.dispatchTouchEvent(ev);
    }

    /**
     * 呼出软键盘
     */
    private void showSoftInput() {
        // 延迟必须稍微加长到 150ms，因为 WindowManager.updateViewLayout 是异步的，
        // 必须等窗口彻底拿到焦点后，再呼叫输入法才有效。
        etInput.postDelayed(() -> {
            InputMethodManager imm = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                // 悬浮窗场景下，把 SHOW_IMPLICIT 换成 0，强制输入法弹起
                imm.showSoftInput(etInput, 0);
            }
        }, 150);
    }

    /**
     * 清理资源，必须在视图不再使用时调用
     */
    public void onDestroy() {
        stopObserving();
    }

    /** Android 14 悬浮窗不支持 Toast，改用聊天内系统消息 */
    private void showToast(String msg, int duration) {
        // 以系统消息形式显示在聊天中，自动消失
        addMessage(new ChatMessage(ChatMessage.TYPE_SYSTEM, msg));
        int delay = duration == Toast.LENGTH_LONG ? 3000 : 1500;
        mainHandler.postDelayed(() -> {
            if (!messages.isEmpty()) {
                ChatMessage last = messages.get(messages.size() - 1);
                if (msg.equals(last.getContent())) {
                    messages.remove(messages.size() - 1);
                    adapter.notifyItemRemoved(messages.size());
                }
            }
        }, delay);
    }
}
