package com.wumin.wuminpy;

import android.content.Intent;
import android.os.Build;
import android.util.Base64;
import com.wumin.logger.AppLog;

import com.wumin.automation.AutoRuntime;
import com.wumin.core.AppConfig;
import com.wumin.core.ScriptRuntime;
import com.wumin.core.ServiceRegistry;
import com.wumin.core.script.ScriptInfo;
import com.wumin.debug.VSCodeDebugServer;
import com.wumin.merminal.TerminalController;
import com.wumin.terminal.TerminalTcpBridge;
import com.wumin.python.ScriptManager;
import com.wumin.screen.ScreenCaptureService;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;

/**
 * 处理 VS Code 通过网络/ADB 发来的所有指令。
 * 从 MainActivity 抽离以保持其精简。
 */
public class VSCodeBridge {

    private static final String TAG = "VSCodeBridge";
    private final MainActivity activity;

    public VSCodeBridge(MainActivity activity) {
        this.activity = activity;
    }

    public void setup() {
        VSCodeDebugServer.getInstance().setCommandListener(new VSCodeDebugServer.CommandListener() {
            @Override
            public void onRunScript(String scriptName) {
                runRemoteScript(scriptName, false);
            }

            @Override
            public void onPushFile(String relativePath, String base64Content) {
                pushFile(relativePath, base64Content);
            }

            @Override
            public void onRequestScreen() {
                activity.runOnUiThread(() -> {
                    new androidx.appcompat.app.AlertDialog.Builder(activity)
                            .setTitle("投屏请求")
                            .setMessage("VS Code 请求查看和控制您的屏幕，是否允许？")
                            .setPositiveButton("允许", (dialog, which) -> activity.startScreenCapture())
                            .setNegativeButton("拒绝", (dialog, which) -> {
                                android.widget.Toast.makeText(activity, "已拒绝投屏", android.widget.Toast.LENGTH_SHORT).show();
                                VSCodeDebugServer.getInstance().sendCommandToVSCode("screen_rejected");
                            })
                            .setCancelable(false)
                            .show();
                });
            }

            @Override
            public void onStopScreen() {
                Intent serviceIntent = new Intent(activity, ScreenCaptureService.class);
                activity.stopService(serviceIntent);
                AppLog.i(TAG, "已接收到关闭指令，彻底停止后台录屏服务");
            }

            @Override
            public void onDebugScript(String scriptName) {
                runRemoteScript(scriptName, true);
            }

            @Override
            public void onStartTerminal() {
                activity.runOnUiThread(() -> {
                    AppLog.i(TAG, "收到 VS Code 请求：启动底层终端服务");

                    // 🌟 核心修复：强制确保 8083 TCP 服务器已启动
                    VSCodeDebugServer.DebugMode mode = VSCodeDebugServer.getInstance().getCurrentMode();
                    // 只有用户显式选择 LAN 模式时才监听全网卡
                    TerminalTcpBridge.INSTANCE.startServer(8083, mode != VSCodeDebugServer.DebugMode.LAN);

                    TerminalController.init(activity, ready -> {
                        if (ready) {
                            AppLog.i(TAG, "终端服务启动成功，通知 VS Code");
                            VSCodeDebugServer.getInstance().sendCommandToVSCode("terminal_ready");
                        } else {
                            AppLog.e(TAG, "终端服务启动失败");
                        }
                    });
                });
            }

            @Override
            public void onStopTerminal() {
                activity.runOnUiThread(() -> {
                    AppLog.i(TAG, "收到 VS Code 请求：关闭终端服务释放资源");
                    try {
                        TerminalTcpBridge.INSTANCE.stopServer();
                        TerminalController.release();
                        Intent serviceIntent = new Intent(activity, com.wumin.merminal.TerminalService.class);
                        activity.stopService(serviceIntent);
                    } catch (Exception e) {
                        AppLog.e(TAG, "关闭终端服务时发生异常", e);
                    }
                });
            }

            @Override
            public void onGestureClick(int x, int y) {
                AppLog.i(TAG, "无障碍手势点击: (" + x + ", " + y + ")");
                Executors.newSingleThreadExecutor().execute(() -> {
                    AutoRuntime.performClick(x, y);
                });
            }

            @Override
            public void onGestureSwipe(int startX, int startY, int endX, int endY, int duration) {
                AppLog.i(TAG, "无障碍手势滑动: (" + startX + "," + startY + ") -> (" + endX + "," + endY + ")");
                Executors.newSingleThreadExecutor().execute(() -> {
                    AutoRuntime.performSwipe(startX, startY, endX, endY, duration);
                });
            }

            @Override
            public void onGestureBack() {
                AppLog.i(TAG, "无障碍全局返回键");
                AutoRuntime.performBack();
            }

            @Override
            public void onDumpUITree() {
                AppLog.i(TAG, "=== 收到 VS Code 请求：导出 UI 节点树 ===");
                Executors.newSingleThreadExecutor().execute(() -> {
                    try {
                        JSONObject response = new JSONObject();
                        response.put("action", "ui_tree");

                        if (!AutoRuntime.isServiceConnected()) {
                            AppLog.w(TAG, "无障碍服务未运行，无法导出节点树");
                            response.put("error", "无障碍服务未运行，请在手机端开启无障碍权限");
                            VSCodeDebugServer.getInstance().sendCommandToVSCode(response);
                            return;
                        }

                        AppLog.i(TAG, "开始遍历窗口获取节点树...");
                        JSONObject treeData = AutoRuntime.dumpFullTreeForVSCode();
                        response.put("data", treeData);
                        AppLog.i(TAG, "节点树导出完成，准备发送到 VS Code");
                        VSCodeDebugServer.getInstance().sendCommandToVSCode(response);
                        AppLog.i(TAG, "节点树已发送到 VS Code");
                    } catch (Exception e) {
                        AppLog.e(TAG, "导出 UI 节点树失败", e);
                        try {
                            JSONObject errResponse = new JSONObject();
                            errResponse.put("action", "ui_tree");
                            errResponse.put("error", "导出节点树异常: " + e.getMessage());
                            VSCodeDebugServer.getInstance().sendCommandToVSCode(errResponse);
                        } catch (Exception ignored) {}
                    }
                });
            }
            @Override
            public JSONObject onInvoke(JSONObject request) {
                if (!BuildConfig.DEBUG) {
                    return error("invoke is disabled in release builds");
                }
                String command = request.optString("command", "ping");
                try {
                    switch (command) {
                        case "ping": {
                            JSONObject data = new JSONObject();
                            data.put("package", activity.getPackageName());
                            data.put("version", activity.getPackageManager()
                                    .getPackageInfo(activity.getPackageName(), 0).versionName);
                            data.put("model", Build.MODEL);
                            data.put("sdk", Build.VERSION.SDK_INT);
                            data.put("script_dir", AppConfig.getScriptDirPath());
                            return ok(data);
                        }
                        case "list_scripts": {
                            JSONArray scripts = new JSONArray();
                            File root = AppConfig.ensureScriptDir();
                            if (root.exists()) {
                                List<File> files = new ArrayList<>();
                                collectPythonFiles(root, root, files);
                                for (File file : files) {
                                    JSONObject item = new JSONObject();
                                    item.put("path", relativePath(root, file));
                                    item.put("size", file.length());
                                    scripts.put(item);
                                }
                            }
                            JSONObject data = new JSONObject();
                            data.put("scripts", scripts);
                            return ok(data);
                        }
                        case "list_builtin_examples": {
                            JSONArray examples = new JSONArray();
                            File root = AppConfig.ensureInternalExampleDir();
                            if (root.exists()) {
                                List<File> files = new ArrayList<>();
                                collectPythonFiles(root, root, files);
                                for (File file : files) {
                                    JSONObject item = new JSONObject();
                                    item.put("path", relativePath(root, file));
                                    item.put("size", file.length());
                                    examples.put(item);
                                }
                            }
                            JSONObject data = new JSONObject();
                            data.put("examples", examples);
                            return ok(data);
                        }
                        case "run_script":
                        case "debug_script": {
                            String scriptName = request.optString("script");
                            if (scriptName == null || scriptName.trim().isEmpty()) {
                                return error("script is required");
                            }
                            boolean debug = "debug_script".equals(command);
                            String scriptId = runRemoteScript(scriptName, debug);
                            JSONObject data = new JSONObject();
                            data.put("script", scriptName);
                            data.put("debug", debug);
                            data.put("script_id", scriptId);
                            return ok(data);
                        }
                        case "push_file": {
                            return pushFile(request.optString("path"), request.optString("content"));
                        }
                        case "dump_ui_tree": {
                            if (!AutoRuntime.isServiceConnected()) {
                                return error("accessibility service is not connected");
                            }
                            JSONObject data = new JSONObject();
                            data.put("tree", AutoRuntime.dumpFullTreeForVSCode());
                            return ok(data);
                        }
                        case "gesture_click": {
                            int x = request.optInt("x");
                            int y = request.optInt("y");
                            Executors.newSingleThreadExecutor().execute(() -> AutoRuntime.performClick(x, y));
                            return ok(new JSONObject().put("x", x).put("y", y));
                        }
                        case "gesture_swipe": {
                            int startX = request.optInt("startX");
                            int startY = request.optInt("startY");
                            int endX = request.optInt("endX");
                            int endY = request.optInt("endY");
                            int duration = request.optInt("duration", 300);
                            Executors.newSingleThreadExecutor().execute(() ->
                                    AutoRuntime.performSwipe(startX, startY, endX, endY, duration));
                            return ok(new JSONObject()
                                    .put("startX", startX)
                                    .put("startY", startY)
                                    .put("endX", endX)
                                    .put("endY", endY)
                                    .put("duration", duration));
                        }
                        case "gesture_back": {
                            AutoRuntime.performBack();
                            return ok(new JSONObject());
                        }
                        case "request_screen": {
                            onRequestScreen();
                            return ok(new JSONObject().put("accepted", false).put("waiting_user", true));
                        }
                        case "stop_screen": {
                            onStopScreen();
                            return ok(new JSONObject());
                        }
                        case "start_terminal": {
                            onStartTerminal();
                            return ok(new JSONObject().put("waiting_ready", true));
                        }
                        case "stop_terminal": {
                            onStopTerminal();
                            return ok(new JSONObject());
                        }
                        case "device_info": {
                            JSONObject data = new JSONObject();
                            data.put("manufacturer", Build.MANUFACTURER);
                            data.put("model", Build.MODEL);
                            data.put("device", Build.DEVICE);
                            data.put("sdk", Build.VERSION.SDK_INT);
                            data.put("release", Build.VERSION.RELEASE);
                            return ok(data);
                        }
                        case "list_running_scripts": {
                            ScriptRuntime runtime = ServiceRegistry.INSTANCE.get(ScriptRuntime.class);
                            if (runtime == null) {
                                return error("ScriptRuntime is not registered");
                            }
                            JSONArray scripts = new JSONArray();
                            List<ScriptInfo> all = runtime.getScriptListLive().getValue();
                            if (all != null) {
                                for (ScriptInfo info : all) {
                                    if (info.state == ScriptInfo.State.FINISHED) continue;
                                    JSONObject item = new JSONObject();
                                    item.put("id", info.id);
                                    item.put("path", info.filePath);
                                    item.put("state", info.state.name());
                                    item.put("elapsed_seconds", info.elapsedSeconds());
                                    scripts.put(item);
                                }
                            }
                            JSONObject data = new JSONObject();
                            data.put("scripts", scripts);
                            return ok(data);
                        }
                        case "stop_script": {
                            String scriptId = request.optString("script_id");
                            if (scriptId == null || scriptId.isEmpty()) {
                                return error("script_id is required");
                            }
                            ScriptRuntime runtime = ServiceRegistry.INSTANCE.get(ScriptRuntime.class);
                            if (runtime == null) {
                                return error("ScriptRuntime is not registered");
                            }
                            runtime.stopScript(scriptId);
                            return ok(new JSONObject().put("script_id", scriptId));
                        }
                        case "stop_all_scripts": {
                            ScriptRuntime runtime = ServiceRegistry.INSTANCE.get(ScriptRuntime.class);
                            if (runtime == null) {
                                return error("ScriptRuntime is not registered");
                            }
                            if (runtime instanceof ScriptManager) {
                                ((ScriptManager) runtime).stopAll();
                            } else {
                                return error("ScriptRuntime does not support stopAll");
                            }
                            return ok(new JSONObject());
                        }
                        case "script_logs": {
                            File logFile = new File(activity.getFilesDir(), "logs/script_logs.txt");
                            if (!logFile.exists()) {
                                return error("script log file does not exist");
                            }
                            List<String> allLines = java.nio.file.Files.readAllLines(logFile.toPath());
                            int limit = request.optInt("lines", 200);
                            if (limit <= 0) {
                                limit = 200;
                            }
                            int start = Math.max(0, allLines.size() - limit);
                            JSONArray lines = new JSONArray();
                            for (int i = start; i < allLines.size(); i++) {
                                lines.put(allLines.get(i));
                            }
                            JSONObject data = new JSONObject();
                            data.put("path", logFile.getAbsolutePath());
                            data.put("lines", lines);
                            return ok(data);
                        }
                        case "search_script_logs": {
                            String needle = request.optString("text");
                            if (needle == null || needle.isEmpty()) {
                                return error("text is required");
                            }
                            File logFile = new File(activity.getFilesDir(), "logs/script_logs.txt");
                            if (!logFile.exists()) {
                                return error("script log file does not exist");
                            }
                            List<String> allLines = java.nio.file.Files.readAllLines(logFile.toPath());
                            int maxLines = request.optInt("lines", 1000);
                            if (maxLines <= 0) {
                                maxLines = 1000;
                            }
                            int start = Math.max(0, allLines.size() - maxLines);
                            JSONArray matches = new JSONArray();
                            boolean found = false;
                            for (int i = start; i < allLines.size(); i++) {
                                String line = allLines.get(i);
                                if (line.contains(needle)) {
                                    found = true;
                                    matches.put(line);
                                }
                            }
                            JSONObject data = new JSONObject();
                            data.put("found", found);
                            data.put("matches", matches);
                            data.put("searched_lines", allLines.size() - start);
                            return ok(data);
                        }
                        default:
                            return error("unknown command: " + command);
                    }
                } catch (Exception e) {
                    AppLog.e(TAG, "invoke failed", e);
                    return error(e.getMessage());
                }
            }
        });
    }

