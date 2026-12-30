package com.wumin.automation.tool;

import com.wumin.host.core.util.NativeExec;
import com.wumin.host.core.util.ProcessCompat;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.List;
import java.util.Map;
import java.util.Locale;

import org.json.JSONArray;
import org.json.JSONObject;

import static com.wumin.automation.tool.AgentShellRuntime.*;
import static com.wumin.automation.tool.AgentUiTree.*;

import com.wumin.automation.AutoRuntime;
import com.wumin.automation.AccessibilityBridge;
import com.wumin.automation.AccessibilityBridges;
import com.wumin.automation.ScreenCapture;
import com.wumin.core.plugin.IPluginManager;
import com.wumin.core.plugin.PluginDescriptor;
import com.wumin.core.ServiceRegistry;
import com.wumin.logger.LogEntry;
import com.wumin.logger.LogManager;
import com.wumin.wuminpy.components.ComponentManager;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ClipboardManager;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.Bundle;
import com.wumin.logger.AppLog;
import android.view.accessibility.AccessibilityNodeInfo;

/**
 * App 工具集（MCP）。
 *
 * 设计要点：
 * - 所有工具返回 JSON；长任务走 job_* 异步接口，避免请求线程被卡住；
 * - 同步工具有硬超时上限；参数校验失败返回 -32602，内部错误 -32603；
 * - 统一通过 {@link #call} 分发，旧 REST 端点也复用同一实现，避免两套逻辑。
 */


import static com.wumin.automation.tool.AgentTools.*;

/**
 * 视觉运行期：截屏、OCR、OpenCV/YOLO worker 进程、图像检测。
 *
 * 从 AgentTools 拆出。这一族管理两个常驻 worker（OCR / CV）的
 * 进程、管道与生命周期，以及截图落盘目录 SHOT_DIR。
 *
 * 与 AgentUiTree 互不依赖：js() 是字符串转义（不是执行 JS），
 * 只在本族内用于拼 worker 请求。
 */
final class AgentVisionRuntime {

    private AgentVisionRuntime() {
    }

    private static Process CV_WORKER;
    private static java.io.BufferedWriter CV_WRITER;
    private static java.io.BufferedReader CV_READER;
    private static Process OCR_WORKER;
    private static java.io.BufferedWriter OCR_WRITER;
    private static java.io.BufferedReader OCR_READER;

    static JSONObject capture(String name, boolean asImage, String region, float scale)
            throws Exception {
        return capture(name, asImage, region, scale, "png");
    }

    static JSONObject capture(String name, boolean asImage, String region, float scale,
                                      String format) throws Exception {
        return capture(name, asImage, region, scale, format, "auto");
    }

