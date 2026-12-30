package com.wumin.automation;

import java.io.PrintWriter;
import java.util.concurrent.atomic.AtomicBoolean;

import org.json.JSONArray;
import org.json.JSONObject;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.os.Handler;
import android.os.Looper;

public class GestureManager {

    private static final long WATCHDOG_MARGIN_MS = 2000L;

    // 0. 全局返回键
    public static void performBack() {
        AccessibilityBridge service = AccessibilityBridges.current();
        if (service == null) return;
        service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
    }

    // 1. 坐标点击 (极短的滑动)
    public static void performClick(int x, int y, PrintWriter writer) {
        // 模拟手指按下抬起，50毫秒
        performSwipeInternal(x, y, x, y, 50, writer, null);
    }

    // 2. 长按 (坐标不动，按住的时间变长)
    public static void performLongPress(int x, int y, int durationMs, PrintWriter writer) {
        // 长按时间强制保障至少 500ms
        int duration = Math.max(durationMs, 500);
        performSwipeInternal(x, y, x, y, duration, writer, null);
    }

    // 节点兜底：成功/失败响应统一带 method="gesture"，供 click_by_id/long_click_by_id 写最终结果。
    public static void performClickForNode(int x, int y, PrintWriter writer) {
        performSwipeInternal(x, y, x, y, 50, writer, "gesture");
    }

    public static void performLongPressForNode(int x, int y, int durationMs, PrintWriter writer) {
        int duration = Math.max(durationMs, 500);
        performSwipeInternal(x, y, x, y, duration, writer, "gesture");
    }

    // 3. 两点滑动
    public static void performSwipe(int startX, int startY, int endX, int endY, int durationMs, PrintWriter writer) {
        performSwipeInternal(startX, startY, endX, endY, durationMs, writer, null);
    }

    private static void performSwipeInternal(int startX, int startY, int endX, int endY,
                                             int durationMs, PrintWriter writer, String method) {
        AccessibilityBridge service = AccessibilityBridges.current();
        if (service == null) {
            sendResult(writer, false, method);
            return;
        }

        GestureDescription gesture;
        try {
            Path path = new Path();
            path.moveTo(startX, startY);
            if (startX != endX || startY != endY) {
                path.lineTo(endX, endY);
            }
            GestureDescription.StrokeDescription stroke =
                    new GestureDescription.StrokeDescription(path, 0, durationMs);
            gesture = new GestureDescription.Builder().addStroke(stroke).build();
        } catch (Throwable t) {
            sendResult(writer, false, method);
            return;
        }

        // 仅节点兜底方法带 method="gesture"；成功构建手势并准备派发时计一次 gesture_fallbacks。
        if ("gesture".equals(method)) {
            NodeCacheManager.onGestureFallback();
        }
        long timeoutMs = Math.max(0L, (long) durationMs) + WATCHDOG_MARGIN_MS;
        dispatchOnMain(service, gesture, writer, method, timeoutMs);
    }

    // 4. 多点连续手势 (例如画图形、手势密码)
    public static void performCustomGesture(JSONArray pointsArray, int durationMs, PrintWriter writer) {
        AccessibilityBridge service = AccessibilityBridges.current();
        if (service == null || pointsArray == null || pointsArray.length() == 0) {
            sendResult(writer, false, null);
            return;
        }

        GestureDescription gesture;
        try {
            Path path = new Path();
            // 移动到起点
            JSONObject firstPoint = pointsArray.getJSONObject(0);
            path.moveTo(firstPoint.getInt("x"), firstPoint.getInt("y"));
            // 依次连线
            for (int i = 1; i < pointsArray.length(); i++) {
                JSONObject pt = pointsArray.getJSONObject(i);
                path.lineTo(pt.getInt("x"), pt.getInt("y"));
            }
            GestureDescription.StrokeDescription stroke =
                    new GestureDescription.StrokeDescription(path, 0, durationMs);
            gesture = new GestureDescription.Builder().addStroke(stroke).build();
        } catch (Throwable t) {
            sendResult(writer, false, null);
            return;
        }

        long timeoutMs = Math.max(0L, (long) durationMs) + WATCHDOG_MARGIN_MS;
        dispatchOnMain(service, gesture, writer, null, timeoutMs);
    }

