package com.wumin.core;

import androidx.lifecycle.LiveData;

import com.wumin.core.ai.ChatEvent;

public interface AIAgentRuntime {
    boolean isAIAgentRunning();

    String getAIAgentScriptId();

    String ensureAIAgent(PythonNavigation pythonNavigation, String agentScriptPath);

    LiveData<ChatEvent> getChatEventLive();

    void stopScript(String id);

    void sendTaskToAI(String taskId, String userText, String historyJson);
}
