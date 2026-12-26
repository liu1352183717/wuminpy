package com.wumin.automation.assist;

import com.wumin.logger.AppLog;

import android.service.voice.VoiceInteractionService;

/**
 * WuminPy 的 VoiceInteractionService：只负责让系统把 WuminPy 当作默认助手并允许会话请求 Assist 数据。
 * 不启动额外网络服务、不弹常驻通知、不创建语音识别/麦克风前台服务。
 */
public class WuminVoiceInteractionService extends VoiceInteractionService {
    private static final String TAG = "WuminVoiceService";

    @Override
    public void onReady() {
        super.onReady();
        VoiceAssistBroker.attach(this);
        AppLog.i(TAG, "onReady");
    }

    @Override
    public void onShutdown() {
        VoiceAssistBroker.detach(this);
        super.onShutdown();
        AppLog.i(TAG, "onShutdown");
    }

    @Override
    public void onDestroy() {
        VoiceAssistBroker.detach(this);
        super.onDestroy();
    }
}
