package com.wumin.automation.assist;

import android.os.Bundle;
import android.service.voice.VoiceInteractionSession;
import android.service.voice.VoiceInteractionSessionService;

/** 创建无窗口的 Assist 数据会话；args 里的 requestId 用于把回调与 MCP 请求一一对应。 */
public class WuminVoiceInteractionSessionService extends VoiceInteractionSessionService {
    @Override
    public VoiceInteractionSession onNewSession(Bundle args) {
        return new WuminVoiceInteractionSession(this, args);
    }
}
