package com.wumin.codeeditor;

import java.util.ArrayList;
import java.util.List;

import com.wumin.codeeditor.log.LogEditorView;
import com.wumin.codeeditor.log.LogViewModel;
import com.wumin.logger.LogEntry;
import com.wumin.logger.LogManager;

import android.animation.ValueAnimator;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Spinner;
import android.widget.TextView;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.ViewModelProvider;

public class LogActivity extends com.wumin.core.ui.BaseHostActivity {

    private LogEditorView logEditorView;
    private LogViewModel logViewModel;

    // 分类：0=全部, 1=普通脚本, 2=AI脚本, 3=插件, 4=系统
    // 默认落在「普通脚本」：日志页最常看的是脚本输出，不是全部
    private int currentCategory = 1;
    private int currentLevelFilter = 0;
    private List<LogEntry> latestFullLogs = null;
    /** 上次渲染的完整来源列表与级别筛选，用于判断能否走增量追加。 */
    private List<LogEntry> lastRenderedSource = null;
    private int lastRenderedFilter = -1;

    // Tab 相关
    private TextView[] tabViews;
    private int tabActiveColor;
    private int tabInactiveColor;
    private View tabIndicator;
    private int[] tabIndicatorPositions;

    // 统计
    private int countScript = 0, countAI = 0, countPlugin = 0, countSystem = 0, countAll = 0;
    private TextView tvLogCount;

    private static final int[] TAB_LABELS = {
        R.string.code_log_count_format,  // placeholder, handled specially
    };
    private static final String[] TAB_BASE_NAMES = {"全部", "普通脚本", "AI脚本", "插件", "系统"};

