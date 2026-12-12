package com.wumin.ai;

import android.content.Context;
import android.content.SharedPreferences;
import com.wumin.logger.AppLog;

import org.json.JSONArray;
import org.json.JSONObject;

import com.wumin.core.ai.ChatMessage;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

public class ChatHistoryManager {
    private static final String DIR_NAME = "ai_chats";
    private static final String PREFS_TITLES = "chat_titles"; // 用于存自定义标题
    private final File chatDir;
    private final Context context;

    public ChatHistoryManager(Context context) {
        this.context = context.getApplicationContext();
        chatDir = new File(this.context.getFilesDir(), DIR_NAME);
        if (!chatDir.exists()) {
            chatDir.mkdirs();
        }
    }

    public String createNewSession() {
        return "session_" + UUID.randomUUID().toString().replace("-", "");
    }

    public void saveMessage(String sessionId, ChatMessage message) {
        saveMessageExt(sessionId, message, null);
    }

    /**
     * 保存消息（支持 tool_calls 数组）。
     *
     * @param sessionId 会话 ID
     * @param message   聊天消息
     * @param toolCalls 工具调用 JSONArray（可选，仅 assistant 消息携带）
     */
    public void saveMessageExt(String sessionId, ChatMessage message, JSONArray toolCalls) {
        if (sessionId == null) return;
        try {
            File sessionFile = new File(chatDir, sessionId + ".json");
            JSONArray historyArray = new JSONArray();

            if (sessionFile.exists()) {
                String content = readFile(sessionFile);
                if (!content.isEmpty()) {
                    historyArray = new JSONArray(content);
                }
            }

            JSONObject msgJson = new JSONObject();
            msgJson.put("type", message.getType());
            msgJson.put("content", message.getContent());
            msgJson.put("timestamp", message.getTimestamp());
            msgJson.put("role", message.isUser() ? "user" : "assistant");
            if (message.getTag() != null && !message.getTag().isEmpty()) {
                msgJson.put("tag", message.getTag());
            }
            if (toolCalls != null && toolCalls.length() > 0) {
                msgJson.put("tool_calls", toolCalls);
            }

            historyArray.put(msgJson);
            writeFile(sessionFile, historyArray.toString());
        } catch (Exception e) {
            AppLog.e("ChatHistory", "Save message error", e);
        }
    }

    public JSONArray loadSession(String sessionId) {
        try {
            File sessionFile = new File(chatDir, sessionId + ".json");
            if (sessionFile.exists()) {
                return new JSONArray(readFile(sessionFile));
            }
        } catch (Exception e) {
            AppLog.e("ChatHistory", "Load session error", e);
        }
        return new JSONArray();
    }

    public File[] getAllSessions() {
        return chatDir.listFiles((dir, name) -> name.endsWith(".json"));
    }

    // ==================== 新增：编辑与删除功能 ====================

    /**
     * 删除指定的历史会话
     */
    public void deleteSession(String sessionId) {
        File file = new File(chatDir, sessionId + ".json");
        if (file.exists()) file.delete();
        // 同时清理自定义标题
        context.getSharedPreferences(PREFS_TITLES, Context.MODE_PRIVATE)
                .edit().remove(sessionId).apply();
    }

    /**
     * 设置自定义标题
     */
    public void setCustomTitle(String sessionId, String title) {
        context.getSharedPreferences(PREFS_TITLES, Context.MODE_PRIVATE)
                .edit().putString(sessionId, title).apply();
    }

    /**
     * 获取自定义标题
     */
    public String getCustomTitle(String sessionId) {
        return context.getSharedPreferences(PREFS_TITLES, Context.MODE_PRIVATE)
                .getString(sessionId, null);
    }

    // ==================== 基础文件读写 ====================

    private String readFile(File file) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (FileInputStream fis = new FileInputStream(file);
             java.io.InputStreamReader isr = new java.io.InputStreamReader(fis, StandardCharsets.UTF_8);
             java.io.BufferedReader br = new java.io.BufferedReader(isr)) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append("\n");
            }
        }
        return sb.toString().trim();
    }

    private void writeFile(File file, String content) throws Exception {
        try (FileOutputStream fos = new FileOutputStream(file);
             java.io.OutputStreamWriter osw = new java.io.OutputStreamWriter(fos, StandardCharsets.UTF_8);
             java.io.BufferedWriter bw = new java.io.BufferedWriter(osw)) {
            bw.write(content);
            bw.flush();
        }
    }
}
