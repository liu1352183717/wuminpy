package com.wumin.core;

import android.content.Context;

/**
 * 可选的 MediaProjection 整屏截图/录屏通道契约。
 *
 * <p>实现由 app 模块提供（经 {@code AppServices} 注册）：用户通过系统弹窗授权后，
 * 进程内维护一个 MediaProjection 会话，即可抓取整屏 PNG/JPEG 或录制 MP4。
 * automation 模块只通过本契约使用，不直接依赖 app 模块。</p>
 *
 * <p>未授权/会话未启动时 {@link #isActive(Context)} 为 false，截图方法返回 null；
 * 所有控制类方法返回 JSON 字符串信封（{@code {"ok":true,...}} / {@code {"ok":false,"error":"..."}}）。</p>
 */
public interface MediaProjectionBridge {
    /** 当前构建/设备是否支持该通道。 */
    boolean isSupported(Context context);

    /** 会话是否已授权并处于活动状态。 */
    boolean isActive(Context context);

    /** 发起系统录屏授权（需要用户点「立即开始」）。 */
    boolean requestPermission(Context context) throws Exception;

    /** 抓取当前整屏画面；支持 PNG/JPEG，超时或失败返回 null。 */
    byte[] capture(Context context, int timeoutMs, boolean jpeg, int quality);

    /** 会话状态：active/recording/宽高/录屏文件/最近错误等。 */
    String status(Context context) throws Exception;

    /** 开始录制 MP4（optionsJson 可含 name、bitrate）。 */
    String startRecording(Context context, String optionsJson) throws Exception;

    /** 停止录制并返回文件路径、字节数、时长。 */
    String stopRecording(Context context, String optionsJson) throws Exception;

    /** 重新把会话输出切回截图通道（恢复截图失败后的显式恢复路径）。 */
    String restoreCapture(Context context) throws Exception;

    /** 关闭会话（会先结束录制）。 */
    String stop(Context context) throws Exception;
}
