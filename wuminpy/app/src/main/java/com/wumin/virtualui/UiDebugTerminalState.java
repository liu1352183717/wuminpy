package com.wumin.virtualui;

import android.content.Context;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** 上一次调试会话的终态（app 私有文件）：进程被杀后主进程仍能给出真实结果/错误。两种宿主共用。 */
final class UiDebugTerminalState {

    private static final String FILE = "virtual-ui-last.json";

    private UiDebugTerminalState() {
    }

    static void write(Context ctx, String scriptId, String scriptPath, String requestId,
                      long startedAt, String error) {
        try {
            JSONObject o = new JSONObject();
            o.put("scriptId", scriptId == null ? "" : scriptId);
            o.put("scriptPath", scriptPath == null ? "" : scriptPath);
            o.put("requestId", requestId == null ? "" : requestId);
            o.put("startedAt", startedAt);
            o.put("finishedAt", System.currentTimeMillis());
            o.put("normal", error == null);
            o.put("error", error == null ? "" : error);
            File dir = ctx.getApplicationContext().getFilesDir();
            File tmp = new File(dir, FILE + ".tmp");
            File dst = new File(dir, FILE);
            byte[] bytes = o.toString().getBytes(StandardCharsets.UTF_8);
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(bytes);
            }
            if (!tmp.renameTo(dst)) {
                try (FileOutputStream out = new FileOutputStream(dst)) {
                    out.write(bytes);
                }
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        } catch (Throwable t) {
            VirtualUiLog.warn("写终态文件失败: " + t);
        }
    }

    static JSONObject read(Context context) {
        try {
            File f = new File(context.getApplicationContext().getFilesDir(), FILE);
            if (!f.isFile()) {
                return null;
            }
            byte[] data = Files.readAllBytes(f.toPath());
            return new JSONObject(new String(data, StandardCharsets.UTF_8));
        } catch (Throwable t) {
            return null;
        }
    }
}
