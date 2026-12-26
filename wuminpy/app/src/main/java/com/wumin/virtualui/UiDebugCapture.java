package com.wumin.virtualui;

import android.content.Context;
import android.graphics.Bitmap;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;

/**
 * 统一的截图落盘：宿主只在主线程把当前画面画成 Bitmap（不做压缩/IO）；
 * PNG 压缩和写文件在这里的调用线程（调试 socket 的服务线程）执行，不占主线程。
 */
final class UiDebugCapture {

    private UiDebugCapture() {
    }

    static JSONObject writePng(Context ctx, Bitmap bmp, String source) throws Exception {
        try {
            File dir = new File(ctx.getExternalFilesDir(null), "virtual-ui");
            if (!dir.exists() && !dir.mkdirs()) {
                throw new IllegalStateException("无法创建抓帧目录: " + dir);
            }
            File file = new File(dir, "capture-" + System.currentTimeMillis() + ".png");
            try (FileOutputStream out = new FileOutputStream(file)) {
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out);
            }
            JSONObject o = new JSONObject();
            o.put("path", file.getAbsolutePath());
            o.put("bytes", file.length());
            o.put("width", bmp.getWidth());
            o.put("height", bmp.getHeight());
            o.put("source", source == null ? "" : source);
            return o;
        } finally {
            bmp.recycle();
        }
    }
}
