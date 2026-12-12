package com.wumin.ai;

import com.wumin.ai.api.AITaskPusher;

public class AIAgentTaskPusher implements AITaskPusher {
    @Override
    public void pushTask(String taskJson) {
        AIAgentBridge.pushTask(taskJson);
    }
}
