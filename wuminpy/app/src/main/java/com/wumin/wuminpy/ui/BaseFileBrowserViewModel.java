package com.wumin.wuminpy.ui;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.FileObserver;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.wumin.wuminpy.R;
import com.wumin.wuminpy.model.FileItem;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 文件浏览器 ViewModel 基类。
 * 子类只需实现 {@link #getRootDirectory(Application)} 提供根目录路径。
 */
public abstract class BaseFileBrowserViewModel extends AndroidViewModel {

    public static final int SORT_NAME = 0;
    public static final int SORT_SIZE = 1;
    public static final int SORT_DATE = 2;
    public static final int SORT_ASCENDING = 0;
    public static final int SORT_DESCENDING = 1;

    private final MutableLiveData<List<FileItem>> files = new MutableLiveData<>();
    private final MutableLiveData<File> currentPathLiveData = new MutableLiveData<>();
    private File currentPath;
    private final File rootPath;
    private FileObserver fileObserver;

    /** 单线程顺序加载：目录切换与文件事件不会并发扫描或乱序覆盖结果。 */
    private final ExecutorService loader = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "FileBrowser-load");
        thread.setDaemon(true);
        return thread;
    });
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicInteger loadGeneration = new AtomicInteger();
    private volatile boolean cleared;
    private Runnable reloadRunnable;
    private static final long OBSERVER_DEBOUNCE_MS = 150L;

    private volatile int currentSortMode = SORT_NAME;
    private volatile int currentSortOrder = SORT_ASCENDING;
    private final SharedPreferences prefs;

    private static final String KEY_SORT_MODE = "sort_mode";
    private static final String KEY_SORT_ORDER = "sort_order";

    protected BaseFileBrowserViewModel(@NonNull Application application, String prefsName) {
        super(application);
        prefs = application.getSharedPreferences(prefsName, Context.MODE_PRIVATE);
        currentSortMode = prefs.getInt(KEY_SORT_MODE, SORT_NAME);
        currentSortOrder = prefs.getInt(KEY_SORT_ORDER, SORT_ASCENDING);

        rootPath = getRootDirectory(application);
        loadFiles(rootPath);
    }

    /** 子类提供各自的根目录 */
    protected abstract File getRootDirectory(Application application);

    public LiveData<List<FileItem>> getFiles() { return files; }
    public LiveData<File> getCurrentPath() { return currentPathLiveData; }
    public int getCurrentSortMode() { return currentSortMode; }
    public int getCurrentSortOrder() { return currentSortOrder; }
    public File getRootPath() { return rootPath; }

    public void setSortMode(int mode) {
        if (currentSortMode != mode) {
            currentSortMode = mode;
            savePreferences();
            if (currentPath != null) loadFiles(currentPath);
        }
    }

    public void setSortOrder(int order) {
        if (currentSortOrder != order) {
            currentSortOrder = order;
            savePreferences();
            if (currentPath != null) loadFiles(currentPath);
        }
    }

    public void setSort(int mode, int order) {
        boolean changed = false;
        if (currentSortMode != mode) { currentSortMode = mode; changed = true; }
        if (currentSortOrder != order) { currentSortOrder = order; changed = true; }
        if (changed) {
            savePreferences();
            if (currentPath != null) loadFiles(currentPath);
        }
    }

    private void savePreferences() {
        prefs.edit().putInt(KEY_SORT_MODE, currentSortMode)
                   .putInt(KEY_SORT_ORDER, currentSortOrder).apply();
    }

    public void loadFiles(File directory) {
        final int generation = loadGeneration.incrementAndGet();
        if (cleared) return;
        // Stop the old directory observer before scanning the next target;
        // otherwise an in-flight event from A can reload A and cancel B.
        stopObserving();
        if (directory == null || !directory.exists() || !directory.isDirectory()) {
            files.postValue(Collections.emptyList());
            return;
        }
        // Install the watch before listFiles(). Even changes between the
        // directory snapshot and delivery on the main thread need a refresh.
        ScanRefresh refresh = new ScanRefresh();
        Runnable reload = () -> {
            if (!cleared && generation == loadGeneration.get()) loadFiles(directory);
        };
        reloadRunnable = reload;
        setupFileObserver(directory, refresh, reload);
        final int sortMode = currentSortMode;
        final int sortOrder = currentSortOrder;
        try {
            loader.execute(() -> {
                if (cleared || generation != loadGeneration.get()) return;
                File[] children = directory.listFiles();
                List<FileItem> itemList = new ArrayList<>();
                if (children != null) {
                    for (File file : children) {
                        boolean isDir = file.isDirectory();
                        int iconRes = isDir ? R.drawable.ic_folder : R.drawable.ic_file;
                        long size = isDir ? 0 : file.length();
                        long lastModified = file.lastModified();
                        itemList.add(new FileItem(file.getName(), file.getAbsolutePath(),
                                isDir, iconRes, size, lastModified));
                    }
                    Collections.sort(itemList, (o1, o2) -> {
                        if (o1.isDirectory() && !o2.isDirectory()) return -1;
                        if (!o1.isDirectory() && o2.isDirectory()) return 1;
                        int cmp;
                        switch (sortMode) {
                            case SORT_SIZE:  cmp = Long.compare(o1.getSize(), o2.getSize()); break;
                            case SORT_DATE:  cmp = Long.compare(o1.getLastModified(), o2.getLastModified()); break;
                            default:         cmp = o1.getName().compareToIgnoreCase(o2.getName()); break;
                        }
                        return sortOrder == SORT_DESCENDING ? -cmp : cmp;
                    });
                }
                if (cleared || generation != loadGeneration.get()) return;
                final List<FileItem> result = itemList;
                mainHandler.post(() -> {
                    if (cleared || generation != loadGeneration.get()) return;
                    files.setValue(result);
                    currentPath = directory;
                    currentPathLiveData.setValue(directory);
                    if (!cleared && generation == loadGeneration.get() && refresh.complete()) {
                        mainHandler.postDelayed(reload, OBSERVER_DEBOUNCE_MS);
                    }
                });
            });
        } catch (RejectedExecutionException ignored) {
            // ViewModel was cleared between the generation check and execute().
        }
    }

    private void stopObserving() {
        if (reloadRunnable != null) {
            mainHandler.removeCallbacks(reloadRunnable);
            reloadRunnable = null;
        }
        if (fileObserver != null) {
            fileObserver.stopWatching();
            fileObserver = null;
        }
    }

    private void setupFileObserver(File directory, ScanRefresh refresh, Runnable reload) {
        fileObserver = new FileObserver(directory.getAbsolutePath()) {
            @Override
            public void onEvent(int event, String path) {
                int mask = FileObserver.CREATE | FileObserver.DELETE
                         | FileObserver.MOVED_FROM | FileObserver.MOVED_TO;
                if ((event & mask) != 0 && !cleared && refresh.changed()) {
                    mainHandler.postDelayed(reload, OBSERVER_DEBOUNCE_MS);
                }
            }
        };
        fileObserver.startWatching();
    }

    public void navigateTo(FileItem item) {
        if (item.isDirectory()) loadFiles(new File(item.getPath()));
    }

    public boolean navigateUp() {
        if (currentPath != null && !currentPath.equals(rootPath)) {
            File parent = currentPath.getParentFile();
            if (parent != null && parent.exists()) {
                loadFiles(parent);
                return true;
            }
        }
        return false;
    }

    @Override
    protected void onCleared() {
        super.onCleared();
        cleared = true;
        loadGeneration.incrementAndGet();
        mainHandler.removeCallbacksAndMessages(null);
        stopObserving();
        loader.shutdownNow();
    }
}
