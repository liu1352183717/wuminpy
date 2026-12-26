package com.wumin.virtualui;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Display;
import android.view.View;
import android.view.ViewGroup;

import com.wumin.logger.LogManager;
import com.wumin.logger.LogSource;
import com.wumin.python.PythonRunner;
import com.wumin.wuminpy.R;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.UUID;

/**
 * 一次虚拟屏 UI 会话：VirtualDisplay + Presentation + wumin.ui 窗口门面 + 预览 + 脚本线程。
 *
 * <p>与 PythonUIActivity 的分工：Presentation 替代 Activity 的窗口角色，
 * {@link VirtualUiWindow} 作为 ContextThemeWrapper 提供给 wumin.ui 当 host.activity；
 * 脚本仍走 {@link PythonRunner#execute(Context, PythonRunner.Request)}，但进程是专用的
 * {@code :ui_virtual}（不复用 :ui_script，避免和真实 UI 脚本争 PythonRunner 的单执行位）。</p>
 *
 * <p>生命周期事件为合成事件：create/start/resume 在 Presentation 显示后、脚本线程启动前
 * 放进 VirtualUiWindow 的待发队列；停止时按 pause/stop/destroy 投递给 Python 的 App 循环，
 * 与 PythonUIActivity 的 onPause/onStop/onDestroy 顺序一致。</p>
 */
final class VirtualUiSession implements UiDebugHost {

    static final int DEFAULT_WIDTH = 1080;
    static final int DEFAULT_HEIGHT = 1920;
    static final int DEFAULT_DPI = 420;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    // ------------------------------------------------------------------

    private final Context appContext;
    private final String scriptId;
    private final String scriptPath;
    private final String scriptName;
    private final String requestId;
    private final boolean debug;
    private final int width;
    private final int height;
    private final int dpi;

    private volatile VirtualUiBackend backend;
    private volatile VirtualUiBackend.VirtualUiDisplay display;
    private volatile VirtualUiPresentation presentation;
    private volatile VirtualUiWindow window;
    private volatile VirtualUiPreviewOverlay preview;
    private Thread scriptThread;
    private android.media.ImageReader imageReader;
    private android.os.HandlerThread frameThread;
    /** 帧管线：帧线程只写复用的暂存区；主线程按需把最新一帧写进复用的 latestFrame。 */
    private final Object frameLock = new Object();
    private byte[] staging;
    private int stagingLen;
    private int stagingSeq;
    private int appliedSeq;
    private int stagingRowStride;
    private int stagingPixelStride;
    private boolean applyScheduled;
    private byte[] packBuf;
    private Bitmap latestFrame;
    private int frames;

    private volatile boolean running;
    private volatile boolean stopping;
    private volatile boolean scriptFinished;
    private volatile boolean cleaning;
    private volatile String lastError;
    private volatile long createdAt;
    /** 本会话启动的墙上时钟（毫秒），主进程用它区分「本次请求启动的会话」与旧会话。 */
    private volatile long startedAt;
    private final Handler main = MAIN;

    VirtualUiSession(UiDebugStartRequest req) {
        this.appContext = req.appContext;
        this.scriptId = "vui_" + UUID.randomUUID().toString().replace("-", "");
        this.scriptPath = req.scriptPath;
        this.requestId = req.requestId;
        this.debug = req.debug;
        this.width = req.width > 0 ? req.width : DEFAULT_WIDTH;
        this.height = req.height > 0 ? req.height : DEFAULT_HEIGHT;
        this.dpi = req.dpi > 0 ? req.dpi : DEFAULT_DPI;
        this.scriptName = new File(scriptPath).getName();
    }

    String getScriptId() {
        return scriptId;
    }

    String getLastError() {
        return lastError;
    }

    String getRequestId() {
        return requestId;
    }

    String getScriptName() {
        return scriptName;
    }

    int getWidth() {
        return width;
    }

    int getHeight() {
        return height;
    }

    int getDpi() {
        return dpi;
    }

    /** 当前 Presentation 的内容容器（wumin.ui 根 View 挂在这里）。 */
    @Override
    public View getContentRootView() {
        VirtualUiPresentation p = presentation;
        return p == null ? null : p.getContentRoot();
    }

