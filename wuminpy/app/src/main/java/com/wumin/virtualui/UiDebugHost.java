package com.wumin.virtualui;

import android.graphics.Bitmap;
import android.view.View;

import org.json.JSONObject;

/**
 * 统一 UI 调试宿主（原 UiDebugTarget）。两种显示模式各自实现：
 * FloatingUiHost（:ui_script 悬浮 Activity）/ VirtualUiSession（:ui_virtual 虚拟屏）。
 * 调试 socket 的 tree/text/click/tap/settext/resize/back/capture/status 只依赖本接口；
 * 生命周期（启动排队、去重、draining、空闲收尾）由 {@link UiDebugSessionManager} 统一管理。
 */
interface UiDebugHost {

    String mode();

    String requestId();

    /** 调试命令操作的根 View（tree 的 root 0、tap 的派发对象）。 */
    View getContentRootView();

    /** 会话状态 JSON（至少含 running/scriptId/scriptPath/requestId/mode/stopping…）。 */
    JSONObject statusJson() throws Exception;

    /** 主线程：把当前画面画成 Bitmap（不做 PNG 压缩/文件 IO，压缩由 UiDebugCapture 在服务线程做）。 */
    Bitmap captureBitmap() throws Exception;

    /** 截图来源标签：float=view-draw；virtual=virtual-display（无窗口 ImageReader 帧）。 */
    String captureSource();

    /** 触发 wumin.ui 的 on_back / 路由返回。主线程调用。 */
    void dispatchBack();

    /** 请求停止会话（主线程调用）；实现应幂等地结束窗口并走收尾流程。 */
    void requestStop(String reason);

    /** 脚本/清理是否已经真正返回（draining 等待用；避免早于 Python cleanup 杀进程）。 */
    boolean isQuiescent();
}
