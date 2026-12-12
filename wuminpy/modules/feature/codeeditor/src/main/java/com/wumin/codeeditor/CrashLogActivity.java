package com.wumin.codeeditor;

import java.util.ArrayList;
import java.util.List;

import com.wumin.codeeditor.log.LogEditorView;
import com.wumin.logger.LogEntry;
import com.wumin.logger.LogManager;
import com.wumin.logger.LogSource;

import android.content.pm.ApplicationInfo;
import android.os.Bundle;
import android.view.View;

/**
 * 崩溃日志页（独立页面，入口在「更多」→ 崩溃日志）。
 *
 * <p>数据来源只有一个：{@code files/logs/crashes/crash_*.txt}。
 * 写文件的是 {@code com.wumin.wuminpy.crash.CrashHandler}（未捕获异常）和
 * {@code com.wumin.logger.LogService}（其它进程转过来的崩溃条目），两者格式一致，
 * 这里按「头部字段 + Stack: 之后的调用栈」两段渲染。</p>
 */
public class CrashLogActivity extends com.wumin.core.ui.BaseHostActivity {

    /** 崩溃文件里头部字段与调用栈的分界线 */
    private static final String STACK_MARKER = "Stack:";

    private LogEditorView logEditorView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.code_activity_crash_log);

        logEditorView = findViewById(R.id.crash_log_view);
        logEditorView.setEmptyText("暂无崩溃日志");
        // 堆栈没有「[时间] [来源]」前缀，续行缩进只会把长栈挤成窄条，关掉
        logEditorView.setHangingIndentEnabled(false);
        LogManager.getInstance().init(getApplicationContext());
        LogManager.getInstance().reloadCrashLogs(getApplicationContext());

        // 观察崩溃日志
        LogManager.getInstance().getLiveCrashLogs().observe(this, crashes -> {
            if (crashes != null) {
                logEditorView.setLogEntries(expandCrashEntries(crashes));
                if (!logEditorView.isSelecting()) logEditorView.scrollToBottom();
            }
        });

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());

        findViewById(R.id.btn_clear_crash).setOnClickListener(v -> {
            LogManager.getInstance().clearCrashes();
            logEditorView.setLogEntries(new ArrayList<>());
        });

        installSelfTestTrigger();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (logEditorView.isSelecting()) {
            logEditorView.clearSelection();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        LogManager.getInstance().reloadCrashLogs(getApplicationContext());
    }

    /**
     * 崩溃捕获自测入口：长按顶栏空白处抛一个假的未捕获异常，
     * 用来验证 CrashHandler 是否真的把调用栈写进了文件（下次进来能看到这一条）。
     * 只在可调试的包里挂这个手势，正式包没有。
     */
    private void installSelfTestTrigger() {
        if (!isDebuggable()) return;
        View toolbar = findViewById(R.id.crash_toolbar);
        toolbar.setOnLongClickListener(v -> {
            throw new IllegalStateException("崩溃日志自测：手动触发，用于验证崩溃能不能被捕获");
        });
    }

    private ArrayList<LogEntry> expandCrashEntries(List<LogEntry> crashes) {
        ArrayList<LogEntry> result = new ArrayList<>(crashes.size());
        for (LogEntry entry : crashes) {
            String body = dropDuplicateTitle(stackBodyOf(entry.getCrashStack()), entry.getText());
            String text = entry.getText();
            if (!body.isEmpty()) {
                text = text + "\n" + body;
            }
            result.add(new LogEntry(entry.getTimestamp(), entry.getTag(), text, true,
                    LogSource.CRASH, null, entry.getProcessName()));
        }
        return result;
    }

    /**
     * 堆栈第一行就是异常自己的 toString（printStackTrace 的约定），和标题行完全一样；
     * 老格式文件里 {@code 堆栈:} 之后还会再把整段异常重贴一遍。
     * 整行等于标题的根本不带来新信息，直接丢掉，一屏能多看好几帧栈。
     */
    private String dropDuplicateTitle(String body, String title) {
        String key = title == null ? "" : title.trim();
        if (key.isEmpty() || body.isEmpty()) return body;
        StringBuilder sb = new StringBuilder(body.length());
        for (String line : body.split("\n")) {
            if (line.trim().equals(key)) continue;
            sb.append(line).append('\n');
        }
        return trimTrailingSeparator(sb.toString());
    }

    /**
     * 取出文件里的调用栈部分。
     *
     * <p>头部字段（Message / Process / Device …）已经作为标题行显示过了，
     * 再把整段文件贴出来会让「Message: xxx」和标题重复一遍。
     * 老版本 CrashHandler 写的文件没有 {@code Stack:} 标记，按前缀丢掉头部行。</p>
     */
    private String stackBodyOf(String crashText) {
        if (crashText == null || crashText.isEmpty()) return "";

        crashText = stripLegacyMessageBlock(crashText);

        String body;
        int marker = crashText.indexOf(STACK_MARKER);
        if (marker >= 0) {
            int lineEnd = crashText.indexOf('\n', marker);
            body = lineEnd >= 0 ? crashText.substring(lineEnd + 1) : "";
        } else {
            StringBuilder sb = new StringBuilder(crashText.length());
            for (String line : crashText.split("\n")) {
                if (isHeaderLine(line)) continue;
                sb.append(line).append('\n');
            }
            body = sb.toString();
        }
        return trimTrailingSeparator(body);
    }

    /**
     * 老版本 CrashHandler 写的文件是「异常信息: 整段异常 + 堆栈: 同一个异常再打印一遍」，
     * 同一个调用栈因此在一屏里出现两次。那一段完全是冗余：堆栈自己就以异常本体开头，
     * 所以把 异常信息 到 堆栈 之间的内容整段丢掉，只留堆栈。
     */
    private String stripLegacyMessageBlock(String crashText) {
        int messageAt = crashText.indexOf("异常信息:");
        int stackAt = crashText.indexOf("堆栈:");
        if (messageAt < 0 || stackAt < 0 || stackAt <= messageAt) return crashText;
        if (crashText.contains(STACK_MARKER)) return crashText;
        return crashText.substring(0, messageAt) + crashText.substring(stackAt);
    }

    private boolean isHeaderLine(String line) {
        String text = line.trim();
        if (text.isEmpty()) return false;
        return text.startsWith("===")
                || text.startsWith("Message:")
                || text.startsWith("Process:")
                || text.startsWith("Thread:")
                || text.startsWith("Device:")
                || text.startsWith("Android:")
                || text.startsWith("Version:")
                || text.startsWith("时间:")
                || text.startsWith("设备:")
                || text.startsWith("Android版本:")
                || text.startsWith("应用版本:")
                || text.startsWith("异常信息:")
                || text.startsWith("堆栈:");
    }

    /** 去掉文件末尾那条 ======== 分隔线和尾随空行 */
    private String trimTrailingSeparator(String body) {
        String[] lines = body.split("\n");
        int end = lines.length;
        while (end > 0) {
            String text = lines[end - 1].trim();
            if (text.isEmpty() || text.startsWith("====")) {
                end--;
            } else {
                break;
            }
        }
        StringBuilder sb = new StringBuilder(body.length());
        for (int i = 0; i < end; i++) {
            if (i > 0) sb.append('\n');
            sb.append(lines[i]);
        }
        return sb.toString().trim();
    }

    private boolean isDebuggable() {
        return (getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
    }
}
