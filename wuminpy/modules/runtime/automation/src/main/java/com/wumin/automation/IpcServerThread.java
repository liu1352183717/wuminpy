package com.wumin.automation;

import android.net.LocalServerSocket;
import android.net.LocalSocket;
import com.wumin.logger.AppLog;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.util.List;

import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

public class IpcServerThread extends Thread {
    private static final String SOCKET_NAME = "com.wumin.automation.ipc";
    private static IpcServerThread currentThread;

    private LocalServerSocket serverSocket;
    private volatile boolean isRunning = false;

    // === 安全的生命周期管理 ===
    public static synchronized void startServer() {
        if (currentThread != null) {
            currentThread.stopServerInternal();
        }
        currentThread = new IpcServerThread();
        currentThread.start();
    }

    public static synchronized void stopServer() {
        if (currentThread != null) {
            currentThread.stopServerInternal();
            currentThread = null;
        }
    }

    private void stopServerInternal() {
        isRunning = false;
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (Exception ignored) {}
        }
        interrupt();
    }

    @Override
    public void run() {
        isRunning = true;
        int retryCount = 0;

        // 【核心修复】：5次退避重试算法，专治强杀后端口未释放的 Address already in use 异常！
        while (isRunning && retryCount < 5) {
            try {
                serverSocket = new LocalServerSocket(SOCKET_NAME);
                AppLog.i("IPC", "LocalSocket 服务端启动成功: " + SOCKET_NAME);
                AutoLog.log("IPC bind ok pid=" + android.os.Process.myPid());
                break; // 绑定成功，跳出重试循环
            } catch (Exception e) {
                AppLog.w("IPC", "LocalSocket 端口可能被残留进程占用，正在重试 (" + (retryCount + 1) + "/5)...");
                AutoLog.log("IPC bind retry " + (retryCount + 1) + " " + e);
                retryCount++;
                try {
                    Thread.sleep(400); // 等待 400ms 让 Linux 内核回收死掉的 Socket
                } catch (InterruptedException ie) {
                    break;
                }
            }
        }

        if (serverSocket == null) {
            AppLog.e("IPC", "LocalSocket 彻底绑定失败，IPC 通讯桥梁断裂！");
            AutoLog.log("IPC bind FAILED pid=" + android.os.Process.myPid());
            return;
        }

        try {
            while (isRunning) {
                // 阻塞等待 Python 连接
                LocalSocket clientSocket = serverSocket.accept();
                if (!isRunning) {
                    // 如果刚刚被唤醒但要求停止，立刻关闭并退出，避免已 accept 的 socket 泄漏。
                    try {
                        clientSocket.close();
                    } catch (Exception ignored) {
                    }
                    break;
                }

                // 只允许本应用自己的 Python 进程连接，防止其他 App 借用无障碍能力
                if (!isPeerTrusted(clientSocket)) {
                    AppLog.w("IPC", "拒绝非本应用的 IPC 连接");
                    try {
                        clientSocket.close();
                    } catch (Exception ignored) {
                    }
                    continue;
                }

                AppLog.i("IPC", "Python 脚本已连接！");
                try {
                    new Thread(new ClientHandler(clientSocket)).start();
                } catch (Throwable t) {
                    // 线程启动失败（如 OOM/权限异常）时关闭已 accept 的连接，避免 fd 泄漏。
                    AppLog.e("IPC", "启动 Python 连接处理线程失败", t);
                    try {
                        clientSocket.close();
                    } catch (Exception ignored) {
                    }
                }
            }
        } catch (Exception e) {
            if (isRunning) {
                AppLog.e("IPC", "LocalSocket 监听异常", e);
            }
        } finally {
            stopServerInternal(); // 线程退出前，确保资源被清理
        }
    }

    /** 校验 IPC 对端 uid，避免同机其他应用直接调用无障碍接口。 */
    private static boolean isPeerTrusted(LocalSocket socket) {
        try {
            android.net.Credentials credentials = socket.getPeerCredentials();
            if (credentials == null) return false;
            return credentials.getUid() == android.os.Process.myUid();
        } catch (Exception e) {
            AppLog.w("IPC", "读取对端凭据失败: " + e.getMessage());
            return false;
        }
    }

    // ================= 原有业务逻辑完全保留 =================
    private static class ClientHandler implements Runnable {
        private final LocalSocket socket;

        public ClientHandler(LocalSocket socket) {
            this.socket = socket;
        }

        @Override
        public void run() {
            BufferedReader reader = null;
            PrintWriter writer = null;
            try {
                reader = new BufferedReader(new InputStreamReader(socket.getInputStream()));
                writer = new PrintWriter(socket.getOutputStream(), true);

                String line;
                while ((line = reader.readLine()) != null) {
                    JSONObject cmd = new JSONObject(line);
                    handleCommand(cmd, writer);
                }
            } catch (Exception e) {
                AppLog.e("IPC", "与 Python 断开连接", e);
            } finally {
                if (writer != null) {
                    try {
                        writer.close();
                    } catch (Exception ignored) {
                    }
                }
                if (reader != null) {
                    try {
                        reader.close();
                    } catch (Exception ignored) {
                    }
                }
                try {
                    socket.close();
                } catch (Exception ignored) {
                }
            }
        }

        private void handleCommand(JSONObject cmd, PrintWriter writer) throws Exception {
            IpcCommandRegistry.handle(cmd, writer);
        }
    }
}
