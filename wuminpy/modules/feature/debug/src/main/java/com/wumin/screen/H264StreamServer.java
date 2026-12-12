package com.wumin.screen;

import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.projection.MediaProjection;
import android.util.Log;
import android.view.Surface;

import java.io.DataOutputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;

public class H264StreamServer {
    private static final String TAG = "H264StreamServer";
    private final int PORT = 8081;
    private boolean isRunning = false;

    private int mWidth;
    private int mHeight;
    private int mDensity;

    private MediaProjection mMediaProjection;
    private MediaCodec mMediaCodec;
    private VirtualDisplay mVirtualDisplay;

    // ✅ 提升为全局变量，方便在 stop() 中随时掐断阻塞
    private ServerSocket mServerSocket;
    private Socket mClientSocket;
    // 🌟 1. 增加一个断线回调接口
    public interface Callback {
        void onConnectionLost();
        void onServerReady();
    }
    private Callback mCallback;
    public void setCallback(Callback callback) { this.mCallback = callback; }

    private boolean bindLoopback = true;

    public H264StreamServer(MediaProjection mediaProjection, int width, int height, int density) {
        this.mMediaProjection = mediaProjection;
        this.mWidth = width;
        this.mHeight = height;
        this.mDensity = density;
    }

    /** true 时只监听 127.0.0.1，避免同网段的人直接看到屏幕。 */
    public void setBindLoopback(boolean loopback) {
        this.bindLoopback = loopback;
    }

    public void start() {
        if (isRunning) return;
        isRunning = true;

        new Thread(() -> {
            try {
                // 🌟 核心修复 1：启用端口复用，防止 TIME_WAIT 状态导致绑定失败
                mServerSocket = new ServerSocket();
                mServerSocket.setReuseAddress(true);
                java.net.InetAddress addr = bindLoopback
                        ? java.net.InetAddress.getByName("127.0.0.1") : null;
                mServerSocket.bind(new java.net.InetSocketAddress(addr, PORT));

                isRunning = true;
                Log.i(TAG, "H264 视频流服务器已启动: " + (bindLoopback ? "127.0.0.1" : "0.0.0.0") + ":" + PORT);

                // 🌟 通知上层服务器已就绪，VS Code 可以连接了
                if (mCallback != null) {
                    mCallback.onServerReady();
                }

                while (isRunning) {
                    // 阻塞等待 VS Code 连接
                    mClientSocket = mServerSocket.accept();
                    Log.i(TAG, "VS Code 视频流已连接！开始硬件编码推流...");

                    OutputStream out = mClientSocket.getOutputStream();
                    startEncodingAndStreaming(out);
                }
            } catch (Exception e) {
                // 如果是人为调用 stop() 导致的 Socket 关闭，则不打印异常
                if (isRunning) {
                    Log.e(TAG, "视频服务器异常", e);
                }
            }
        }).start();
    }

    public void stop() {
        isRunning = false;
        Log.i(TAG, "正在关闭视频流服务器与释放 8081 端口...");

        // 🌟 核心修复 2：强行关闭 ServerSocket，立刻释放 8081 端口
        try {
            if (mServerSocket != null) {
                mServerSocket.close();
                mServerSocket = null;
            }
        } catch (Exception e) {
            Log.e(TAG, "关闭 ServerSocket 异常", e);
        }

        // 🌟 核心修复 3：强行踢掉当前连着的 VS Code 客户端
        try {
            if (mClientSocket != null) {
                mClientSocket.close();
                mClientSocket = null;
            }
        } catch (Exception e) {
            Log.e(TAG, "关闭 ClientSocket 异常", e);
        }

        // 最后释放硬件编码器
        releaseEncoder();
    }

    private void startEncodingAndStreaming(OutputStream out) {
        try {
            MediaFormat format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, mWidth, mHeight);
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            format.setInteger(MediaFormat.KEY_BIT_RATE, 4000000); // 4Mbps 码率
            format.setInteger(MediaFormat.KEY_FRAME_RATE, 60);    // 60 帧
            format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1); // 每秒 1 个关键帧

            mMediaCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            mMediaCodec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            Surface inputSurface = mMediaCodec.createInputSurface();