    // 终极高级手势：支持多指并发、每根手指独立时间线
    public static void performAdvancedGesture(JSONArray strokesArray, PrintWriter writer) {
        AccessibilityBridge service = AccessibilityBridges.current();
        if (service == null || strokesArray == null || strokesArray.length() == 0) {
            sendResult(writer, false, null);
            return;
        }

        GestureDescription gesture;
        long maxEndMs = 0L;
        try {
            GestureDescription.Builder builder = new GestureDescription.Builder();
            // 遍历每一根手指（或者每一段独立的笔画）
            for (int i = 0; i < strokesArray.length(); i++) {
                JSONObject strokeObj = strokesArray.getJSONObject(i);

                int startTime = strokeObj.optInt("start_time", 0); // 延迟多久按下
                int duration = strokeObj.getInt("duration");       // 这根手指滑动耗时
                JSONArray points = strokeObj.getJSONArray("path"); // 这根手指的路径

                if (points.length() == 0) continue;
                long endMs = (long) startTime + (long) duration;
                if (endMs > maxEndMs) maxEndMs = endMs;

                Path path = new Path();
                JSONObject firstPoint = points.getJSONObject(0);
                path.moveTo(firstPoint.getInt("x"), firstPoint.getInt("y"));

                for (int j = 1; j < points.length(); j++) {
                    JSONObject pt = points.getJSONObject(j);
                    path.lineTo(pt.getInt("x"), pt.getInt("y"));
                }

                // 创建这根手指的 Stroke，并加入 Builder
                GestureDescription.StrokeDescription stroke =
                        new GestureDescription.StrokeDescription(path, startTime, duration);
                builder.addStroke(stroke);
            }
            gesture = builder.build();
        } catch (Throwable t) {
            sendResult(writer, false, null);
            return;
        }

        long timeoutMs = Math.max(0L, maxEndMs) + WATCHDOG_MARGIN_MS;
        dispatchOnMain(service, gesture, writer, null, timeoutMs);
    }

    // 一次手势派发的响应状态：AtomicBoolean 保证完成/取消/失败/超时/watchdog 只写一次响应。
    private static final class GestureResponse {
        private final Handler handler;
        private final PrintWriter writer;
        private final String method;
        private final AtomicBoolean responded = new AtomicBoolean(false);
        private volatile Runnable watchdog;

        GestureResponse(Handler handler, PrintWriter writer, String method) {
            this.handler = handler;
            this.writer = writer;
            this.method = method;
        }

        // writer 为 null 时不调度 watchdog；postDelayed 失败返回 false，由调用方按派发失败处理。
        boolean scheduleWatchdog(long timeoutMs) {
            if (writer == null) return true;
            final Runnable task = () -> {
                watchdog = null;
                if (responded.compareAndSet(false, true)) {
                    sendResult(writer, false, method);
                }
            };
            watchdog = task;
            try {
                if (handler.postDelayed(task, Math.max(1L, timeoutMs))) return true;
            } catch (Throwable ignored) {
            }
            watchdog = null;
            return false;
        }

        void cancelWatchdog() {
            Runnable task = watchdog;
            watchdog = null;
            if (task != null) {
                try {
                    handler.removeCallbacks(task);
                } catch (Throwable ignored) {
                }
            }
        }

        void finish(boolean ok) {
            if (responded.compareAndSet(false, true)) {
                cancelWatchdog();
                sendResult(writer, ok, method);
            }
        }
    }

    // 统一在主线程派发手势：成功 → ok/OK；取消/派发失败/异常/服务为空/超时 → fail/GESTURE_FAILED。
    private static void dispatchOnMain(AccessibilityBridge service, GestureDescription gesture,
                                       PrintWriter writer, String method, long timeoutMs) {
        final Handler handler;
        try {
            handler = new Handler(Looper.getMainLooper());
        } catch (Throwable t) {
            sendResult(writer, false, method);
            return;
        }
        final GestureResponse response = new GestureResponse(handler, writer, method);
        Runnable dispatch = () -> {
            if (!response.scheduleWatchdog(timeoutMs)) {
                response.finish(false);
                return;
            }
            boolean dispatched = false;
            try {
                dispatched = service.dispatchGesture(gesture,
                        new AccessibilityService.GestureResultCallback() {
                            @Override
                            public void onCompleted(GestureDescription gestureDescription) {
                                response.finish(true);
                            }

                            @Override
                            public void onCancelled(GestureDescription gestureDescription) {
                                response.finish(false);
                            }
                        }, null);
            } catch (Throwable t) {
                dispatched = false;
            }
            if (!dispatched) {
                response.finish(false);
            }
        };

        boolean posted = false;
        try {
            posted = handler.post(dispatch);
        } catch (Throwable t) {
            posted = false;
        }
        if (!posted) {
            response.finish(false);
        }
    }

    private static void sendResult(PrintWriter writer, boolean ok, String method) {
        if (writer == null) return;
        StringBuilder out = new StringBuilder(64);
        out.append("{\"status\":\"").append(ok ? "ok" : "fail")
                .append("\",\"reason\":\"").append(ok ? "OK" : "GESTURE_FAILED").append('"');
        if (method != null) {
            out.append(",\"method\":\"").append(method).append('"');
        }
        out.append('}');
        try {
            writer.println(out.toString());
            writer.flush();
        } catch (Exception ignored) {
        }
    }
}