    static JSONObject capture(String name, boolean asImage, String region, float scale,
                                      String format, String source) throws Exception {
        String src = source == null ? "auto" : source.trim().toLowerCase(Locale.ROOT);
        if (src.isEmpty()) src = "auto";
        if (!"auto".equals(src) && !"accessibility".equals(src)
                && !"mediaprojection".equals(src) && !"shizuku".equals(src)) {
            throw new ParamException("source 支持 auto/accessibility/mediaprojection/shizuku；"
                    + "当前 App 窗口截图请用 app_screenshot");
        }
        boolean jpeg = "jpg".equalsIgnoreCase(format) || "jpeg".equalsIgnoreCase(format);
        if ("mediaprojection".equals(src)) {
            com.wumin.core.MediaProjectionBridge bridge =
                    com.wumin.core.ServiceRegistry.INSTANCE.getOrNull(
                            com.wumin.core.MediaProjectionBridge.class);
            if (bridge == null) {
                throw new IllegalStateException("当前构建不提供 MediaProjection 通道");
            }
            if (!bridge.isActive(com.wumin.core.AppContext.get())) {
                throw new IllegalStateException("MediaProjection 未授权或会话未启动：请先调用 "
                        + "media_projection action=request 并在系统弹窗中允许；状态可用 "
                        + "media_projection action=status 查询");
            }
        }
        // 按目标格式直接取字节（JPEG 比 PNG 快很多），避免先 PNG 再转码
        byte[] png = jpeg ? ScreenCapture.captureJpeg(5000, 92, src)
                : ScreenCapture.capturePng(5000, src);
        if (png == null && "mediaprojection".equals(src)) {
            com.wumin.core.MediaProjectionBridge bridge =
                    com.wumin.core.ServiceRegistry.INSTANCE.getOrNull(
                            com.wumin.core.MediaProjectionBridge.class);
            if (bridge != null && bridge.isActive(com.wumin.core.AppContext.get())) {
                try {
                    JSONObject status = new JSONObject(
                            bridge.status(com.wumin.core.AppContext.get()));
                    if (status.optBoolean("recording")
                            || "recording".equals(status.optString("output_mode"))) {
                        throw new IllegalStateException("MediaProjection 正在录屏，输出已切换到 "
                                + "MediaRecorder，暂不能截图；请先 media_projection action=record_stop");
                    }
                    String detail = status.optString("last_error", "");
                    throw new IllegalStateException("MediaProjection 已授权但未能取得画面："
                            + (detail.isEmpty() ? "等待投屏帧超时" : detail));
                } catch (IllegalStateException e) {
                    throw e;
                } catch (Throwable ignored) {
                }
            }
        }
        if (png == null) {
            throw new IllegalStateException("截屏失败（source=" + src + "）：无障碍未连接或系统 <11，"
                    + "MediaProjection 未授权/未收到画面，且 Shizuku 未就绪；"
                    + "当前 App 窗口可用 app_screenshot，整屏可先 media_projection action=request "
                    + "授权，或启动 Shizuku / 从电脑 adb screencap");
        }

        String ext = jpeg ? ".jpg" : ".png";
        boolean untouched = (region == null || region.isEmpty()) && scale >= 0.99f;
        if (untouched) {
            // 快速路径：直接落盘，不做解码/重编码
            File dir0 = new File(SHOT_DIR);
            if (!dir0.isDirectory() && !dir0.mkdirs()) throw new IllegalStateException("无法创建 " + SHOT_DIR);
            String f0 = name == null || name.isEmpty()
                    ? "shot_" + System.currentTimeMillis() + ext
                    : (name.toLowerCase(Locale.ROOT).endsWith(ext) ? name : name + ext);
            File out0 = new File(dir0, f0);
            try (java.io.FileOutputStream fo = new java.io.FileOutputStream(out0)) {
                fo.write(png);
            }
            JSONObject o0 = new JSONObject();
            o0.put("ok", true);
            o0.put("path", out0.getAbsolutePath());
            o0.put("bytes", png.length);
            o0.put("format", jpeg ? "jpg" : "png");
            android.graphics.BitmapFactory.Options opts = new android.graphics.BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeByteArray(png, 0, png.length, opts);
            o0.put("width", opts.outWidth);
            o0.put("height", opts.outHeight);
            if (asImage) {
                o0.put("image_base64", android.util.Base64.encodeToString(png, android.util.Base64.NO_WRAP));
                o0.put("mime", jpeg ? "image/jpeg" : "image/png");
            }
            return o0;
        }

        android.graphics.Bitmap bmp = android.graphics.BitmapFactory.decodeByteArray(png, 0, png.length);
        if (bmp == null) throw new IllegalStateException("截图解码失败");
        try {
            if (region != null && !region.isEmpty()) {
                String[] parts = region.split(",");
                if (parts.length != 4) throw new ParamException("region 需为 x,y,w,h");
                int x = Integer.parseInt(parts[0].trim());
                int y = Integer.parseInt(parts[1].trim());
                int w = Integer.parseInt(parts[2].trim());
                int h = Integer.parseInt(parts[3].trim());
                x = Math.max(0, x);
                y = Math.max(0, y);
                w = Math.min(w, bmp.getWidth() - x);
                h = Math.min(h, bmp.getHeight() - y);
                if (w <= 0 || h <= 0) throw new ParamException("裁剪区域超出屏幕");
                android.graphics.Bitmap cropped = android.graphics.Bitmap.createBitmap(bmp, x, y, w, h);
                bmp.recycle();
                bmp = cropped;
            }
            float sc = Math.max(0.1f, Math.min(1.0f, scale));
            if (sc < 0.99f) {
                android.graphics.Bitmap scaled = android.graphics.Bitmap.createScaledBitmap(bmp,
                        Math.max(1, (int) (bmp.getWidth() * sc)),
                        Math.max(1, (int) (bmp.getHeight() * sc)), true);
                bmp.recycle();
                bmp = scaled;
            }
            java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
            if (jpeg) {
                bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, buffer);
            } else {
                bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, buffer);
            }
            png = buffer.toByteArray();
            int outWidth = bmp.getWidth();
            int outHeight = bmp.getHeight();
            File dir = new File(SHOT_DIR);
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IllegalStateException("无法创建 " + SHOT_DIR);
        String file = name == null || name.isEmpty()
                ? "shot_" + System.currentTimeMillis() + ".png"
                : (name.endsWith(".png") ? name : name + ".png");
        File target = new File(dir, file);
        try (FileOutputStream out = new FileOutputStream(target)) {
            out.write(png);
        }
        JSONObject o = ok("captured");
        o.put("path", target.getAbsolutePath());
        o.put("bytes", png.length);
        o.put("width", outWidth);
        o.put("height", outHeight);
        if (asImage) {
            o.put("imageBase64", android.util.Base64.encodeToString(png, android.util.Base64.NO_WRAP));
            o.put("mimeType", "image/png");
        }
        return o;
        } finally {
            if (!bmp.isRecycled()) bmp.recycle();
        }
    }

    /** 找图 / 多图 / 形状 / 找色 / 多点找色 / 取色统一入口。 */
    static JSONObject cvFind(Context context, JSONObject a, String kind) throws Exception {
        String image = a.optString("image", "");
        if (image.isEmpty()) {
            JSONObject shot = capture("", false, "", 1.0f, "jpg");
            image = shot.optString("path", "");
            if (image.isEmpty()) throw new IllegalStateException("截屏失败");
        }
        String cmd = "image".equals(kind) ? "find_image"
                : "multi_img".equals(kind) ? "find_images"
                : "shape".equals(kind) ? "find_shape"
                : "at".equals(kind) ? "color_at"
                : "check".equals(kind) ? "color_check"
                : "any".equals(kind) ? "color_any"
                : "regions".equals(kind) ? "color_regions"
                : "feature".equals(kind) ? "find_feature"
                : "color".equals(kind) ? "find_color" : "find_multi";

        JSONObject req = new JSONObject();
        req.put("cmd", cmd);
        req.put("image", image);
        if ("image".equals(kind)) {
            req.put("template", requireString(a, "template"));
            req.put("threshold", a.optDouble("threshold", 0.8));
            req.put("max_results", a.optInt("max_results", 5));
            req.put("scale_min", a.optDouble("scale_min", 1.0));
            req.put("scale_max", a.optDouble("scale_max", 1.0));
            req.put("steps", a.optInt("steps", 3));
            for (String k : new String[]{"scale_x_min", "scale_x_max", "scale_y_min", "scale_y_max",
                    "angle_min", "angle_max"}) {
                if (a.has(k)) req.put(k, a.optDouble(k));
            }
            if (a.has("angle_steps")) req.put("angle_steps", a.optInt("angle_steps", 1));
        } else if ("multi_img".equals(kind)) {
            req.put("templates", requireString(a, "templates"));
            req.put("threshold", a.optDouble("threshold", 0.8));
            req.put("max_results", a.optInt("max_results", 3));
        } else if ("shape".equals(kind)) {
            req.put("template", requireString(a, "template"));
            req.put("threshold", a.optDouble("threshold", 0.85));
            req.put("max_results", a.optInt("max_results", 5));
            req.put("min_area_ratio", a.optDouble("min_area_ratio", 0.4));
            req.put("max_area_ratio", a.optDouble("max_area_ratio", 2.5));
        } else if ("feature".equals(kind)) {
            req.put("template", requireString(a, "template"));
            req.put("method", a.optString("method", "SIFT"));
            req.put("ratio", a.optDouble("ratio", 0.75));
            req.put("min_matches", a.optInt("min_matches", 6));
            req.put("ransac", a.optDouble("ransac", 3.0));
        } else if ("at".equals(kind)) {
            req.put("points", requireString(a, "points"));
        } else if ("check".equals(kind)) {
            req.put("x", a.optInt("x", 0));
            req.put("y", a.optInt("y", 0));
            req.put("color", requireString(a, "color"));
            req.put("tolerance", a.optInt("tolerance", 10));
        } else if ("any".equals(kind)) {
            req.put("colors", requireString(a, "colors"));
            req.put("tolerance", a.optInt("tolerance", 10));
            req.put("limit", a.optInt("limit", 10));
        } else if ("regions".equals(kind)) {
            req.put("color", requireString(a, "color"));
            req.put("tolerance", a.optInt("tolerance", 10));
            req.put("min_area", a.optInt("min_area", 20));
            req.put("max_regions", a.optInt("max_regions", 10));
        } else if ("color".equals(kind)) {
            req.put("color", requireString(a, "color"));
            req.put("tolerance", a.optInt("tolerance", 10));
            req.put("limit", a.optInt("limit", 10));
            req.put("mode", a.optString("mode", "all"));
        } else {
            req.put("points", requireString(a, "points"));
            req.put("tolerance", a.optInt("tolerance", 10));
            req.put("limit", a.optInt("limit", 10));
        }
        if (!a.optString("region", "").isEmpty()) req.put("region", a.optString("region", ""));

        try {
            JSONObject r = cvViaWorker(context, req);
            r.put("image", image);
            return r;
        } catch (Exception workerError) {
            AppLog.w("AgentTools", "CV worker 不可用，回退一次性进程: " + workerError.getMessage());
        }

        String py;
        if ("image".equals(kind)) {
            py = "import json, wumin/cv\n"
                    + "r = wumin.cv.find_image(" + js(image) + ", " + js(requireString(a, "template"))
                    + ", threshold=" + a.optDouble("threshold", 0.8)
                    + ", region=" + js(a.optString("region", ""))
                    + ", max_results=" + a.optInt("max_results", 5)
                    + ", scale_min=" + a.optDouble("scale_min", 1.0)
                    + ", scale_max=" + a.optDouble("scale_max", 1.0)
                    + ", steps=" + a.optInt("steps", 3)
                    + ", angle_min=" + a.optDouble("angle_min", 0.0)
                    + ", angle_max=" + a.optDouble("angle_max", 0.0)
                    + ", angle_steps=" + a.optInt("angle_steps", 1) + ")\n"
                    + "print(json.dumps(r, ensure_ascii=False))\n";
        } else if ("multi_img".equals(kind)) {
            py = "import json, wumin/cv\n"
                    + "r = wumin.cv.find_images(" + js(image) + ", " + js(requireString(a, "templates"))
                    + ", threshold=" + a.optDouble("threshold", 0.8)
                    + ", region=" + js(a.optString("region", ""))
                    + ", max_results=" + a.optInt("max_results", 3) + ")\n"
                    + "print(json.dumps(r, ensure_ascii=False))\n";
        } else if ("shape".equals(kind)) {
            py = "import json, wumin/cv\n"
                    + "r = wumin.cv.find_shape(" + js(image) + ", " + js(requireString(a, "template"))
                    + ", threshold=" + a.optDouble("threshold", 0.85)
                    + ", region=" + js(a.optString("region", ""))
                    + ", max_results=" + a.optInt("max_results", 5) + ")\n"
                    + "print(json.dumps(r, ensure_ascii=False))\n";
        } else if ("feature".equals(kind)) {
            py = "import json, wumin/cv\n"
                    + "r = wumin.cv.find_feature(" + js(image) + ", " + js(requireString(a, "template"))
                    + ", method=" + js(a.optString("method", "SIFT"))
                    + ", ratio=" + a.optDouble("ratio", 0.75)
                    + ", min_matches=" + a.optInt("min_matches", 6)
                    + ", region=" + js(a.optString("region", ""))
                    + ", ransac=" + a.optDouble("ransac", 3.0) + ")\n"
                    + "print(json.dumps(r, ensure_ascii=False))\n";
        } else if ("at".equals(kind)) {
            py = "import json, wumin/cv\n"
                    + "r = wumin.cv.color_at(" + js(image) + ", " + js(requireString(a, "points")) + ")\n"
                    + "print(json.dumps(r, ensure_ascii=False))\n";
        } else if ("check".equals(kind)) {
            py = "import json, wumin/cv\n"
                    + "r = wumin.cv.color_check(" + js(image) + ", " + a.optInt("x", 0) + ", "
                    + a.optInt("y", 0) + ", " + js(requireString(a, "color")) + ", tolerance="
                    + a.optInt("tolerance", 10) + ")\n"
                    + "print(json.dumps(r, ensure_ascii=False))\n";
        } else if ("any".equals(kind)) {
            py = "import json, wumin/cv\n"
                    + "r = wumin.cv.find_color_any(" + js(image) + ", " + js(requireString(a, "colors"))
                    + ", tolerance=" + a.optInt("tolerance", 10)
                    + ", limit=" + a.optInt("limit", 10) + ")\n"
                    + "print(json.dumps(r, ensure_ascii=False))\n";
        } else if ("regions".equals(kind)) {
            py = "import json, wumin/cv\n"
                    + "r = wumin.cv.find_color_regions(" + js(image) + ", " + js(requireString(a, "color"))
                    + ", tolerance=" + a.optInt("tolerance", 10)
                    + ", min_area=" + a.optInt("min_area", 20)
                    + ", max_regions=" + a.optInt("max_regions", 10) + ")\n"
                    + "print(json.dumps(r, ensure_ascii=False))\n";
        } else if ("color".equals(kind)) {
            py = "import json, wumin/cv\n"
                    + "r = wumin.cv.find_color(" + js(image) + ", " + js(requireString(a, "color"))
                    + ", tolerance=" + a.optInt("tolerance", 10)
                    + ", region=" + js(a.optString("region", ""))
                    + ", limit=" + a.optInt("limit", 10)
                    + ", mode=" + js(a.optString("mode", "all")) + ")\n"
                    + "print(json.dumps(r, ensure_ascii=False))\n";
        } else {
            py = "import json, wumin/cv\n"
                    + "r = wumin.cv.find_multi_color(" + js(image) + ", wumin.cv.parse_points("
                    + js(requireString(a, "points"))
                    + "), tolerance=" + a.optInt("tolerance", 10)
                    + ", region=" + js(a.optString("region", ""))
                    + ", limit=" + a.optInt("limit", 10) + ")\n"
                    + "print(json.dumps(r, ensure_ascii=False))\n";
        }
        JSONObject res = runPythonAndParse(context, py, 120_000);
        res.put("image", image);
        return res;
    }

    /** 把 .pt 导出成 ONNX（App 内 dynamo 导出器）。 */
    static JSONObject yoloExport(Context context, JSONObject a) throws Exception {
        String model = requireString(a, "model");
        int imgsz = a.optInt("imgsz", 128);
        int opset = a.optInt("opset", 17);
        String base = new File(model).getName().replaceAll("\\.pt$", "");
        String output = a.optString("output", "");
        if (output.isEmpty()) {
            output = "/sdcard/Download/DSH-Go/models/" + base + "_" + imgsz + ".onnx";
        }
        File home = new File(context.getFilesDir(), "home");
        File script = new File(home, "export_onnx_tmp.py");
        String py = "import json, os\n" +
                "import torch\n" +
                "from ultralytics import YOLO\n" +
                "m = YOLO(" + js(model) + ").model.eval()\n" +
                "out = " + js(output) + "\n" +
                "os.makedirs(os.path.dirname(out), exist_ok=True)\n" +
                "torch.onnx.export(m, torch.zeros(1, 3, " + imgsz + ", " + imgsz + "), out,\n" +
                "                  opset_version=" + opset + ", dynamo=True,\n" +
                "                  input_names=['images'], output_names=['output'])\n" +
                "print(json.dumps({'ok': True, 'path': out, 'size': os.path.getsize(out)}))\n";
        try (java.io.Writer w = new java.io.OutputStreamWriter(
                new java.io.FileOutputStream(script), StandardCharsets.UTF_8)) {
            w.write(py);
        }
        String cmd = "P=$(dirname $HOME); SP=$P/usr/lib/python3.14/site-packages; "
                + "LIBDIR=$(dirname $(python3 -c \"print([l.split()[-1] for l in open('/proc/self/maps') if 'libpython3.14.so' in l][0])\")); "
                + "export LD_PRELOAD=$LIBDIR/libpython3.14.so; "
                + "export LD_LIBRARY_PATH=$P/usr/lib:$P/usr/lib/onnxlibs:$HOME/pbprefix/lib:$SP/torch/lib:$LIBDIR; "
                + "python3 " + script.getAbsolutePath() + " 2> $HOME/export_err.log | tail -1";
        JSONObject res = McpProtocol.call(context, "shell_exec",
                new JSONObject().put("cmd", cmd).put("timeout_ms", 600000));
        String text = res.optString("output", "").trim();
        int start = text.lastIndexOf('{');
        int end = text.lastIndexOf('}');
        JSONObject out;
        if (start >= 0 && end > start) {
            try {
                out = new JSONObject(text.substring(start, end + 1));
            } catch (Exception e) {
                out = new JSONObject();
                out.put("ok", false);
                out.put("error", "导出输出无法解析");
            }
        } else {
            out = new JSONObject();
            out.put("ok", false);
            out.put("error", "导出失败，详见 export_err.log");
            out.put("output", text.length() > 800 ? text.substring(text.length() - 800) : text);
        }
        out.put("model", model);
        out.put("imgsz", imgsz);
        out.put("opset", opset);
        return out;
    }

    /** 用 ultralytics + torch 直接跑 .pt 模型（App 内训练产物可直接用）。 */
    static JSONObject ptDetect(Context context, JSONObject a) throws Exception {
        String image = requireString(a, "image");
        String model = requireString(a, "model");
        int size = a.optInt("size", 128);
        String py = "import json\n" +
                "from ultralytics import YOLO\n" +
                "m = YOLO(" + js(model) + ")\n" +
                "r = m.predict(" + js(image) + ", imgsz=" + size
                + ", conf=" + a.optDouble("conf", 0.25)
                + ", iou=" + a.optDouble("iou", 0.45)
                + ", verbose=False, device='cpu')[0]\n" +
                "boxes = []\n" +
                "names = r.names\n" +
                "for b in r.boxes:\n" +
                "    xy = [float(v) for v in b.xyxy[0].tolist()]\n" +
                "    c = int(b.cls[0])\n" +
                "    boxes.append({'label': str(names.get(c, c)), 'score': round(float(b.conf[0]), 3), 'xyxy': [int(v) for v in xy]})\n" +
                "print(json.dumps({'count': len(boxes), 'boxes': boxes, 'model_type': 'pt'}, ensure_ascii=False))\n";
        JSONObject res = runPythonAndParse(context, py, 180_000);
        if (res.optBoolean("ok", false)) {
            res.put("image", image);
            res.put("model", model);
        }
        return res;
    }

    static JSONObject visionDetect(Context context, JSONObject a) throws Exception {
        String image = requireString(a, "image");
        String model = a.optString("model", "/sdcard/Download/DSH-Go/models/yolov8n.onnx");
        String args = "conf=" + a.optDouble("conf", 0.25)
                + ", iou=" + a.optDouble("iou", 0.45)
                + ", size=" + (a.has("size") ? String.valueOf(a.optInt("size")) : "None")
                + ", labels=" + (a.has("labels") ? a.optJSONArray("labels").toString()
                                                  : "None")
                + ", class_aware=" + (a.optBoolean("class_aware", true) ? "True" : "False");
        if (a.optBoolean("annotate", false)) {
            String path = a.optString("annotate_path",
                    SHOT_DIR + "/annotated_" + System.currentTimeMillis() + ".png");
            args += ", annotate_path=" + js(path);
        }
        String py = "import json,sys\n" +
                "import wumin.ml as ml\n" +
                "r = ml.detect_file(" + js(image) + ", " + js(model) + ", " + args + ")\n" +
                "print(json.dumps(r, ensure_ascii=False, default=str))\n";
        JSONObject res = pythonEval(context, py, 120_000);
        String out = res.optString("output", "");
        int start = out.indexOf('{');
        int end = out.lastIndexOf('}');
        if (start >= 0 && end > start) {
            try {
                JSONObject parsed = new JSONObject(out.substring(start, end + 1));
                parsed.put("ok", true);
                return parsed;
            } catch (Exception ignored) {
            }
        }
        res.put("ok", false);
        res.put("error", "检测失败，输出见 output");
        return res;
    }

    private static synchronized void startCvWorker(Context context) throws Exception {
        File usr = new File(context.getFilesDir(), "usr");
        File python = new File(usr, "bin/python3");
        File worker = new File(usr, "lib/python3.14/wumin/cv/worker.py");
        if (!python.isFile() || !worker.isFile()) {
            throw new IllegalStateException("CV worker 缺少 python3 或 worker.py");
        }
        ProcessBuilder pb = new ProcessBuilder(NativeExec.wrap(python.getAbsolutePath(), "-u", worker.getAbsolutePath()));
        Map<String, String> env = pb.environment();
        env.clear();
        env.putAll(baseEnv(context));
        CV_WORKER = pb.start();
        CV_WRITER = new java.io.BufferedWriter(
                new java.io.OutputStreamWriter(CV_WORKER.getOutputStream(), StandardCharsets.UTF_8));
        CV_READER = new java.io.BufferedReader(
                new java.io.InputStreamReader(CV_WORKER.getInputStream(), StandardCharsets.UTF_8));
    }

    private static synchronized JSONObject cvViaWorker(Context context, JSONObject req) throws Exception {
        if (CV_WORKER == null || !ProcessCompat.isAlive(CV_WORKER)) {
            startCvWorker(context);
        }
        CV_WRITER.write(req.toString());
        CV_WRITER.write("\n");
        CV_WRITER.flush();
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            java.util.concurrent.Future<String> future = pool.submit(() -> CV_READER.readLine());
            String line;
            try {
                line = future.get(60, TimeUnit.SECONDS);
            } catch (java.util.concurrent.TimeoutException te) {
                killCvWorker();
                throw new IllegalStateException("CV worker 超时");
            }
            if (line == null) {
                killCvWorker();
                throw new IllegalStateException("CV worker 已退出");
            }
            JSONObject resp = new JSONObject(line);
            if (!resp.optBoolean("ok", false)) {
                throw new IllegalStateException(resp.optString("error", "CV 失败"));
            }
            resp.put("worker", true);
            return resp;
        } finally {
            pool.shutdownNow();
        }
    }

    private static synchronized void killCvWorker() {
        try {
            if (CV_WRITER != null) CV_WRITER.close();
        } catch (Exception ignored) {
        }
        try {
            if (CV_WORKER != null) ProcessCompat.destroyForcibly(CV_WORKER);
        } catch (Exception ignored) {
        }
        CV_WORKER = null;
        CV_WRITER = null;
        CV_READER = null;
    }

    private static synchronized void startOcrWorker(Context context) throws Exception {
        File usr = new File(context.getFilesDir(), "usr");
        File python = new File(usr, "bin/python3");
        File worker = new File(usr, "lib/python3.14/wumin/ocr/worker.py");
        if (!python.isFile() || !worker.isFile()) {
            throw new IllegalStateException("OCR worker 缺少 python3 或 worker.py");
        }
        ProcessBuilder pb = new ProcessBuilder(NativeExec.wrap(python.getAbsolutePath(), "-u",
                worker.getAbsolutePath()));
        Map<String, String> env = pb.environment();
        env.clear();
        env.putAll(baseEnv(context));
        pb.redirectErrorStream(false);
        OCR_WORKER = pb.start();
        OCR_WRITER = new java.io.BufferedWriter(
                new java.io.OutputStreamWriter(OCR_WORKER.getOutputStream(), StandardCharsets.UTF_8));
        OCR_READER = new java.io.BufferedReader(
                new java.io.InputStreamReader(OCR_WORKER.getInputStream(), StandardCharsets.UTF_8));
    }

    private static synchronized JSONObject ocrViaWorker(Context context, String imagePath, JSONObject a)
            throws Exception {
        if (OCR_WORKER == null || !ProcessCompat.isAlive(OCR_WORKER)) {
            startOcrWorker(context);
        }
        JSONObject args = new JSONObject();
        args.put("det_thresh", a.optDouble("det_thresh", 0.3));
        args.put("min_score", a.optDouble("min_score", 0.0));
        args.put("upright", a.optBoolean("upright", false));
        JSONObject req = new JSONObject();
        req.put("cmd", "ocr");
        req.put("path", imagePath);
        req.put("args", args);
        OCR_WRITER.write(req.toString());
        OCR_WRITER.write("\n");
        OCR_WRITER.flush();

        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            java.util.concurrent.Future<String> future = pool.submit(() -> OCR_READER.readLine());
            String line;
            try {
                line = future.get(120, TimeUnit.SECONDS);
            } catch (java.util.concurrent.TimeoutException te) {
                killOcrWorker();
                throw new IllegalStateException("OCR worker 超时");
            }
            if (line == null) {
                killOcrWorker();
                throw new IllegalStateException("OCR worker 已退出");
            }
            JSONObject resp = new JSONObject(line);
            if (!resp.optBoolean("ok", false)) {
                throw new IllegalStateException(resp.optString("error", "OCR 失败"));
            }
            JSONObject result = resp.getJSONObject("result");
            result.put("ok", true);
            result.put("worker", true);
            return result;
        } finally {
            pool.shutdownNow();
        }
    }

    private static synchronized void killOcrWorker() {
        try {
            if (OCR_WRITER != null) OCR_WRITER.close();
        } catch (Exception ignored) {
        }
        try {
            if (OCR_WORKER != null) ProcessCompat.destroyForcibly(OCR_WORKER);
        } catch (Exception ignored) {
        }
        OCR_WORKER = null;
        OCR_WRITER = null;
        OCR_READER = null;
    }

    static JSONObject ocrImage(Context context, String imagePath, JSONObject a) throws Exception {
        try {
            return ocrViaWorker(context, imagePath, a);
        } catch (Exception workerError) {
            AppLog.w("AgentTools", "OCR worker 不可用，回退一次性进程: " + workerError.getMessage());
        }
        String py = "import json\n" +
                "import wumin/ocr\n" +
                "r = wumin.ocr.ocr_image(" + js(imagePath)
                + ", det_thresh=" + a.optDouble("det_thresh", 0.3)
                + ", min_score=" + a.optDouble("min_score", 0.0)
                + ", upright=" + (a.optBoolean("upright", false) ? "True" : "False") + ")\n" +
                "print(json.dumps(r, ensure_ascii=False))\n";
        JSONObject res = runPythonAndParse(context, py, 180_000);
        if (a.optBoolean("text_only", false) && res.optBoolean("ok", false)) {
            StringBuilder sb = new StringBuilder();
            JSONArray items = res.optJSONArray("items");
            for (int i = 0; items != null && i < items.length(); i++) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(items.optJSONObject(i).optString("text"));
            }
            res.put("text", sb.toString());
        }
        return res;
    }

    static JSONObject ocrScreen(Context context, JSONObject a) throws Exception {
        JSONObject shot = capture("", false, "", 1.0f, "jpg");
        String path = shot.optString("path", "");
        if (path.isEmpty()) {
            JSONObject o = new JSONObject();
            o.put("ok", false);
            o.put("error", "截屏失败");
            return o;
        }
        JSONObject fast = new JSONObject(a.toString());
        fast.put("upright", true);          // 屏幕文字默认正立
        JSONObject r = ocrImage(context, path, fast);
        r.put("screenshot", path);
        return r;
    }

    static JSONObject modelsList(Context context, String dir) throws Exception {
        java.util.List<File> roots = new java.util.ArrayList<>();
        if (!dir.isEmpty()) {
            roots.add(new File(dir));
        } else {
            roots.add(new File("/sdcard/Download/DSH-Go/models"));
            roots.add(new File(new File(new File(
                    context.getFilesDir(), "home"), "tools"), "models"));
        }
        JSONArray models = new JSONArray();
        for (File root : roots) {
            File[] files = root.listFiles();
            if (files == null) continue;
            java.util.Arrays.sort(files, (x, y) -> x.getName().compareToIgnoreCase(y.getName()));
            for (File f : files) {
                if (!f.isFile() || !f.getName().toLowerCase(Locale.ROOT).endsWith(".onnx")) continue;
                JSONObject o = new JSONObject();
                o.put("name", f.getName());
                o.put("path", f.getAbsolutePath());
                o.put("bytes", f.length());
                o.put("modified", f.lastModified());
                File sidecar = new File(f.getParentFile(),
                        f.getName().substring(0, f.getName().length() - 5) + ".json");
                if (sidecar.isFile()) {
                    o.put("sidecar", sidecar.getAbsolutePath());
                    o.put("labels", AgentCustomTools.readJsonFile(sidecar));
                }
                models.put(o);
            }
        }
        JSONObject out = new JSONObject();
        out.put("ok", true);
        out.put("count", models.length());
        out.put("models", models);
        return out;
    }

    /** 生成 Python 字符串字面量（注意：不能直接用 JSONObject.quote，它会把 / 转成 \\/）。 */
}