    /**
     * 录屏权限被用户拒绝时通知 VS Code
     */
    public void notifyScreenRejected() {
        VSCodeDebugServer.getInstance().sendCommandToVSCode("screen_rejected");
    }

    /**
     * 录屏服务启动后通知 VS Code 并发送屏幕信息
     */
    public void notifyScreenAccepted(int width, int height) {
        VSCodeDebugServer.getInstance().sendCommandToVSCode("screen_accepted");
        try {
            org.json.JSONObject screenInfo = new org.json.JSONObject();
            screenInfo.put("action", "screen_info");
            screenInfo.put("width", width);
            screenInfo.put("height", height);
            VSCodeDebugServer.getInstance().sendCommandToVSCode(screenInfo);
        } catch (Exception e) {
            AppLog.e(TAG, "构建屏幕信息失败", e);
        }
    }

    private JSONObject ok(JSONObject data) {
        JSONObject result = new JSONObject();
        try {
            result.put("ok", true);
            result.put("data", data);
        } catch (Exception ignored) {
        }
        return result;
    }

    private JSONObject error(String message) {
        JSONObject result = new JSONObject();
        try {
            result.put("ok", false);
            result.put("error", message == null ? "unknown error" : message);
        } catch (Exception ignored) {
        }
        return result;
    }

