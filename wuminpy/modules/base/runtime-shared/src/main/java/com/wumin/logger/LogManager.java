package com.wumin.logger;

import android.content.*;
import android.os.*;
import com.wumin.logger.AppLog;

import androidx.lifecycle.MutableLiveData;

import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;

public class LogManager {
    private static volatile LogManager instance;

    /** 有界环形日志缓冲：追加与淘汰均为 O(1)，快照时一次拷贝。 */
    private static final class LogRing {
        private final int capacity;
        private final ArrayDeque<LogEntry> entries;

        LogRing(int capacity) {
            this.capacity = capacity;
            this.entries = new ArrayDeque<>(Math.min(capacity, 256));
        }

        synchronized void add(LogEntry entry) {
            if (entries.size() >= capacity) entries.pollFirst();
            entries.addLast(entry);
        }

        synchronized void replaceAll(List<LogEntry> history) {
            entries.clear();
            for (LogEntry entry : history) {
                if (entries.size() >= capacity) entries.pollFirst();
                entries.addLast(entry);
            }
        }

        synchronized void clear() {
            entries.clear();
        }

        synchronized boolean isEmpty() {
            return entries.isEmpty();
        }

        synchronized List<LogEntry> snapshot() {
            return new ArrayList<>(entries);
        }
    }

    private final LogRing logs = new LogRing(5000);
    private final MutableLiveData<List<LogEntry>> liveLogs = new MutableLiveData<>();

    // 崩溃日志独立存储（不随clearAll清空）
    private final LogRing crashLogs = new LogRing(5000);
    private final MutableLiveData<List<LogEntry>> liveCrashLogs = new MutableLiveData<>();

    // 分类日志独立存储 —— 普通脚本 / AI脚本 / 插件进程
    private final LogRing scriptLogs = new LogRing(5000);
    private final MutableLiveData<List<LogEntry>> liveScriptLogs = new MutableLiveData<>(new ArrayList<>());

    private final LogRing aiLogs = new LogRing(5000);
    private final MutableLiveData<List<LogEntry>> liveAILogs = new MutableLiveData<>(new ArrayList<>());

    private final LogRing pluginLogs = new LogRing(5000);
    private final MutableLiveData<List<LogEntry>> livePluginLogs = new MutableLiveData<>(new ArrayList<>());

    private final LogRing systemLogs = new LogRing(5000);
    private final MutableLiveData<List<LogEntry>> liveSystemLogs = new MutableLiveData<>(new ArrayList<>());

    // UI 刷新防抖控制
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Object updateLock = new Object();
    private boolean updateScheduled;
    private boolean logsDirty;
    private boolean scriptDirty;
    private boolean aiDirty;
    private boolean pluginDirty;
    private boolean systemDirty;
    private boolean crashDirty;

    private static volatile String sProcessName;

    private Messenger mServiceMessenger;
    private Context appContext;
    private boolean isBound = false;

    private LogForwarder forwarder;
    private boolean directForwarderMode;

    // 线程级日志来源上下文，由各进程Service在启动时设置
    private static final ThreadLocal<LogSource> threadSource = new ThreadLocal<>();
    private static final ThreadLocal<String> threadTag = new ThreadLocal<>();
    // 进程级来源标记：Native 线程无法读取 ThreadLocal，用静态字段兜底
    private static volatile LogSource processSource = null;

    /** AI/脚本进程在启动时调用，标记当前线程的日志来源 */
    public static void setThreadSource(LogSource source) {
        threadSource.set(source);
        processSource = source;
    }

    /** 清除当前线程的来源标记 */
    public static void clearThreadSource() {
        threadSource.remove();
    }

    public static void setThreadTag(String tag) {
        threadTag.set(tag);
    }

    public static void clearThreadTag() {
        threadTag.remove();
    }


    // 绑定成功前的积压日志
    private final List<LogEntry> pendingLogs = new ArrayList<>();
    // 插件进程从不初始化 LogManager，若只排队会无限增长，这里硬性封顶
    private static final int MAX_PENDING_LOGS = 200;