            // 🌟 注意：不能同时使用 AUTO_MIRROR 和 OWN_CONTENT_ONLY，会导致黑屏
            mVirtualDisplay = mMediaProjection.createVirtualDisplay(
                    "VSCodeScreen", mWidth, mHeight, mDensity,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR |
                            DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC,
                    inputSurface, null, null);

            mMediaCodec.start();

            MediaCodec.BufferInfo bufferInfo = new MediaCodec.BufferInfo();
            byte[] configData = null;

            DataOutputStream dos = new DataOutputStream(out);

            while (isRunning) {
                int outputBufferIndex = mMediaCodec.dequeueOutputBuffer(bufferInfo, 10000);
                if (outputBufferIndex >= 0) {
                    ByteBuffer outputBuffer = mMediaCodec.getOutputBuffer(outputBufferIndex);
                    byte[] outData = new byte[bufferInfo.size];
                    outputBuffer.get(outData);

                    try {
                        if ((bufferInfo.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                            configData = ensureAnnexBStartCode(outData);
                        } else if ((bufferInfo.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0 && configData != null) {
                            byte[] keyframe = new byte[configData.length + outData.length];
                            System.arraycopy(configData, 0, keyframe, 0, configData.length);
                            System.arraycopy(outData, 0, keyframe, configData.length, outData.length);

                            dos.writeInt(keyframe.length);
                            dos.write(keyframe);
                            dos.flush();
                        } else {
                            dos.writeInt(outData.length);
                            dos.write(outData);
                            dos.flush();
                        }
                    } catch (Exception e) {
                        Log.w(TAG, "⚠️ 写入数据失败，数据线可能被直接拔出！");

                        // 🌟 核心修改 1：遇到异常不仅要跳出内循环，还要切断外层循环！
                        // 否则外层循环会再次回到 mServerSocket.accept() 变成僵尸进程
                        isRunning = false;

                        // 🌟 核心修改 2：触发回调，通知 Service 赶紧自杀
                        if (mCallback != null) {
                            mCallback.onConnectionLost();
                        }
                        break;
                    }
                    mMediaCodec.releaseOutputBuffer(outputBufferIndex, false);
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "硬件编码器异常", e);
        } finally {
            // 当推流循环结束（客户端断开，或人为停止），安全释放当前编码器资源
            releaseEncoder();
        }
    }

    /**
     * 确保 H.264 数据以 Annex B 起始码 (0x00 0x00 0x00 0x01) 开头。
     * 某些设备的 MediaCodec 输出的 CSD (SPS/PPS) 不带起始码，JMuxer 无法解析。
     */
    private static byte[] ensureAnnexBStartCode(byte[] data) {
        if (data == null || data.length == 0) return data;
        // 检查是否已有 4-byte 起始码 0x00 0x00 0x00 0x01
        if (data.length >= 4 && data[0] == 0x00 && data[1] == 0x00 && data[2] == 0x00 && data[3] == 0x01) {
            return data;
        }
        // 检查是否已有 3-byte 起始码 0x00 0x00 0x01
        if (data.length >= 3 && data[0] == 0x00 && data[1] == 0x00 && data[2] == 0x01) {
            byte[] fixed = new byte[data.length + 1];
            fixed[0] = 0x00;
            System.arraycopy(data, 0, fixed, 1, data.length);
            return fixed;
        }
        // 没有起始码，补上完整的 4-byte 起始码
        byte[] fixed = new byte[data.length + 4];
        fixed[0] = 0x00; fixed[1] = 0x00; fixed[2] = 0x00; fixed[3] = 0x01;
        System.arraycopy(data, 0, fixed, 4, data.length);
        return fixed;
    }

    // ✅ 安全的编码器释放逻辑，防止重复释放导致崩溃
    private synchronized void releaseEncoder() {
        try {
            if (mVirtualDisplay != null) {
                mVirtualDisplay.release();
                mVirtualDisplay = null;
            }
            if (mMediaCodec != null) {
                mMediaCodec.stop();
                mMediaCodec.release();
                mMediaCodec = null;
            }

            // 🌟 核心修复：通知 Android 系统彻底结束录屏会话，消灭状态栏的录屏图标！
            if (mMediaProjection != null) {
                mMediaProjection.stop();
                mMediaProjection = null;
            }

        } catch (Exception e) {
            Log.e(TAG, "释放编码器时发生异常", e);
        }
    }
}