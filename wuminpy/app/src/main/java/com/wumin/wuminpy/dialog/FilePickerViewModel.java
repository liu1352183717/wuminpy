package com.wumin.wuminpy.dialog;

import com.wumin.logger.AppLog;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import com.wumin.wuminpy.R;
import com.wumin.wuminpy.model.FileItem;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;

public class FilePickerViewModel extends ViewModel {

    private final MutableLiveData<List<FileItem>> files = new MutableLiveData<>();
    private final MutableLiveData<File> currentPath = new MutableLiveData<>();
    private File rootDir;
    private final ExecutorService loader = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "FilePicker-load");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicInteger loadGeneration = new AtomicInteger();
    private volatile boolean cleared;

    // 定义常见压缩文件扩展名（小写，包含双扩展名）
    private static final List<String> ALLOWED_EXTENSIONS = Arrays.asList(
            ".zip", ".tar", ".tar.gz", ".tgz", ".tar.xz", ".txz",
            ".7z", ".rar", ".gz", ".bz2", ".xz"
    );

    public LiveData<List<FileItem>> getFiles() {
        return files;
    }

    public LiveData<File> getCurrentPath() {
        return currentPath;
    }

    public void setRootDir(File root) {
        this.rootDir = root;
        loadFiles(root);
    }
    public void loadFiles(File directory) {
        final int generation = loadGeneration.incrementAndGet();
        if (cleared) return;
        if (directory == null || !directory.exists() || !directory.isDirectory()) {
            files.postValue(Collections.emptyList());
            return;
        }

        try {
            loader.execute(() -> {
            if (cleared || generation != loadGeneration.get()) return;
            File[] children = directory.listFiles();
            List<FileItem> itemList = new ArrayList<>();
            if (children != null) {
                for (File file : children) {
                    if (file.isDirectory()) {
                        // 文件夹始终添加，用于导航
                        itemList.add(createFileItem(file));
                    } else {
                        // 文件：只添加常见压缩格式
                        String name = file.getName().toLowerCase(Locale.ROOT);
                        for (String ext : ALLOWED_EXTENSIONS) {
                            if (name.endsWith(ext)) {
                                itemList.add(createFileItem(file));
                                break;
                            }
                        }
                    }
                }

                // 排序：文件夹在前，然后按名称升序
                Collections.sort(itemList, (o1, o2) -> {
                    if (o1.isDirectory() && !o2.isDirectory()) return -1;
                    if (!o1.isDirectory() && o2.isDirectory()) return 1;
                    return o1.getName().compareToIgnoreCase(o2.getName());
                });
            }
            if (cleared || generation != loadGeneration.get()) return;
            files.postValue(itemList);
            currentPath.postValue(directory);
            });
        } catch (RejectedExecutionException ignored) {
            // ViewModel was cleared between the generation check and execute().
        }
    }

    private FileItem createFileItem(File file) {
        boolean isDir = file.isDirectory();
        int iconRes = isDir ? R.drawable.ic_folder : R.drawable.ic_file;
        long size = isDir ? 0 : file.length();
        long lastModified = file.lastModified();
        return new FileItem(
                file.getName(),
                file.getAbsolutePath(),
                isDir,
                iconRes,
                size,
                lastModified
        );
    }

    public void navigateTo(FileItem item) {
        if (item.isDirectory()) {
            loadFiles(new File(item.getPath()));
        }
    }

    public void navigateUp() {
        File cur = currentPath.getValue();
        if (cur != null) {
            AppLog.d("FilePickerViewModel", cur.getAbsolutePath());
            if (cur.getParentFile() != null && cur.getParentFile().exists()) {
                loadFiles(cur.getParentFile());
            }
        }
    }

    @Override
    protected void onCleared() {
        super.onCleared();
        cleared = true;
        loadGeneration.incrementAndGet();
        loader.shutdownNow();
    }
}