    /** 按属性名解析主题色（attr 可能来自 appcompat/material，按名查找避免跨库 R 引用）。 */
    private int resolveThemeColor(String attrName) {
        int attrId = getResources().getIdentifier(attrName, "attr", getPackageName());
        if (attrId == 0) return android.graphics.Color.TRANSPARENT;
        android.util.TypedValue value = new android.util.TypedValue();
        if (!getTheme().resolveAttribute(attrId, value, true)) return android.graphics.Color.TRANSPARENT;
        if (value.resourceId != 0) return getColor(value.resourceId);
        return value.data;
    }
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_code_log);
        // 日志页不参与界面效果，窗口背景是主题渐变；状态栏若仍透明会露出那条渐变，
        // 和下面的顶栏形成一条色带。直接把状态栏压成页面表面色，顶部是一整块。

        logEditorView = findViewById(R.id.log_editor_view);
        logEditorView.setTextSize(13.5f);

        logViewModel = new ViewModelProvider(this).get(LogViewModel.class);

        // 主题色（按属性名解析，夜昼由主题切换）
        tabActiveColor = resolveThemeColor("colorPrimary");
        tabInactiveColor = resolveThemeColor("colorOnSurfaceVariant");

        // 指示条
        tabIndicator = findViewById(R.id.tab_indicator);
        tabIndicatorPositions = new int[5];

        // 底栏
        tvLogCount = findViewById(R.id.tv_log_count);

        // 初始化 Tab
        tabViews = new TextView[]{
                findViewById(R.id.tab_log_all),
                findViewById(R.id.tab_log_script),
                findViewById(R.id.tab_log_ai),
                findViewById(R.id.tab_log_plugin),
                findViewById(R.id.tab_log_system)
        };

        for (int i = 0; i < tabViews.length; i++) {
            final int cat = i;
            tabViews[i].setOnClickListener(v -> switchCategory(cat));
        }
        updateTabStyle(currentCategory);

        // 默认观察全部日志
        observeCategory(currentCategory);
        // 同时监听各分类以更新计数
        observeCounts();

        // 级别筛选
        Spinner spinnerLevel = findViewById(R.id.spinner_level_filter);
        ArrayAdapter<CharSequence> levelAdapter = ArrayAdapter.createFromResource(this,
                R.array.code_log_level_filter_options, com.wumin.core.ui.R.layout.view_theme_spinner_item);
        levelAdapter.setDropDownViewResource(com.wumin.core.ui.R.layout.view_theme_spinner_dropdown);
        spinnerLevel.setAdapter(levelAdapter);
        spinnerLevel.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                currentLevelFilter = position;
                reloadWithFilter();
            }
            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
        });

        // 导出
        findViewById(R.id.btn_log_export).setOnClickListener(v -> {
            String exported = LogManager.getInstance().exportAllLogs();
            android.content.ClipboardManager cm =
                    (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(android.content.ClipData.newPlainText("logs", exported));
            android.widget.Toast.makeText(this,
                    "已复制 " + exported.length() + " 字符", android.widget.Toast.LENGTH_SHORT).show();
        });

        // 清空（按当前分类）
        findViewById(R.id.btn_log_clear).setOnClickListener(v -> {
            switch (currentCategory) {
                case 1: LogManager.getInstance().clearScript(); break;
                case 2: LogManager.getInstance().clearAI(); break;
                case 3: LogManager.getInstance().clearPlugin(); break;
                case 4: LogManager.getInstance().clearSystem(); break;
                default: LogManager.getInstance().clearAll(); break;
            }
            lastRenderedSource = null;
            lastRenderedFilter = -1;
            logEditorView.setLogEntries(new ArrayList<>());
        });

        findViewById(R.id.btnCloseLog).setOnClickListener(v -> finish());

        // 延迟计算指示条位置（等待布局完成）
        // 首次进入必须显式把指示条摆到当前分类：
        // recalcIndicatorPositions 里的"首次定位"依赖 tabIndicator 宽度<=0，不可靠；
        // 实测指示条会停在 XML 的初始位置（x=0、宽 131px），也就是「全部」下面。
        tabViews[0].post(() -> {
            recalcIndicatorPositions();
            int i = Math.max(0, Math.min(currentCategory, tabViews.length - 1));
            if (tabViews[i].getWidth() > 0) {
                ViewGroup.LayoutParams lp = tabIndicator.getLayoutParams();
                lp.width = tabViews[i].getWidth();
                tabIndicator.setLayoutParams(lp);
                tabIndicator.setTranslationX(tabIndicatorPositions[i] - tabIndicator.getLeft());
            }
        });
    }

    // ── 主题 ─────────────────────────────────────────────────────────

    private boolean isNightMode() {
        int night = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return night == Configuration.UI_MODE_NIGHT_YES;
    }

    // ── Tab 切换 ──────────────────────────────────────────────────────

    private void switchCategory(int category) {
        if (currentCategory == category) return;
        currentCategory = category;
        updateTabStyle(category);
        animateIndicator(category);
        observeCategory(category);
    }

    private void updateTabStyle(int activeIndex) {
        for (int i = 0; i < tabViews.length; i++) {
            if (i == activeIndex) {
                tabViews[i].setTextColor(tabActiveColor);
                tabViews[i].setTypeface(null, Typeface.BOLD);
            } else {
                tabViews[i].setTextColor(tabInactiveColor);
                tabViews[i].setTypeface(null, Typeface.NORMAL);
            }
        }
        updateTabBadges();
    }

    /** 更新 Tab 角标数量 */
    private void updateTabBadges() {
        String[] counts = {
                String.valueOf(countAll),
                String.valueOf(countScript),
                String.valueOf(countAI),
                String.valueOf(countPlugin),
                String.valueOf(countSystem)
        };
        for (int i = 0; i < tabViews.length; i++) {
            int count = Integer.parseInt(counts[i]);
            if (count > 0) {
                tabViews[i].setText(TAB_BASE_NAMES[i] + " " + count);
            } else {
                tabViews[i].setText(TAB_BASE_NAMES[i]);
            }
        }
        // 更新底栏
        int activeCount;
        switch (currentCategory) {
            case 1: activeCount = countScript; break;
            case 2: activeCount = countAI; break;
            case 3: activeCount = countPlugin; break;
            case 4: activeCount = countSystem; break;
            default: activeCount = countAll; break;
        }
        tvLogCount.setText(getString(R.string.code_log_count_format, activeCount));
    }

    /** 指示条平移动画 */
    private void animateIndicator(int toIndex) {
        recalcIndicatorPositions();
        if (toIndex < 0 || toIndex >= tabIndicatorPositions.length) return;
        int targetX = tabIndicatorPositions[toIndex];
        int targetW = tabViews[toIndex].getWidth();

        // 起点必须是"当前位置"（getLeft + 当前 translationX），不能写 getLeft()：
        // 后者恒等于布局左边界（0），所以每次切换都从最左边飞过去。
        int startX = tabIndicator.getLeft() + (int) tabIndicator.getTranslationX();
        ValueAnimator animX = ValueAnimator.ofInt(startX, targetX);
        animX.addUpdateListener(a ->
                tabIndicator.setTranslationX((int) a.getAnimatedValue() - tabIndicator.getLeft()));
        ValueAnimator animW = ValueAnimator.ofInt(tabIndicator.getWidth(), targetW);
        animW.addUpdateListener(a -> {
            ViewGroup.LayoutParams lp = tabIndicator.getLayoutParams();
            lp.width = (int) a.getAnimatedValue();
            tabIndicator.setLayoutParams(lp);
        });
        animX.setDuration(180);
        animW.setDuration(180);
        animX.start();
        animW.start();
    }

    private void recalcIndicatorPositions() {
        for (int i = 0; i < tabViews.length; i++) {
            tabIndicatorPositions[i] = tabViews[i].getLeft()
                    + ((ViewGroup) tabViews[i].getParent()).getLeft();
        }
        // 首次加载时直接定位到「当前分类」，不能写死 0：
        // 默认分类是「普通脚本」，写死 0 会让下划线停在「全部」下面，和加粗的选中项对不上。
        int first = Math.max(0, Math.min(currentCategory, tabViews.length - 1));
        if (tabIndicator.getWidth() <= 0 && tabViews[first].getWidth() > 0) {
            ViewGroup.LayoutParams lp = tabIndicator.getLayoutParams();
            lp.width = tabViews[first].getWidth();
            tabIndicator.setLayoutParams(lp);
            tabIndicator.setTranslationX(tabIndicatorPositions[first] - tabIndicator.getLeft());
        }
    }

    // ── LiveData 观察 ─────────────────────────────────────────────────

    private void observeCategory(int category) {
        logViewModel.getLogs().removeObservers(this);
        logViewModel.getScriptLogs().removeObservers(this);
        logViewModel.getAILogs().removeObservers(this);
        logViewModel.getPluginLogs().removeObservers(this);
        logViewModel.getSystemLogs().removeObservers(this);

        latestFullLogs = null;
        lastRenderedSource = null;
        lastRenderedFilter = -1;

        LiveData<List<LogEntry>> source;
        switch (category) {
            case 1: source = logViewModel.getScriptLogs(); break;
            case 2: source = logViewModel.getAILogs(); break;
            case 3: source = logViewModel.getPluginLogs(); break;
            case 4: source = logViewModel.getSystemLogs(); break;
            default: source = logViewModel.getLogs(); break;
        }

        source.observe(this, logs -> {
            latestFullLogs = logs;
            reloadWithFilter();
        });
    }

    /** 监听所有分类以更新计数 */
    private void observeCounts() {
        logViewModel.getLogs().observe(this, logs -> {
            countAll = logs != null ? logs.size() : 0;
            updateTabBadges();
        });
        logViewModel.getScriptLogs().observe(this, logs -> {
            countScript = logs != null ? logs.size() : 0;
            updateTabBadges();
        });
        logViewModel.getAILogs().observe(this, logs -> {
            countAI = logs != null ? logs.size() : 0;
            updateTabBadges();
        });
        logViewModel.getPluginLogs().observe(this, logs -> {
            countPlugin = logs != null ? logs.size() : 0;
            updateTabBadges();
        });
        logViewModel.getSystemLogs().observe(this, logs -> {
            countSystem = logs != null ? logs.size() : 0;
            updateTabBadges();
        });
    }

    // ── 过滤与刷新 ────────────────────────────────────────────────────

    private void reloadWithFilter() {
        List<LogEntry> source = latestFullLogs;
        if (source != null && source.size() > 1 && !isSortedByTimestamp(source)) {
            // 上游是多来源观察者合并进来的，顺序不保证按时间。
            // 界面这层按时间戳排一次，保证"越往下越新"，否则读日志会误判事件先后。
            source = new ArrayList<>(source);
            java.util.Collections.sort(source,
                    (a, b) -> Long.compare(a.getTimestamp(), b.getTimestamp()));
        }
        if (source == null || source.isEmpty()) {
            lastRenderedSource = null;
            lastRenderedFilter = -1;
            logEditorView.setLogEntries(new ArrayList<>());
            updateTabBadges();
            return;
        }

        // 日志流每 100ms 刷新一次：同分类/同筛选且只在尾部追加时走增量渲染，
        // 避免每次复制、排序并重建整张日志表。
        if (lastRenderedSource != null && lastRenderedFilter == currentLevelFilter
                && !logEditorView.isSelecting()
                && source.size() > lastRenderedSource.size()
                && isAppendExtension(lastRenderedSource, source)) {
            List<LogEntry> appended = new ArrayList<>(source.size() - lastRenderedSource.size());
            for (int i = lastRenderedSource.size(); i < source.size(); i++) {
                LogEntry entry = source.get(i);
                if (matchesLevelFilter(entry)) appended.add(entry);
            }
            lastRenderedSource = source;
            if (!appended.isEmpty()) logEditorView.appendLogs(appended);
            updateTabBadges();
            logEditorView.scrollToBottom();
            return;
        }

        if (currentLevelFilter == 0) {
            logEditorView.setLogEntries(new ArrayList<>(source));
        } else {
            List<LogEntry> filtered = new ArrayList<>();
            for (LogEntry entry : source) {
                if (matchesLevelFilter(entry)) filtered.add(entry);
            }
            logEditorView.setLogEntries(filtered);
        }
        lastRenderedSource = source;
        lastRenderedFilter = currentLevelFilter;

        updateTabBadges();

        if (!logEditorView.isSelecting()) {
            logEditorView.scrollToBottom();
        }
    }

    private static boolean isSortedByTimestamp(List<LogEntry> source) {
        long previous = source.get(0).getTimestamp();
        for (int i = 1; i < source.size(); i++) {
            long current = source.get(i).getTimestamp();
            if (current < previous) return false;
            previous = current;
        }
        return true;
    }

    private static boolean isAppendExtension(List<LogEntry> previous, List<LogEntry> current) {
        int size = previous.size();
        for (int i = 0; i < size; i++) {
            if (previous.get(i) != current.get(i)) return false;
        }
        return true;
    }

    private boolean matchesLevelFilter(LogEntry entry) {
        switch (currentLevelFilter) {
            case 1: return !entry.isError();
            case 2: return entry.isError();
            default: return true;
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (logEditorView.isSelecting()) {
            logEditorView.clearSelection();
        }
    }

}
