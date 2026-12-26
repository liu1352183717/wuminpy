package com.wumin.automation.assist;

import java.util.List;

import com.wumin.logger.AppLog;

import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.speech.RecognitionListener;
import android.speech.RecognitionService;
import android.speech.SpeechRecognizer;

/**
 * 默认助手元数据要求提供 recognitionService（Android 的 VoiceInteractionServiceInfo 会校验非空），
 * 而系统把本应用设为默认助手时会把系统语音识别服务改为 <本包>/<此实现>。
 *
 * <p>wumin_VIS 的 MyRecognitionService 是空实现，导致所有识别请求永远没有回调。这里做透明代理：
 * 找到系统中原本的语音识别服务（排除自身），用显式 ComponentName 创建 SpeechRecognizer 并转发全部回调。
 * 需要 WuminPy 被授予 RECORD_AUDIO；没有授权时返回标准 ERROR_INSUFFICIENT_PERMISSIONS，而不是挂起。</p>
 */
public class WuminRecognitionService extends RecognitionService {
    private static final String TAG = "WuminRecognition";
    private final Handler main = new Handler(Looper.getMainLooper());
    private SpeechRecognizer delegate;
    private Callback activeCallback;

    @Override
    protected void onStartListening(Intent recognizerIntent, Callback listener) {
        releaseDelegate();
        ComponentName target = resolveUnderlyingRecognizer();
        if (target == null) {
            safeError(listener, SpeechRecognizer.ERROR_CLIENT);
            return;
        }
        activeCallback = listener;
        try {
            delegate = SpeechRecognizer.createSpeechRecognizer(getApplicationContext(), target);
            delegate.setRecognitionListener(new RecognitionListener() {
                @Override public void onReadyForSpeech(Bundle params) {
                    Callback cb = activeCallback;
                    if (cb != null) try { cb.readyForSpeech(params); } catch (Exception ignored) { }
                }

                @Override public void onBeginningOfSpeech() {
                    Callback cb = activeCallback;
                    if (cb != null) try { cb.beginningOfSpeech(); } catch (Exception ignored) { }
                }

                @Override public void onRmsChanged(float rmsdB) {
                    Callback cb = activeCallback;
                    if (cb != null) try { cb.rmsChanged(rmsdB); } catch (Exception ignored) { }
                }

                @Override public void onBufferReceived(byte[] buffer) {
                    Callback cb = activeCallback;
                    if (cb != null) try { cb.bufferReceived(buffer); } catch (Exception ignored) { }
                }

                @Override public void onEndOfSpeech() {
                    Callback cb = activeCallback;
                    if (cb != null) try { cb.endOfSpeech(); } catch (Exception ignored) { }
                }

                @Override public void onError(int error) {
                    Callback cb = activeCallback;
                    activeCallback = null;
                    if (cb != null) try { cb.error(error); } catch (Exception ignored) { }
                    main.post(WuminRecognitionService.this::releaseDelegate);
                }

                @Override public void onResults(Bundle results) {
                    Callback cb = activeCallback;
                    activeCallback = null;
                    if (cb != null) {
                        try {
                            cb.results(results);
                        } catch (Exception ignored) {
                        }
                    }
                    main.post(WuminRecognitionService.this::releaseDelegate);
                }

                @Override public void onPartialResults(Bundle partialResults) {
                    Callback cb = activeCallback;
                    if (cb != null) try { cb.partialResults(partialResults); } catch (Exception ignored) { }
                }

                @Override public void onEvent(int eventType, Bundle params) {
                    // RecognitionService.Callback 没有通用 onEvent，事件不属于核心识别结果，忽略。
                }
            });
            delegate.startListening(recognizerIntent);
            AppLog.d(TAG, "proxy to " + target.flattenToShortString());
        } catch (Throwable t) {
            AppLog.w(TAG, "proxy start failed", t);
            safeError(listener, SpeechRecognizer.ERROR_CLIENT);
            releaseDelegate();
        }
    }

    @Override
    protected void onStopListening(Callback listener) {
        try {
            if (delegate != null && listener == activeCallback) delegate.stopListening();
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onCancel(Callback listener) {
        try {
            if (delegate != null && listener == activeCallback) delegate.cancel();
        } catch (Throwable ignored) {
        }
        activeCallback = null;
        releaseDelegate();
    }

    @Override
    public void onDestroy() {
        activeCallback = null;
        releaseDelegate();
        super.onDestroy();
    }

    private void releaseDelegate() {
        SpeechRecognizer old = delegate;
        delegate = null;
        if (old != null) {
            try {
                old.destroy();
            } catch (Throwable ignored) {
            }
        }
    }

    private static void safeError(Callback callback, int error) {
        if (callback == null) return;
        try {
            callback.error(error);
        } catch (Exception ignored) {
        }
    }

    private ComponentName resolveUnderlyingRecognizer() {
        PackageManager pm = getPackageManager();
        String configured = Settings.Secure.getString(getContentResolver(),
                "voice_recognition_service");
        if (configured != null && !configured.isEmpty()) {
            try {
                ComponentName cn = ComponentName.unflattenFromString(configured);
                if (cn != null && !isSelf(cn) && pm.getServiceInfo(cn, 0) != null) return cn;
            } catch (Throwable ignored) {
            }
        }
        try {
            List<ResolveInfo> services = pm.queryIntentServices(
                    new Intent(RecognitionService.SERVICE_INTERFACE), 0);
            if (services != null) {
                for (ResolveInfo info : services) {
                    if (info == null || info.serviceInfo == null) continue;
                    ComponentName cn = new ComponentName(info.serviceInfo.packageName,
                            info.serviceInfo.name);
                    if (!isSelf(cn)) return cn;
                }
            }
        } catch (Throwable t) {
            AppLog.w(TAG, "resolve underlying recognizer failed", t);
        }
        return null;
    }

    private boolean isSelf(ComponentName cn) {
        return getPackageName().equals(cn.getPackageName());
    }
}