    private JSONObject pushFile(String relativePath, String base64Content) {
        try {
            if (relativePath == null || relativePath.contains("..") || relativePath.startsWith("/")) {
                return error("rejected path");
            }
            byte[] fileData = Base64.decode(base64Content, Base64.DEFAULT);
            File remoteDir = AppConfig.ensureScriptDir();
            if (!remoteDir.exists()) {
                remoteDir.mkdirs();
            }
            File targetFile = new File(remoteDir, relativePath);
            String canonicalBase = remoteDir.getCanonicalPath();
            String canonicalTarget = targetFile.getCanonicalPath();
            if (!canonicalTarget.startsWith(canonicalBase + File.separator)
                    && !canonicalTarget.equals(canonicalBase)) {
                return error("path escapes script directory");
            }
            targetFile.getParentFile().mkdirs();
            try (FileOutputStream fos = new FileOutputStream(targetFile)) {
                fos.write(fileData);
            }
            return ok(new JSONObject()
                    .put("path", relativePath)
                    .put("bytes", fileData.length));
        } catch (Exception e) {
            AppLog.e(TAG, "push_file failed", e);
            return error(e.getMessage());
        }
    }

    private String runRemoteScript(String scriptName, boolean debug) {
        String fullPath = new File(AppConfig.ensureScriptDir(), scriptName).getAbsolutePath();
        ScriptRuntime runtime = ServiceRegistry.INSTANCE.get(ScriptRuntime.class);
        if (runtime == null) {
            throw new IllegalStateException("ScriptRuntime is not registered");
        }
        String scriptId = runtime.runScript(fullPath, debug);
        AppLog.i(TAG, "remote run accepted: " + fullPath + " id=" + scriptId);
        if (debug) {
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                VSCodeDebugServer.getInstance().sendCommandToVSCode("debug_ready");
            }, 1000);
        }
        return scriptId;
    }

    private void collectPythonFiles(File current, File root, List<File> output) {
        File[] children = current.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            if (child.isDirectory()) {
                collectPythonFiles(child, root, output);
            } else if (child.getName().endsWith(".py")) {
                output.add(child);
            }
        }
    }

    private String relativePath(File root, File file) {
        String rootPath = root.getAbsolutePath();
        String filePath = file.getAbsolutePath();
        if (filePath.startsWith(rootPath)) {
            return filePath.substring(Math.min(rootPath.length() + 1, filePath.length()));
        }
        return file.getName();
    }
}