    // ===== 日志存储配置 =====
    private static final int MAX_MEMORY_LOGS = 5000;          // 内存最大条数
    private static final int MAX_FILE_SIZE_KB = 512;          // 单个日志文件最大 512KB
    private static final int MAX_LOG_FILES = 5;               // 每种日志最多保留 5 个文件
    private static final int MAX_CRASH_FILES = 20;            // 崩溃日志最多保留 20 个文件
    // =========================

    private LogManager() {}

    public void setForwarder(LogForwarder forwarder) {
        setForwarder(forwarder, false);
    }

    public void setForwarder(LogForwarder forwarder, boolean directMode) {
        this.forwarder = forwarder;
        this.directForwarderMode = directMode;
    }

    public static LogManager getInstance() {
        if (instance == null) {
            synchronized (LogManager.class) {
                if (instance == null) instance = new LogManager();
            }
        }
        return instance;
    }

    /** 获取当前进程名，用于标识日志来源进程 */
    public static String getCurrentProcessName(Context context) {
        try {
            int pid = android.os.Process.myPid();
            android.app.ActivityManager am = (android.app.ActivityManager)
                    context.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                for (android.app.ActivityManager.RunningAppProcessInfo info : am.getRunningAppProcesses()) {
                    if (info.pid == pid) {
                        return info.processName;
                    }
                }
            }
        } catch (Exception ignored) {}
        return "";
    }

    /** 加载所有来源的历史日志 */
    private void loadLogsFromFile() {
        com.wumin.core.util.ThreadPools.IO.execute(() -> {
            File logDir = new File(appContext.getFilesDir(), "logs");

            // 加载主日志（全部）
            List<LogEntry> history = loadLogFile(logDir, "app_logs.txt", MAX_MEMORY_LOGS);
            if (!history.isEmpty()) {
                logs.replaceAll(history);
                liveLogs.postValue(logs.snapshot());
            }

            // 加载分类日志
            loadCategoryFromFile(logDir, "script_logs.txt", scriptLogs, liveScriptLogs);
            loadCategoryFromFile(logDir, "ai_logs.txt", aiLogs, liveAILogs);
            loadCategoryFromFile(logDir, "plugin_logs.txt", pluginLogs, livePluginLogs);
            loadCategoryFromFile(logDir, "system_logs.txt", systemLogs, liveSystemLogs);

            // 加载崩溃日志
            refreshCrashLogsFromDiskInternal();
        });
    }

    public void reloadCrashLogs(Context context) {
        if (context != null && appContext == null) {
            init(context);
            return;
        }
        if (appContext == null) return;
        com.wumin.core.util.ThreadPools.IO.execute(this::refreshCrashLogsFromDiskInternal);
    }

    private void refreshCrashLogsFromDiskInternal() {
        List<LogEntry> crashHistory = loadCrashLogsFromDisk();
        crashLogs.replaceAll(crashHistory);
        liveCrashLogs.postValue(crashLogs.snapshot());
    }

    private List<LogEntry> loadCrashLogsFromDisk() {
        List<LogEntry> crashHistory = new ArrayList<>();
        if (appContext == null) return crashHistory;

        File logDir = new File(appContext.getFilesDir(), "logs");
        addCrashFiles(crashHistory, new File(logDir, "crashes"),
                (d, n) -> n.startsWith("crash_") && n.endsWith(".txt"));

        // Older app versions wrote crashes to files/crashes/*.log.
        addCrashFiles(crashHistory, new File(appContext.getFilesDir(), "crashes"),
                (d, n) -> n.startsWith("crash_") && n.endsWith(".log"));

        crashHistory.sort((a, b) -> Long.compare(a.getTimestamp(), b.getTimestamp()));
        if (crashHistory.size() > MAX_MEMORY_LOGS) {
            return new ArrayList<>(crashHistory.subList(crashHistory.size() - MAX_MEMORY_LOGS, crashHistory.size()));
        }
        return crashHistory;
    }

    private void addCrashFiles(List<LogEntry> out, File dir, FilenameFilter filter) {
        if (!dir.exists() || !dir.isDirectory()) return;
        File[] crashFiles = dir.listFiles(filter);
        if (crashFiles == null) return;
        Arrays.sort(crashFiles, Comparator.comparingLong(File::lastModified));
        for (File f : crashFiles) {
            LogEntry entry = readCrashFile(f);
            if (entry != null) out.add(entry);
        }
    }

    private LogEntry readCrashFile(File file) {
        List<LogEntry> fileLineEntries = loadLogFile(file, 1);
        if (!fileLineEntries.isEmpty()) return fileLineEntries.get(0);

        StringBuilder content = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            String line;
            while ((line = reader.readLine()) != null) {
                content.append(line).append('\n');
            }
        } catch (IOException e) {
            return null;
        }

        String crashText = content.toString().trim();
        if (crashText.isEmpty()) return null;

        String message = extractCrashField(crashText, "Message:");
        if (message == null) message = extractCrashField(crashText, "异常信息:");
        if (message == null) message = firstNonEmptyLine(crashText);

        String process = extractCrashField(crashText, "Process:");
        return new LogEntry(file.lastModified(), LogSource.CRASH.getDisplayName(),
                message != null ? message : file.getName(), true, LogSource.CRASH, crashText, process);
    }

    private String extractCrashField(String text, String prefix) {
        String[] lines = text.split("\\r?\\n");
        for (String line : lines) {
            if (line.startsWith(prefix)) {
                String value = line.substring(prefix.length()).trim();
                return value.isEmpty() ? null : value;
            }
        }
        return null;
    }

    private String firstNonEmptyLine(String text) {
        String[] lines = text.split("\\r?\\n");
        for (String line : lines) {
            String value = line.trim();
            if (!value.isEmpty()) return value;
        }
        return null;
    }

    private void loadCategoryFromFile(File dir, String fileName,
                                       LogRing targetList,
                                       MutableLiveData<List<LogEntry>> targetLive) {
        List<LogEntry> history = loadLogFile(dir, fileName, MAX_MEMORY_LOGS);
        if (!history.isEmpty()) {
            targetList.replaceAll(history);
            targetLive.postValue(targetList.snapshot());
        }
    }

    /** 从单个日志文件加载 */
    private List<LogEntry> loadLogFile(File dir, String fileName, int maxLines) {
        File file = new File(dir, fileName);
        return loadLogFile(file, maxLines);
    }

    private List<LogEntry> loadLogFile(File file, int maxLines) {
        if (!file.exists()) return new ArrayList<>();
        ArrayDeque<LogEntry> entries = new ArrayDeque<>(Math.min(maxLines, 256));
        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            String line;
            while ((line = reader.readLine()) != null) {
                LogEntry entry = LogEntry.fromFileLine(line);
                if (entry != null) {
                    if (entries.size() >= maxLines) entries.pollFirst();
                    entries.addLast(entry);
                }
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
        return new ArrayList<>(entries);
    }

    public List<LogEntry> getLogsSnapshot() {
        if (appContext == null) return new ArrayList<>();
        return logs.snapshot();
    }

    public List<LogEntry> getCrashLogsSnapshot() {
        return crashLogs.snapshot();
    }

    public MutableLiveData<List<LogEntry>> getLiveCrashLogs() {
        return liveCrashLogs;
    }

    /** 获取分类日志快照 */
    public List<LogEntry> getScriptLogsSnapshot() {
        return scriptLogs.snapshot();
    }

    public List<LogEntry> getAILogsSnapshot() {
        return aiLogs.snapshot();
    }

    public List<LogEntry> getPluginLogsSnapshot() {
        return pluginLogs.snapshot();
    }

    /** 获取分类日志 LiveData */
    public MutableLiveData<List<LogEntry>> getLiveScriptLogs() {
        return liveScriptLogs;
    }

    public MutableLiveData<List<LogEntry>> getLiveAILogs() {
        return liveAILogs;
    }

    public MutableLiveData<List<LogEntry>> getLivePluginLogs() {
        return livePluginLogs;
    }

    public List<LogEntry> getSystemLogsSnapshot() {
        return systemLogs.snapshot();
    }

    public MutableLiveData<List<LogEntry>> getLiveSystemLogs() {
        return liveSystemLogs;
    }

    // ===== 可从Native调用的静态方法 =====

    public static void logFromNative(String msg) {
        if (msg == null) return;
        LogSource src = threadSource.get();
        if (src == null) src = processSource;
        getInstance().addLog(msg, false, src != null ? src : LogSource.NATIVE);
    }

    public static void errorFromNative(String msg) {
        if (msg == null) return;
        LogSource src = threadSource.get();
        if (src == null) src = processSource;
        getInstance().addLog(msg, true, src != null ? src : LogSource.NATIVE);
    }

    // ===== 初始化 =====

    public void init(Context context) {
        if (this.appContext != null) return;
        this.appContext = context.getApplicationContext();
        loadLogsFromFile();
        bindService();
    }

    private void bindService() {
        Intent intent = new Intent(appContext, LogService.class);
        appContext.bindService(intent, new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder service) {
                mServiceMessenger = new Messenger(service);
                isBound = true;
                flushPendingLogs();
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {
                mServiceMessenger = null;
                isBound = false;
            }
        }, Context.BIND_AUTO_CREATE);
    }

    // ===== 添加日志（核心方法） =====

    /** 向后兼容：默认来源为 SYSTEM */
    public void addLog(String text, boolean isError) {
        addLog(text, isError, LogSource.SYSTEM, null);
    }

    /** 指定来源 */
    public void addLog(String text, boolean isError, LogSource source) {
        addLog(text, isError, source, null);
    }

    /** 进程名在进程生命周期内不变，缓存一次，避免每条日志都做 binder 查询。 */
    private static String cachedProcessName(Context context) {
        String name = sProcessName;
        if (name == null) {
            name = getCurrentProcessName(context);
            // A transient binder failure returns ""; retry later instead of pinning
            // an empty process name for the rest of the process lifetime.
            if (!name.isEmpty()) sProcessName = name;
        }
        return name;
    }

    /** 完整方法：支持崩溃堆栈 */
    public void addLog(String text, boolean isError, LogSource source, String crashStack) {
        if (text == null) return;
        String procName = "";
        if (appContext != null) {
            procName = cachedProcessName(appContext);
            // 简化进程名显示
            int colonIdx = procName.lastIndexOf(':');
            if (colonIdx >= 0) procName = procName.substring(colonIdx);
        }
        String tag = threadTag.get();
        if (tag == null || tag.trim().isEmpty()) {
            tag = source.getDisplayName();
        }
        LogEntry entry = new LogEntry(System.currentTimeMillis(), tag,
                text, isError, source, crashStack, procName);

        if (directForwarderMode && forwarder != null) {
            receiveLogInternal(entry);
            return;
        }

        if (isBound && mServiceMessenger != null) {
            sendLogToService(entry);
        } else {
            synchronized (pendingLogs) {
                if (pendingLogs.size() >= MAX_PENDING_LOGS) {
                    pendingLogs.remove(0);   // 丢最旧的，保证不无界增长
                }
                pendingLogs.add(entry);
            }
            // 还没初始化（比如插件进程）时同时落 Logcat，避免日志只剩内存里这几百条
            if (appContext == null) {
                if (isError) android.util.Log.e("WuminPy", tag + ": " + text);
                else android.util.Log.i("WuminPy", tag + ": " + text);
            }
        }
    }

    /** 记录崩溃日志 */
    public void addCrash(String crashType, String message, String stackTrace) {
        addLog("[" + crashType + "] " + message, true, LogSource.CRASH, stackTrace);
    }

    private void sendLogToService(LogEntry entry) {
        try {
            Message msg = Message.obtain(null, LogService.MSG_ADD_LOG);
            Bundle b = new Bundle();
            b.putParcelable("entry", entry);
            msg.setData(b);
            mServiceMessenger.send(msg);
        } catch (RemoteException e) {
            receiveLogInternal(entry);
        }
    }

    private void flushPendingLogs() {
        synchronized (pendingLogs) {
            for (LogEntry entry : pendingLogs) {
                sendLogToService(entry);
            }
            pendingLogs.clear();
        }
    }

    /** 主进程接收日志后更新UI和写入文件 */
    public void receiveLogInternal(LogEntry entry) {
        // 按来源存储到不同列表
        if (entry.isCrash()) {
            crashLogs.add(entry);
        }

        // 路由到分类列表
        LogRing catList = getCategoryList(entry.getSource());
        if (catList != null) {
            catList.add(entry);
        }

        // 全部日志
        logs.add(entry);

        // 实时推流给外部（VS Code等）
        if (forwarder != null) forwarder.sendLog(entry);
        if (entry.isCrash() && forwarder != null) forwarder.sendCrashLog(entry);

        // 防抖刷新 UI：只推送本轮变化过的列表
        boolean schedule = false;
        synchronized (updateLock) {
            logsDirty = true;
            if (entry.isCrash()) crashDirty = true;
            switch (entry.getSource()) {
                case SCRIPT: scriptDirty = true; break;
                case AI_AGENT: aiDirty = true; break;
                case PLUGIN: pluginDirty = true; break;
                case SYSTEM:
                case NATIVE: systemDirty = true; break;
                default: break;
            }
            if (!updateScheduled) {
                updateScheduled = true;
                schedule = true;
            }
        }
        if (schedule) mainHandler.postDelayed(this::flushLiveLogs, 100);
    }

    private void flushLiveLogs() {
        boolean l, s, a, p, sy, c;
        synchronized (updateLock) {
            l = logsDirty;
            s = scriptDirty;
            a = aiDirty;
            p = pluginDirty;
            sy = systemDirty;
            c = crashDirty;
            logsDirty = scriptDirty = aiDirty = pluginDirty = systemDirty = crashDirty = false;
            updateScheduled = false;
        }
        if (l) liveLogs.setValue(logs.snapshot());
        if (s && !scriptLogs.isEmpty()) liveScriptLogs.postValue(scriptLogs.snapshot());
        if (a && !aiLogs.isEmpty()) liveAILogs.postValue(aiLogs.snapshot());
        if (p && !pluginLogs.isEmpty()) livePluginLogs.postValue(pluginLogs.snapshot());
        if (sy && !systemLogs.isEmpty()) liveSystemLogs.postValue(systemLogs.snapshot());
        if (c && !crashLogs.isEmpty()) liveCrashLogs.postValue(crashLogs.snapshot());
    }

    /** 根据 LogSource 返回对应的分类列表 */
    private LogRing getCategoryList(LogSource source) {
        switch (source) {
            case SCRIPT: return scriptLogs;
            case AI_AGENT: return aiLogs;
            case PLUGIN: return pluginLogs;
            case SYSTEM:
            case NATIVE: return systemLogs;
            default: return null;
        }
    }

    // ===== 清空 =====

    /** 清空普通日志（保留崩溃日志） */
    public void clearAll() {
        logs.clear();
        scriptLogs.clear();
        aiLogs.clear();
        pluginLogs.clear();
        systemLogs.clear();
        synchronized (updateLock) {
            logsDirty = scriptDirty = aiDirty = pluginDirty = systemDirty = crashDirty = false;
        }
        liveLogs.postValue(new ArrayList<>());
        liveScriptLogs.postValue(new ArrayList<>());
        liveAILogs.postValue(new ArrayList<>());
        livePluginLogs.postValue(new ArrayList<>());
        liveSystemLogs.postValue(new ArrayList<>());
        if (appContext != null) {
            File logDir = new File(appContext.getFilesDir(), "logs");
            for (int i = 0; i < MAX_LOG_FILES; i++) {
                File f = new File(logDir, "app_logs.txt" + (i == 0 ? "" : "." + i));
                if (f.exists()) f.delete();
            }
            deleteCategoryFiles(logDir, "script_logs.txt");
            deleteCategoryFiles(logDir, "ai_logs.txt");
            deleteCategoryFiles(logDir, "plugin_logs.txt");
            deleteCategoryFiles(logDir, "system_logs.txt");
        }
    }

    private void deleteCategoryFiles(File dir, String baseName) {
        for (int i = 0; i < MAX_LOG_FILES; i++) {
            File f = new File(dir, baseName + (i == 0 ? "" : "." + i));
            if (f.exists()) f.delete();
        }
    }

    private void deleteFilesInDir(File dir) {
        if (!dir.exists()) return;
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.isFile()) f.delete();
            }
        }
    }

    /** 清空普通脚本日志 */
    public void clearScript() {
        scriptLogs.clear();
        liveScriptLogs.postValue(new ArrayList<>());
        if (appContext != null) {
            deleteCategoryFiles(new File(appContext.getFilesDir(), "logs"), "script_logs.txt");
        }
    }

    /** 清空 AI 脚本日志 */
    public void clearAI() {
        aiLogs.clear();
        liveAILogs.postValue(new ArrayList<>());
        if (appContext != null) {
            deleteCategoryFiles(new File(appContext.getFilesDir(), "logs"), "ai_logs.txt");
        }
    }

    /** 清空插件进程日志 */
    public void clearPlugin() {
        pluginLogs.clear();
        livePluginLogs.postValue(new ArrayList<>());
        if (appContext != null) {
            deleteCategoryFiles(new File(appContext.getFilesDir(), "logs"), "plugin_logs.txt");
        }
    }

    /** 清空系统日志 */
    public void clearSystem() {
        systemLogs.clear();
        liveSystemLogs.postValue(new ArrayList<>());
        if (appContext != null) {
            deleteCategoryFiles(new File(appContext.getFilesDir(), "logs"), "system_logs.txt");
        }
    }

    /** 清空崩溃日志 */
    public void clearCrashes() {
        crashLogs.clear();
        liveCrashLogs.postValue(new ArrayList<>());
        if (appContext != null) {
            deleteFilesInDir(new File(appContext.getFilesDir(), "logs/crashes"));
            deleteFilesInDir(new File(appContext.getFilesDir(), "crashes"));
        }
    }

    // ===== 日志导出 =====

    /** 导出所有日志（包括崩溃日志）为完整文本 */
    public String exportAllLogs() {
        StringBuilder sb = new StringBuilder();
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault());

        sb.append("=== 运行日志（全部） ===\n");
        appendEntries(sb, sdf, logs.snapshot());

        if (!scriptLogs.isEmpty()) {
            sb.append("\n=== 普通脚本日志 ===\n");
            appendEntries(sb, sdf, scriptLogs.snapshot());
        }
        if (!aiLogs.isEmpty()) {
            sb.append("\n=== AI脚本日志 ===\n");
            appendEntries(sb, sdf, aiLogs.snapshot());
        }
        if (!pluginLogs.isEmpty()) {
            sb.append("\n=== 插件进程日志 ===\n");
            appendEntries(sb, sdf, pluginLogs.snapshot());
        }

        sb.append("\n=== 崩溃日志 ===\n");
        for (LogEntry e : crashLogs.snapshot()) {
            sb.append(sdf.format(new Date(e.getTimestamp())))
                    .append(" [CRASH] ").append(e.getText()).append("\n");
            if (e.getCrashStack() != null) {
                sb.append("Stack:\n").append(e.getCrashStack()).append("\n---\n");
            }
        }

        return sb.toString();
    }

    private void appendEntries(StringBuilder sb, SimpleDateFormat sdf, List<LogEntry> entries) {
        for (LogEntry e : entries) {
            sb.append(sdf.format(new Date(e.getTimestamp())))
                    .append(" [").append(e.getSource().getDisplayName()).append("]")
                    .append(" [").append(e.getProcessName()).append("] ")
                    .append(e.isError() ? "[ERROR] " : "[INFO]  ")
                    .append(e.getText()).append("\n");
        }
    }

    public MutableLiveData<List<LogEntry>> getLiveLogs() {
        return liveLogs;
    }
}
