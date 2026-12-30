package com.wumin.wuminpy.capture;

import android.content.Context;
import android.content.Intent;
import android.os.Build;

import com.wumin.core.MediaProjectionBridge;
import com.wumin.wuminpy.MainActivity;

/**
 * {@link MediaProjectionBridge} 的宿主实现：委托 {@link MediaProjectionSession}，
 * 并通过 MainActivity 的系统录屏授权弹窗获取用户许可。
 */
public final class MediaProjectionBridgeImpl implements MediaProjectionBridge {

    @Override public boolean isSupported(Context context) {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP;
    }

    @Override public boolean isActive(Context context) {
        return MediaProjectionSession.get().isActive();
    }

    @Override public boolean requestPermission(Context context) throws Exception {
        Intent intent = new Intent(context, MainActivity.class);
        intent.setAction(MainActivity.ACTION_REQUEST_MEDIA_PROJECTION);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        context.startActivity(intent);
        return true;
    }

    @Override public byte[] capture(Context context, int timeoutMs, boolean jpeg, int quality) {
        return MediaProjectionSession.get().capture(jpeg, quality, timeoutMs);
    }

    @Override public String status(Context context) throws Exception {
        return MediaProjectionSession.get().status().toString();
    }

    @Override public String startRecording(Context context, String optionsJson) throws Exception {
        return MediaProjectionSession.get().startRecording(optionsJson).toString();
    }

    @Override public String stopRecording(Context context, String optionsJson) throws Exception {
        return MediaProjectionSession.get().stopRecording().toString();
    }

    @Override public String restoreCapture(Context context) throws Exception {
        return MediaProjectionSession.get().restoreCapture().toString();
    }

    @Override public String stop(Context context) throws Exception {
        return MediaProjectionSession.get().stopSession(context).toString();
    }
}
