package com.wumin.automation.assist;

import java.util.concurrent.atomic.AtomicBoolean;

import org.json.JSONObject;

import com.wumin.logger.AppLog;

import android.app.assist.AssistContent;
import android.app.assist.AssistStructure;
import android.content.Context;
import android.os.Bundle;
import android.service.voice.VoiceInteractionSession;

/**
 * 接收 AssistStructure 的会话。
 *
 * <p>关键修复：
 * - UI 明确关闭（setUiEnabled(false)），不会盖住目标应用或抢占前台；
 * - 用 onNewSession 传入的 requestId 对应请求，不依赖全局共享队列；
 * - 在回调线程内同步序列化后立刻交付结果，再 finish；不做 Thread.sleep；
 * - 处理 onAssistStructureFailure/空结构/会话提前销毁，避免调用方只能等超时。</p>
 */
public class WuminVoiceInteractionSession extends VoiceInteractionSession {
    private static final String TAG = "WuminVoiceSession";

    private final String requestId;
    private final int maxNodes;
    private final boolean redactSensitive;
    private final AtomicBoolean reported = new AtomicBoolean(false);

    public WuminVoiceInteractionSession(Context context, Bundle args) {
        super(context);
        this.requestId = VoiceAssistBroker.requestId(args);
        this.maxNodes = VoiceAssistBroker.requestMaxNodes(args);
        this.redactSensitive = VoiceAssistBroker.requestRedact(args);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        setUiEnabled(false);
    }

    @Override
    public void onShow(Bundle args, int showFlags) {
        super.onShow(args, showFlags);
        AppLog.d(TAG, "onShow request=" + requestId + " flags=" + showFlags);
        if (requestId == null) {
            // 系统助手手势等非 WuminPy 请求触发的会话：当前是数据读取模式，不展示 UI，直接结束。
            finishOnce();
        }
    }

    @Override
    public void onAssistStructureFailure(Throwable failure) {
        AppLog.w(TAG, "onAssistStructureFailure request=" + requestId, failure);
        VoiceAssistBroker.deliverError(requestId, VoiceAssistBroker.ERROR_STRUCTURE,
                "系统转交 AssistStructure 失败: " + (failure == null ? "unknown" : failure.getMessage()));
    }

    /**
     * Android 11+ 新增 onHandleAssist(AssistState)，基类默认仅把 index==0 的数据转给此旧回调；
     * 覆写旧回调即可同时兼容 minSdk 26 到 API 36，且不会在 API 35+ 重复交付。
     */
    @SuppressWarnings("deprecation")
    @Override
    public void onHandleAssist(Bundle data, AssistStructure structure, AssistContent content) {
        if (requestId == null) {
            finishOnce();
            return;
        }
        if (structure == null) {
            VoiceAssistBroker.deliverError(requestId, VoiceAssistBroker.ERROR_STRUCTURE,
                    "目标界面没有返回 AssistStructure（可能关闭了 assist 或受安全策略保护）");
            finishOnce();
            return;
        }
        try {
            JSONObject document = AssistTreeDumper.dumpDocument(structure, maxNodes, redactSensitive);
            VoiceAssistBroker.deliverSuccess(requestId, document);
        } catch (Throwable t) {
            AppLog.w(TAG, "AssistStructure dump failed", t);
            VoiceAssistBroker.deliverError(requestId, "dump_failed", String.valueOf(t.getMessage()));
        } finally {
            finishOnce();
        }
    }

    @Override
    public void onHide() {
        super.onHide();
        reportSessionClosed();
    }

    @Override
    public void onDestroy() {
        reportSessionClosed();
        super.onDestroy();
    }

    private void reportSessionClosed() {
        if (requestId != null && reported.compareAndSet(false, true)) {
            VoiceAssistBroker.deliverError(requestId, VoiceAssistBroker.ERROR_SESSION,
                    "Assist 会话已关闭但没有返回界面树");
        }
    }

    private void finishOnce() {
        // 正常交付时也要标记 reported，避免随后的 onDestroy 再写一次错误（Broker 本身也会忽略重复完成）。
        reported.compareAndSet(false, true);
        try {
            finish();
        } catch (Throwable t) {
            AppLog.w(TAG, "finish session failed", t);
        }
    }
}
