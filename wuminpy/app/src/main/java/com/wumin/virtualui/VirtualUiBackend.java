package com.wumin.virtualui;

import android.content.Context;
import android.view.Display;
import android.view.Surface;

/**
 * 虚拟屏后端接口：把「创建一块本进程能向上面挂窗口的虚拟显示屏」抽象出来。
 *
 * <p>当前只有应用内 {@link DisplayManagerBackend}（{@code DisplayManager.createVirtualDisplay}，
 * 不需要额外权限）。后续的 ADB / Shizuku 后端实现本接口并调用
 * {@link VirtualUiBackends#register(VirtualUiBackend)} 注册即可；会话、Presentation、
 * 预览悬浮窗、调试 socket 与 MCP 工具都不关心虚拟屏是怎么建出来的。</p>
 *
 * <p>约定：{@link #create} 返回的显示必须已可被 {@code DisplayManager.getDisplay(displayId)}
 * 拿到，并能作为 {@code Presentation} 的 display；后端自己负责释放。</p>
 */
public interface VirtualUiBackend {

    /** 稳定 id，例如 {@code "in-app"}、{@code "shizuku"}、{@code "adb"}。 */
    String id();

    /** 当前设备与权限条件下这个后端是否可用。 */
    boolean isAvailable(Context context);

    /**
     * 创建虚拟显示屏。
     *
     * @param surface 初始输出 surface；null 表示只做布局/View 树（不持续出帧）
     */
    VirtualUiDisplay create(Context context, String name, int width, int height, int dpi, Surface surface)
            throws Exception;

    /** 一块已创建的虚拟显示屏。 */
    interface VirtualUiDisplay {
        Display getDisplay();

        int getDisplayId();

        /** 切换输出 surface（预览窗口 / ImageReader / null）。 */
        void setSurface(Surface surface);

        /** 释放虚拟屏；调用方保证 Presentation 已先 dismiss。 */
        void release();
    }
}