    boolean start() {
        try {
            backend = VirtualUiBackends.resolve(appContext, "in-app");
            if (backend == null) {
                throw new IllegalStateException("没有可用的虚拟屏后端");
            }
            // 真实无窗口截图：虚拟屏的 Surface 永远是 ImageReader（CPU 可读帧），不依赖悬浮预览。
            imageReader = android.media.ImageReader.newInstance(width, height,
                    android.graphics.PixelFormat.RGBA_8888, 2);
            frameThread = new android.os.HandlerThread("VirtualUiFrames");
            frameThread.start();
            imageReader.setOnImageAvailableListener(this::onImageAvailable,
                    new android.os.Handler(frameThread.getLooper()));
            display = backend.create(appContext, "wumin-virtual-ui-" + android.os.Process.myPid(),
                    width, height, dpi, imageReader.getSurface());
            Display d = display.getDisplay();
            if (d == null) {
                throw new IllegalStateException("虚拟屏 Display 为 null");
            }
            int theme = R.style.Theme_Wuminpy_VirtualUi;
            presentation = new VirtualUiPresentation(appContext, d, theme);
            presentation.setListener(this::onPresentationDismissed);
            presentation.show();
            if (!presentation.isShowing()) {
                throw new IllegalStateException("Presentation.show() 未生效");
            }
            Context displayContext = appContext.createDisplayContext(d);
            window = new VirtualUiWindow(scriptId, displayContext, theme, presentation, this);
            preview = new VirtualUiPreviewOverlay(appContext, this);
            preview.show();
            running = true;
            startedAt = System.currentTimeMillis();
            createdAt = SystemClock.elapsedRealtime();
            window.emit("create", "");
            window.emit("start", "");
            window.emit("resume", "");
            VirtualUiLog.record("虚拟屏就绪 displayId=" + display.getDisplayId()
                    + " backend=" + backend.id() + " size=" + width + "x" + height + "@" + dpi);
            scriptThread = new Thread(this::runScript, "VirtualUiScript-" + scriptId);
            scriptThread.start();
            return true;
        } catch (Throwable t) {
            lastError = t.getClass().getSimpleName() + ": " + t.getMessage();
            VirtualUiLog.error("启动虚拟屏会话失败: " + lastError, t);
            if (startedAt == 0L) {
                startedAt = System.currentTimeMillis();
            }
            scriptFinished = true;
            cleanup("start-failed");
            return false;
        }
    }

