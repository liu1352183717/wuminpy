package com.wumin.debug;

import android.util.Log;

import com.wumin.logger.LogEntry;
import com.wumin.logger.LogForwarder;
import com.wumin.logger.LogManager;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.security.SecureRandom;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class VSCodeDebugServer implements LogForwarder {
    private static final String TAG = "VSCodeDebugServer";
    private static VSCodeDebugServer instance;

    /** Token required for LAN mode authentication. Null in ADB mode. */
    private String mLanToken;

    // 通信模式：ADB (USB 线缆) 和 LAN (无线局域网)
    public enum DebugMode {ADB, LAN}

    private ServerSocket serverSocket;
    private boolean isRunning = false;
    private DebugMode currentMode = null;
    private WuminFileServer fileServer;

    public interface CommandListener {
        void onRunScript(String scriptName);

        void onPushFile(String relativePath, String base64Content);

        void onRequestScreen();

        void onDebugScript(String scriptName);

        void onStopScreen();

        // 👇 🌟 新增的两个终端控制接口
        void onStartTerminal();

        void onStopTerminal();

        // 👇 🌟 新增：请求 UI 节点树
        void onDumpUITree();

        // 👇 🌟 新增：无障碍手势操作
        void onGestureClick(int x, int y);

        void onGestureSwipe(int startX, int startY, int endX, int endY, int duration);

        void onGestureBack();

        JSONObject onInvoke(JSONObject request);
    }

    private CommandListener commandListener;

    public void setCommandListener(CommandListener listener) {
        this.commandListener = listener;
    }

    // 封装客户端连接
    private static class ClientConnection {
        Socket socket;
        PrintWriter writer;

        ClientConnection(Socket socket, PrintWriter writer) {
            this.socket = socket;
            this.writer = writer;
        }
    }

    private final CopyOnWriteArrayList<ClientConnection> clients = new CopyOnWriteArrayList<>();
    // 单线程池：确保发送操作按顺序执行，绝对不卡主线程
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();

    private VSCodeDebugServer() {
    }

    public static synchronized VSCodeDebugServer getInstance() {
        if (instance == null) {
            instance = new VSCodeDebugServer();
            LogManager.getInstance().setForwarder(instance);
        }
        return instance;
    }

    // 暴露状态供 UI 互斥逻辑使用
    public boolean isRunning() {
        return isRunning;
    }

    public DebugMode getCurrentMode() {
        return currentMode;
    }

    /** Get the LAN authentication token, or null in ADB mode. */
    public String getLanToken() {
        return mLanToken;
    }

    /**
     * Start the debug server. In LAN mode, generates a random token
     * displayed to the user and required from the VS Code client.
     */
    public synchronized void start(DebugMode mode, int port) {
        if (isRunning) stop();

        isRunning = true;
        currentMode = mode;

        // Generate LAN authentication token
        if (mode == DebugMode.LAN) {
            mLanToken = String.format("%06d", new SecureRandom().nextInt(1000000));
            android.util.Log.i(TAG,
                    "══════════════════════════════════════════\n"
                    + "  LAN 调试 Token: " + mLanToken + "\n"
                    + "  在 VS Code 中输入此 6 位数字以连接\n"
                    + "══════════════════════════════════════════");
        } else {
            mLanToken = null;
        }

        try {
            // ADB 模式只绑回环；LAN 模式绑全网卡但敏感接口要 token
            fileServer = new WuminFileServer(8082, mode == DebugMode.ADB, mLanToken);
            fileServer.start();
            Log.i(TAG, "HTTP 文件服务器已启动 (8082)");
        } catch (Exception e) {
            Log.e(TAG, "HTTP启动失败", e);
        }

        new Thread(() -> {
            try {
                InetAddress bindAddr = (mode == DebugMode.ADB) ? InetAddress.getByName("127.0.0.1") : null;
                serverSocket = new ServerSocket(port, 50, bindAddr);

                Log.i(TAG, "调试中枢已启动: " + (bindAddr == null ? "0.0.0.0" : bindAddr.getHostAddress()) + ":" + port);

                while (isRunning) {
                    Socket clientSocket = serverSocket.accept();
                    Log.i(TAG, "已连接一个 VS Code 客户端: " + clientSocket.getInetAddress());

                    PrintWriter writer = new PrintWriter(clientSocket.getOutputStream(), true);
                    ClientConnection connection = new ClientConnection(clientSocket, writer);

                    // ── LAN mode: require token authentication ──
                    if (mode == DebugMode.LAN && mLanToken != null) {
                        try {
                            BufferedReader authReader = new BufferedReader(
                                    new InputStreamReader(clientSocket.getInputStream()));
                            // Set a 5-second timeout for auth
                            clientSocket.setSoTimeout(5000);
                            String authLine = authReader.readLine();
                            clientSocket.setSoTimeout(0);

                            JSONObject authMsg = new JSONObject(authLine != null ? authLine : "{}");
                            String clientToken = authMsg.optString("token", "");
                            if (!mLanToken.equals(clientToken)) {
                                JSONObject reject = new JSONObject();
                                reject.put("type", "handshake");
                                reject.put("status", "rejected");
                                reject.put("error", "Invalid or missing token");
                                writer.println(reject.toString());
                                writer.flush();
                                Log.w(TAG, "拒绝未认证连接: " + clientSocket.getInetAddress());
                                clientSocket.close();
                                continue;
                            }
                        } catch (Exception e) {
                            Log.w(TAG, "认证失败: " + e.getMessage());
                            clientSocket.close();
                            continue;
                        }
                    }

                    clients.add(connection);

                    try {
                        JSONObject handshake = new JSONObject();
                        handshake.put("type", "handshake");
                        handshake.put("status", "ok");
                        writer.println(handshake.toString());
                        writer.flush();
                    } catch (Exception e) {
                    }
                    // ==========================================
                    // 持续监听当前客户端发来的指令
                    // ==========================================
                    final PrintWriter responseWriter = writer;
                    com.wumin.core.util.ThreadPools.IO.execute(() -> {
                        try {
                            BufferedReader reader = new BufferedReader(new InputStreamReader(clientSocket.getInputStream()));
                            String line;
                            // 按行读取 JSON
                            while ((line = reader.readLine()) != null) {
                                if (line.trim().isEmpty()) continue;

                                try {
                                    JSONObject json = new JSONObject(line);
                                    String action = json.optString("action");

                                    if (commandListener != null) {
                                        if ("run".equals(action)) {
                                            commandListener.onRunScript(json.optString("script"));
                                        } else if ("push".equals(action)) {
                                            commandListener.onPushFile(json.optString("path"), json.optString("content"));
                                        } else if ("request_screen".equals(action)) {
                                            commandListener.onRequestScreen();
                                        } else if ("stop_screen".equals(action)) {
                                            commandListener.onStopScreen();
                                        } else if ("debug".equals(action)) {
                                            commandListener.onDebugScript(json.optString("script"));
                                        }// 👇 🌟 新增：拦截终端控制指令并触发回调
                                        else if ("start_terminal".equals(action)) {
                                            commandListener.onStartTerminal();
                                        } else if ("stop_terminal".equals(action)) {
                                            commandListener.onStopTerminal();
                                        }// 👇 🌟 新增：请求 UI 节点树
                                        else if ("dump_ui_tree".equals(action)) {
                                            commandListener.onDumpUITree();
                                        } else if ("gesture_click".equals(action)) {
                                            commandListener.onGestureClick(json.optInt("x"), json.optInt("y"));
                                        } else if ("gesture_swipe".equals(action)) {
                                            commandListener.onGestureSwipe(
                                                    json.optInt("startX"), json.optInt("startY"),
                                                    json.optInt("endX"), json.optInt("endY"),
                                                    json.optInt("duration", 300));
                                        } else if ("gesture_back".equals(action)) {
                                            commandListener.onGestureBack();
                                        } else if ("invoke".equals(action)) {
                                            String requestId = json.optString("request_id", "");
                                            JSONObject request = json.optJSONObject("params");
                                            if (request == null) {
                                                request = new JSONObject();
                                            }
                                            JSONObject finalRequest = request;
                                            ioExecutor.execute(() -> {
                                                JSONObject response = new JSONObject();
                                                try {
                                                    response.put("type", "invoke_result");
                                                    response.put("request_id", requestId);
                                                    JSONObject result = commandListener != null
                                                            ? commandListener.onInvoke(finalRequest)
                                                            : null;
                                                    if (result == null) {
                                                        response.put("ok", false);
                                                        response.put("error", "No command listener");
                                                    } else {
                                                        response.put("ok", result.optBoolean("ok", true));
                                                        if (result.has("data")) {
                                                            response.put("data", result.get("data"));
                                                        }
                                                        if (result.has("error")) {
                                                            response.put("error", result.get("error"));
                                                        }
                                                    }
                                                } catch (Exception e) {
                                                    Log.e(TAG, "Invoke command failed", e);
                                                    try {
                                                        response.put("ok", false);
                                                        response.put("error", String.valueOf(e.getMessage()));
                                                    } catch (Exception ignored) {
                                                    }
                                                }
                                                responseWriter.println(response.toString());
                                                responseWriter.flush();
                                            });
                                        }
                                    }
                                } catch (Exception e) {
                                    Log.e(TAG, "解析 VS Code 指令失败: " + line);
                                }
                            }
                        } catch (Exception e) {
                            if (isRunning) Log.e(TAG, "VS Code 客户端断开连接");
                        } finally {
                            clients.remove(connection);
                            try {
                                clientSocket.close();
                            } catch (Exception ignore) {
                            }
                        }
                    });
                }
            } catch (Exception e) {
                if (isRunning) Log.e(TAG, "服务器异常: " + e.getMessage());
            }
        }).start();
    }

    /**
     * 关闭服务器并掐断所有连接
     */
    public synchronized void stop() {


        if (!isRunning) return;

        Log.i(TAG, "正在关闭调试中枢...");
        isRunning = false;
        currentMode = null;
        mLanToken = null;

        if (fileServer != null) {
            fileServer.stop();
            fileServer = null;
        }
        try {
            if (serverSocket != null) serverSocket.close();
            for (ClientConnection conn : clients) {
                if (conn.socket != null && !conn.socket.isClosed()) {
                    conn.socket.close();
                }
            }
            clients.clear();
        } catch (Exception e) {
            e.printStackTrace();
        }

    }

    /**
     * [Android -> VS Code] 发送代码执行日志
     */
    public void sendLog(LogEntry entry) {
        if (!isRunning || clients.isEmpty()) return;

        ioExecutor.execute(() -> {
            try {
                JSONObject json = new JSONObject();
                json.put("type", "log");
                json.put("isError", entry.isError());
                json.put("text", entry.getText());
                json.put("source", entry.getSource().name());
                json.put("processName", entry.getProcessName());
                if (entry.getCrashStack() != null) {
                    json.put("crashStack", entry.getCrashStack());
                }

                String payload = json.toString();
                for (ClientConnection conn : clients) {
                    conn.writer.println(payload);
                    conn.writer.flush();
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
        });
    }

    /**
     * [Android -> VS Code] 主动下发控制指令/状态回调 (如: 同意/拒绝投屏)
     */
        @Override
    public void sendCrashLog(LogEntry entry) {
        // 崩溃日志特殊处理：使用 error 类型并附带完整堆栈
        if (!isRunning || clients.isEmpty()) return;

        ioExecutor.execute(() -> {
            try {
                JSONObject json = new JSONObject();
                json.put("type", "crash");
                json.put("source", entry.getSource().name());
                json.put("text", entry.getText());
                json.put("processName", entry.getProcessName());
                if (entry.getCrashStack() != null) {
                    json.put("crashStack", entry.getCrashStack());
                }

                String payload = json.toString();
                for (ClientConnection conn : clients) {
                    conn.writer.println(payload);
                    conn.writer.flush();
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
        });
    }

    /**
     * [Android -> VS Code] 主动下发控制指令/状态回调 (如: 同意/拒绝投屏)
     */
    public void sendCommandToVSCode(String action) {
        if (!isRunning || clients.isEmpty()) return;

        ioExecutor.execute(() -> {
            try {
                JSONObject json = new JSONObject();
                json.put("type", "command");
                json.put("action", action);

                String payload = json.toString();
                for (ClientConnection conn : clients) {
                    conn.writer.println(payload);
                    conn.writer.flush(); // 强制刷新缓冲区，确保实时到达
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
        });
    }

    /**
     * 发送自定义 JSON 命令到 VS Code（字段可自由扩展）
     */
    public void sendCommandToVSCode(JSONObject commandData) {
        if (!isRunning || clients.isEmpty()) return;

        ioExecutor.execute(() -> {
            try {
                // 自动注入 type 字段，标识这是一条命令
                commandData.put("type", "command");
                String payload = commandData.toString();
                for (ClientConnection conn : clients) {
                    conn.writer.println(payload);
                    conn.writer.flush();
                }
            } catch (Exception e) {
                Log.e(TAG, "发送自定义命令失败", e);
            }
        });
    }
}