    private void onImageAvailable(android.media.ImageReader reader) {
        android.media.Image image = null;
        try {
            image = reader.acquireLatestImage();
            if (image == null) {
                return;
            }
            android.media.Image.Plane plane = image.getPlanes()[0];
            java.nio.ByteBuffer buf = plane.getBuffer();
            int n = buf.remaining();
            if (n <= 0) {
                return;
            }
            synchronized (frameLock) {
                if (cleaning) {
                    return;
                }
                if (staging == null || staging.length < n) {
                    staging = new byte[n];
                }
                buf.rewind();
                buf.get(staging, 0, n);
                stagingLen = n;
                stagingRowStride = plane.getRowStride();
                stagingPixelStride = plane.getPixelStride();
                stagingSeq++;
            }
            // 预览可见才投到主线程；最小化/无预览时只覆盖暂存区（复用 byte[]），
            // 主线程不做无谓的 Bitmap 复制/刷新；capture/展开预览时再按需 flush 最新帧。
            if (isPreviewActive()) {
                scheduleFrameApply();
            }
        } catch (Throwable t) {
            VirtualUiLog.warn("虚拟屏帧读取失败: " + t);
        } finally {
            if (image != null) {
                try {
                    image.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private boolean isPreviewActive() {
        VirtualUiPreviewOverlay p = preview;
        return p != null && p.isShowing() && !p.isMinimized();
    }

    private void scheduleFrameApply() {
        synchronized (frameLock) {
            if (applyScheduled) {
                return;
            }
            applyScheduled = true;
        }
        // 同一时间最多一个待处理 runnable：主线程繁忙时新帧只覆盖暂存区，不会积压 Bitmap。
        MAIN.post(this::applyPendingFrameOnMain);
    }

    /** 主线程：把暂存区最新一帧写入复用的 latestFrame；返回是否有新帧。 */
    private boolean flushPendingFrame() {
        synchronized (frameLock) {
            if (stagingSeq == appliedSeq || staging == null || stagingLen <= 0) {
                return false;
            }
            if (stagingPixelStride != 4) {
                VirtualUiLog.warn("不支持的帧 pixelStride=" + stagingPixelStride);
                appliedSeq = stagingSeq;
                return false;
            }
            int rowBytes = width * 4;
            int required = stagingRowStride * (height - 1) + rowBytes;
            boolean padded = stagingRowStride != rowBytes;
            if (stagingLen < (padded ? required : rowBytes * height)) {
                VirtualUiLog.warn("帧缓冲尺寸不足 len=" + stagingLen);
                appliedSeq = stagingSeq;
                return false;
            }
            if (cleaning) {
                appliedSeq = stagingSeq;
                return false;
            }
            if (latestFrame == null || latestFrame.isRecycled()) {
                latestFrame = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            }
            if (!padded) {
                latestFrame.copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(staging, 0, rowBytes * height));
            } else {
                if (packBuf == null || packBuf.length < rowBytes * height) {
                    packBuf = new byte[rowBytes * height];
                }
                for (int y = 0; y < height; y++) {
                    System.arraycopy(staging, y * stagingRowStride, packBuf, y * rowBytes, rowBytes);
                }
                latestFrame.copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(packBuf));
            }
            appliedSeq = stagingSeq;
            return true;
        }
    }

    private void applyPendingFrameOnMain() {
        boolean changed = flushPendingFrame();
        synchronized (frameLock) {
            applyScheduled = false;
        }
        if (changed) {
            frames++;
        }
        VirtualUiPreviewOverlay p = preview;
        if (p != null) {
            // 即使 changed=false（capture 的 flushPendingFrame 已提前应用最新帧并推进 appliedSeq），
            // 排队中的预览刷新也必须重绘一次，否则预览会漏掉最后一帧。
            p.onFrameUpdated();
        }
        // flush 期间若有新帧到来（当时 applyScheduled 还是 true 没再调度），补一次，避免丢最后一帧。
        if (isPreviewActive()) {
            boolean more;
            synchronized (frameLock) {
                more = stagingSeq != appliedSeq;
            }
            if (more) {
                scheduleFrameApply();
            }
        }
    }

    /** 主线程：预览从最小化恢复/首次显示时调用，有未消费的帧就补一次刷新。 */
    void requestFrameRefresh() {
        boolean more;
        synchronized (frameLock) {
            more = stagingSeq != appliedSeq;
        }
        if (more) {
            scheduleFrameApply();
        } else {
            VirtualUiPreviewOverlay p = preview;
            if (p != null) {
                p.onFrameUpdated();
            }
        }
    }

    Bitmap getLatestFrame() {
        return latestFrame;
    }

    int getFrameCount() {
        return frames;
    }

    private void runScript() {
        String error = null;
        try {
            LogManager.setThreadSource(LogSource.SCRIPT);
            LogManager.setThreadTag(scriptName);
            // 用 VirtualUiWindow 作为上下文：wumin.android_context 拿到它后
            // resources._owner() 能认出虚拟屏宿主并拿到 scriptId（自动清理才有归属）。
            VirtualUiWindow hostWindow = window;
            if (hostWindow == null) {
                throw new IllegalStateException("虚拟屏窗口门面未创建");
            }
            PythonRunner.Result r = PythonRunner.execute(hostWindow,
                    PythonRunner.Request.ui(scriptPath, scriptId, debug));
            if (r != null && !r.succeeded()) {
                error = r.error();
            }
        } catch (Throwable t) {
            error = t.getClass().getSimpleName() + ": " + t.getMessage();
            VirtualUiLog.error("虚拟屏脚本异常退出", t);
        } finally {
            LogManager.clearThreadTag();
            LogManager.clearThreadSource();
        }
        final String exitError = error;
        main.post(() -> onScriptExited(exitError));
    }

    private void onScriptExited(String error) {
        scriptFinished = true;
        if (error != null) {
            lastError = error;
            VirtualUiLog.warn("虚拟屏脚本退出（错误）: " + error);
        } else {
            VirtualUiLog.record("虚拟屏脚本正常结束");
        }
        UiDebugTerminalState.write(appContext, scriptId, scriptPath, requestId, startedAt, error);
        cleanup("script-exit");
        UiDebugSessionManager.get().hostExited(this);
    }

    /** 由 wumin.ui 的 App.stop()/host.finish_activity() 触发（主线程）。 */
    void requestStopFromUi() {
        requestStop("ui-finish");
    }

    /** 主线程调用。 */
    @Override
    public void requestStop(String reason) {
        if (!running || stopping) {
            return;
        }
        stopping = true;
        VirtualUiLog.record("停止虚拟屏会话: " + reason);
        VirtualUiWindow w = window;
        if (w != null) {
            w.emit("pause", "");
            w.emit("stop", "");
            w.emit("destroy", "");
        }
        // 不在会话里另设超时：由 UiDebugSessionManager 的统一清理时限决定强制结束进程。
        UiDebugSessionManager.get().onHostStopRequested(reason);
    }

    /** Python 的 App teardown 完成后调用（主线程）。 */
    void onUiDestroyHandled() {
        VirtualUiLog.record("Python 已处理 destroy 事件");
    }

    private void onPresentationDismissed() {
        if (cleaning || !running) {
            return;
        }
        VirtualUiLog.warn("Presentation 被系统/外部 dismiss");
        requestStop("presentation-dismissed");
    }

    /** 幂等收尾；主线程调用。 */
    private void cleanup(String reason) {
        if (cleaning) {
            return;
        }
        cleaning = true;
        running = false;
        VirtualUiLog.record("清理虚拟屏会话 (" + reason + ")");
        VirtualUiWindow w = window;
        window = null;
        if (w != null) {
            w.shutdown();
        }
        VirtualUiPreviewOverlay p = preview;
        preview = null;
        if (p != null) {
            p.hide();
        }
        VirtualUiPresentation pres = presentation;
        presentation = null;
        if (pres != null) {
            try {
                if (pres.isShowing()) {
                    pres.dismiss();
                }
            } catch (Throwable t) {
                VirtualUiLog.warn("dismiss Presentation 失败: " + t);
            }
        }
        VirtualUiBackend.VirtualUiDisplay d = display;
        display = null;
        if (d != null) {
            d.release();
        }
        android.media.ImageReader ir = imageReader;
        imageReader = null;
        if (ir != null) {
            try {
                ir.setOnImageAvailableListener(null, null);
                ir.close();
            } catch (Throwable ignored) {
            }
        }
        android.os.HandlerThread ft = frameThread;
        frameThread = null;
        if (ft != null) {
            ft.quitSafely();
        }
        synchronized (frameLock) {
            Bitmap lf = latestFrame;
            latestFrame = null;
            if (lf != null) {
                lf.recycle();
            }
            staging = null;
            packBuf = null;
            stagingLen = 0;
            stagingSeq = 0;
            appliedSeq = 0;
            applyScheduled = false;
        }
        frames = 0;
        try {
            PythonRunner.clearScriptObjects(scriptId);
        } catch (Throwable ignored) {
        }
    }

    // ---------------- debug status / capture ----------------

    @Override
    public String mode() {
        return "virtual";
    }

    @Override
    public String requestId() {
        return requestId;
    }

    @Override
    public boolean isQuiescent() {
        return scriptFinished;
    }

    @Override
    public JSONObject statusJson() throws Exception {
        JSONObject o = new JSONObject();
        o.put("mode", "virtual");
        o.put("running", running);
        o.put("pid", android.os.Process.myPid());
        o.put("scriptId", scriptId);
        o.put("scriptPath", scriptPath);
        o.put("requestId", requestId);
        o.put("scriptName", scriptName);
        o.put("debug", debug);
        o.put("backend", backend == null ? "" : backend.id());
        VirtualUiBackend.VirtualUiDisplay d = display;
        o.put("displayId", d == null ? -1 : d.getDisplayId());
        o.put("size", width + "x" + height + "@" + dpi);
        o.put("width", width);
        o.put("height", height);
        o.put("dpi", dpi);
        o.put("stopping", stopping);
        o.put("scriptFinished", scriptFinished);
        o.put("startedAt", startedAt);
        if (createdAt > 0) {
            o.put("uptimeMs", SystemClock.elapsedRealtime() - createdAt);
        }
        String err = lastError;
        o.put("lastError", err == null ? JSONObject.NULL : err);
        VirtualUiPresentation pres = presentation;
        View root = pres == null ? null : pres.getContentRoot();
        if (root != null) {
            o.put("rootAttached", root.isAttachedToWindow());
            o.put("rootSize", root.getWidth() + "x" + root.getHeight());
            o.put("rootDisplayId", root.getDisplay() == null ? -1 : root.getDisplay().getDisplayId());
        }
        VirtualUiPreviewOverlay p = preview;
        o.put("previewShowing", p != null && p.isShowing());
        o.put("previewMinimized", p != null && p.isMinimized());
        o.put("previewFrames", frames);
        return o;
    }

    @Override
    public Bitmap captureBitmap() throws Exception {
        // 按需截图：即使预览最小化/没打开（没有主线程刷新），也先把暂存区最新帧写入 latestFrame。
        flushPendingFrame();
        if (latestFrame == null || latestFrame.isRecycled()) {
            throw new IllegalStateException("虚拟屏还没有收到画面（等虚拟屏画出首帧再抓）");
        }
        Bitmap copy = latestFrame.copy(Bitmap.Config.ARGB_8888, false);
        if (copy == null) {
            throw new IllegalStateException("复制虚拟屏帧失败");
        }
        return copy;
    }

    @Override
    public String captureSource() {
        return "virtual-display";
    }

    @Override
    public void dispatchBack() {
        VirtualUiWindow w = window;
        if (w != null) {
            w.dispatchBack();
        }
    }
}
