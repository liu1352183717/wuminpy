package com.wumin.wuminpy.ui;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.android.material.textfield.TextInputLayout;
import com.wumin.core.ScriptRuntime;
import com.wumin.core.ServiceRegistry;
import com.wumin.logger.AppLog;
import com.wumin.wuminpy.apkbuilder.BuildProfileStore;
import com.wumin.wuminpy.model.FileItem;
import com.wumin.wuminpy.R;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.view.HapticFeedbackConstants;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.MimeTypeMap;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.PopupMenu;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

/**
 * 文件浏览器 Fragment 基类。
 * 子类在 onViewCreated 中 inflate 各自的布局，再调用 {@link #init(View)}。
 */
public abstract class BaseFileBrowserFragment extends Fragment implements IOnBackPressed {

    protected BaseFileBrowserViewModel viewModel;
    private RecyclerView recyclerView;
    private FloatingActionButton fabMain, fabNewFile, fabNewFolder, fabNewProject, fabNewUi;
    private View layoutSubFabs;
    private TextView textViewCurrentPath;
    private SwipeRefreshLayout swipeRefresh;
    private View storageNotice;
    private boolean isFabOpen = false;
    private boolean needScrollToTop = false;

    protected abstract BaseFileBrowserViewModel createViewModel();
    protected abstract int getItemLayoutResId();

    /** File extensions that should open in the internal code editor. */
    private static final String[] TEXT_EXTENSIONS = {
            ".py", ".txt", ".json", ".xml", ".md", ".log", ".cfg", ".ini",
            ".yml", ".yaml", ".sh", ".bat", ".html", ".css", ".js", ".ts",
            ".java", ".kt", ".cpp", ".c", ".h", ".hpp", ".rs", ".go",
            ".toml", ".properties", ".gradle", ".cmake", ".sql",
    };

    protected boolean isTextFile(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        for (String ext : TEXT_EXTENSIONS) {
            if (lower.endsWith(ext)) return true;
        }
        return false;
    }

    protected void onFileClicked(FileItem item) {
        if (isTextFile(item.getName())) {
            openInEditor(item.getPath());
        } else {
            Toast.makeText(getContext(), "不支持打开此文件类型", Toast.LENGTH_SHORT).show();
        }
    }

    protected void init(View rootView) {
        viewModel = createViewModel();

        // ---- 当前路径显示 ----
        textViewCurrentPath = rootView.findViewById(R.id.textViewCurrentPath);
        if (textViewCurrentPath != null) {
            viewModel.getCurrentPath().observe(getViewLifecycleOwner(), path -> {
                if (path != null) {
                    textViewCurrentPath.setText(path.getAbsolutePath());
                } else if (viewModel.getRootPath() != null) {
                    textViewCurrentPath.setText(viewModel.getRootPath().getAbsolutePath());
                }
            });
        }

        // ---- RecyclerView ----
        recyclerView = rootView.findViewById(R.id.recyclerview_transform);
        recyclerView.setLayoutManager(new LinearLayoutManager(requireContext()));

        FileItemAdapter adapter = new FileItemAdapter(item -> {
            if (item.isDirectory()) viewModel.navigateTo(item);
            else onFileClicked(item);
        }, this);
        recyclerView.setAdapter(adapter);

        viewModel.getFiles().observe(getViewLifecycleOwner(), list -> {
            adapter.submitList(list);
            if (needScrollToTop) {
                recyclerView.post(() -> { recyclerView.scrollToPosition(0); needScrollToTop = false; });
            }
        });

        // ---- 下拉刷新 ----
        swipeRefresh = rootView.findViewById(R.id.swipeRefreshLayout);
        if (swipeRefresh != null) {
            swipeRefresh.setOnRefreshListener(() -> {
                File current = viewModel.getCurrentPath().getValue();
                if (current != null) viewModel.loadFiles(current);
                swipeRefresh.setRefreshing(false);
            });
        }

        // ---- 排序按钮 ----
        View buttonSort = rootView.findViewById(R.id.buttonSort);
        if (buttonSort != null) {
            buttonSort.setOnClickListener(v -> showSortMenu(v));
        }

        // ---- FAB ----
        fabMain = rootView.findViewById(R.id.fab_main);
        fabNewFolder = rootView.findViewById(R.id.fab_new_folder);
        fabNewFile = rootView.findViewById(R.id.fab_new_file);
        fabNewProject = rootView.findViewById(R.id.fab_new_project);
        fabNewUi = rootView.findViewById(R.id.fab_new_ui_script);
        layoutSubFabs = rootView.findViewById(R.id.layout_sub_fabs);
        if (fabMain != null) setupFAB();
        storageNotice = rootView.findViewById(R.id.layoutStorageNotice);
        applyStorageUiState();
    }

    @Override
    public void onResume() {
        super.onResume();
        refreshStorageStateAndLoad();
    }

    private boolean isStorageBlocked() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()) {
            return false;
        }
        File root = viewModel.getRootPath();
        if (root == null) return false;
        String path = root.getAbsolutePath();
        File externalFiles = getContext() == null ? null : getContext().getExternalFilesDir(null);
        if (externalFiles != null && path.startsWith(externalFiles.getAbsolutePath())) {
            return false;
        }
        return path.startsWith("/storage/") || path.startsWith("/sdcard/") || path.startsWith("/mnt/");
    }

    private void applyStorageUiState() {
        boolean blocked = isStorageBlocked();
        if (storageNotice != null) storageNotice.setVisibility(blocked ? View.VISIBLE : View.GONE);
        if (swipeRefresh != null) swipeRefresh.setVisibility(blocked ? View.GONE : View.VISIBLE);
        if (fabMain != null) fabMain.setVisibility(blocked ? View.GONE : View.VISIBLE);
        if (blocked && isFabOpen) closeFABMenu();
    }

    private void refreshStorageStateAndLoad() {
        applyStorageUiState();
        if (isStorageBlocked()) return;
        File current = viewModel.getCurrentPath().getValue();
        if (current == null) current = viewModel.getRootPath();
        if (current != null) viewModel.loadFiles(current);
    }

    @Override
    public boolean onBackPressed() {
        File current = viewModel.getCurrentPath().getValue();
        File root = viewModel.getRootPath();
        if (current != null && !current.equals(root)) {
            viewModel.navigateUp();
            return true;
        }
        return false;
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        if (isFabOpen) closeFABMenu();
    }

    // ======== FAB 菜单 ========

    private void setupFAB() {
        fabMain.setOnClickListener(v -> {
            if (isFabOpen) closeFABMenu();
            else openFABMenu();
        });
        if (fabNewFile != null) fabNewFile.setOnClickListener(v -> {
            closeFABMenu();
            showCreateFileDialog(false);
        });
        if (fabNewFolder != null) fabNewFolder.setOnClickListener(v -> {
            closeFABMenu();
            showCreateFolderDialog();
        });
        if (fabNewUi != null) fabNewUi.setOnClickListener(v -> {
            closeFABMenu();
            showCreateFileDialog(true);
        });
        if (fabNewProject != null) fabNewProject.setOnClickListener(v -> {
            closeFABMenu();
            showCreateProjectDialog();
        });
    }

    private void showCreateProjectDialog() {
        View dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_create_file, null);
        EditText input = dialogView.findViewById(R.id.editFileName);
        TextInputLayout inputLayout = dialogView.findViewById(R.id.inputFileNameLayout);
        inputLayout.setHint("项目名称");
        new AlertDialog.Builder(requireContext()).setTitle("新建项目").setView(dialogView)
                .setPositiveButton("确定", (d, w) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) return;
                    File current = viewModel.getCurrentPath().getValue();
                    if (current == null) return;
                    try {
                        BuildProfileStore.createProject(current, name);
                        Toast.makeText(requireContext(), "项目创建成功", Toast.LENGTH_SHORT).show();
                        viewModel.loadFiles(current);
                    } catch (Exception e) {
                        Toast.makeText(requireContext(), "创建失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                    }
                }).setNegativeButton("取消", null).show();
    }

    private void openFABMenu() {
        isFabOpen = true;
        fabMain.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        fabMain.setContentDescription("收起新建菜单");
        float density = getResources().getDisplayMetrics().density;
        if (layoutSubFabs != null) {
            layoutSubFabs.animate().cancel();
            layoutSubFabs.setAlpha(0f);
            layoutSubFabs.setTranslationY(12f * density);
            layoutSubFabs.setVisibility(View.VISIBLE);
            layoutSubFabs.animate().alpha(1f).translationY(0f).setDuration(180).start();
        }
        fabMain.animate().rotation(135).setDuration(200).start();
        if (fabNewFile != null) {
            fabNewFile.setVisibility(View.VISIBLE);
            fabNewFile.animate().alpha(1).setDuration(200).start();
        }
        if (fabNewFolder != null) {
            fabNewFolder.setVisibility(View.VISIBLE);
            fabNewFolder.animate().alpha(1).setDuration(200).start();
        }
        if (fabNewProject != null) {
            fabNewProject.setVisibility(View.VISIBLE);
            fabNewProject.animate().alpha(1).setDuration(200).start();
        }
        if (fabNewUi != null) {
            fabNewUi.setVisibility(View.VISIBLE);
            fabNewUi.animate().alpha(1).setDuration(200).start();
        }
    }

    private void closeFABMenu() {
        isFabOpen = false;
        fabMain.setContentDescription("展开新建菜单");
        fabMain.animate().rotation(0).setDuration(200).start();
        if (layoutSubFabs != null) {
            layoutSubFabs.animate().cancel();
            layoutSubFabs.animate().alpha(0f)
                    .translationY(12f * getResources().getDisplayMetrics().density)
                    .setDuration(180).start();
        }
        if (fabNewFile != null) {
            fabNewFile.animate().alpha(0).setDuration(200).start();
        }
        if (fabNewFolder != null) {
            fabNewFolder.animate().alpha(0).setDuration(200).start();
        }
        if (fabNewProject != null) {
            fabNewProject.animate().alpha(0).setDuration(200).start();
        }
        if (fabNewUi != null) {
            fabNewUi.animate().alpha(0).setDuration(200).start();
        }
        fabMain.postDelayed(() -> {
            if (layoutSubFabs != null) layoutSubFabs.setVisibility(View.GONE);
            if (fabNewFile != null) fabNewFile.setVisibility(View.GONE);
            if (fabNewFolder != null) fabNewFolder.setVisibility(View.GONE);
            if (fabNewProject != null) fabNewProject.setVisibility(View.GONE);
            if (fabNewUi != null) fabNewUi.setVisibility(View.GONE);
        }, 200);
    }

    private void showCreateFileDialog(boolean uiScript) {
        View dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_create_file, null);
        EditText input = dialogView.findViewById(R.id.editFileName);
        TextInputLayout inputLayout = dialogView.findViewById(R.id.inputFileNameLayout);
        inputLayout.setHint(uiScript ? "脚本名（自动补 .ui.py）" : "文件名（.py 会写入模板）");
        if (uiScript) input.setText("my_ui.ui.py");
        String title = uiScript ? "新建 UI 脚本" : "新建文件";
        new AlertDialog.Builder(requireContext()).setTitle(title).setView(dialogView)
                .setPositiveButton("确定", (d, w) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) return;
                    if (uiScript && !name.endsWith(".ui.py")) {
                        name = name.endsWith(".py") ? name.substring(0, name.length() - 3) + ".ui.py" : name + ".ui.py";
                    }
                    File current = viewModel.getCurrentPath().getValue();
                    if (current == null) return;
                    try {
                        File newFile = new File(current, name);
                        if (newFile.createNewFile()) {
                            if (uiScript || name.endsWith(".ui.py")) {
                                writeUiScriptTemplate(newFile);
                            } else if (name.endsWith(".py")) {
                                writePythonScriptTemplate(newFile);
                            }
                            Toast.makeText(requireContext(), "文件创建成功", Toast.LENGTH_SHORT).show();
                            viewModel.loadFiles(current);
                            openInEditor(newFile.getAbsolutePath());
                        } else {
                            Toast.makeText(requireContext(), "文件已存在", Toast.LENGTH_SHORT).show();
                        }
                    } catch (IOException e) {
                        Toast.makeText(requireContext(), "创建失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                    }
                }).setNegativeButton("取消", null).show();
    }

    private void showCreateFolderDialog() {
        View dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_create_file, null);
        EditText input = dialogView.findViewById(R.id.editFileName);
        new AlertDialog.Builder(requireContext()).setTitle("新建文件夹").setView(dialogView)
                .setPositiveButton("确定", (d, w) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) return;
                    File current = viewModel.getCurrentPath().getValue();
                    if (current == null) return;
                    if (new File(current, name).mkdir()) {
                        Toast.makeText(requireContext(), "文件夹创建成功", Toast.LENGTH_SHORT).show();
                        viewModel.loadFiles(current);
                    } else {
                        Toast.makeText(requireContext(), "创建失败，可能已存在", Toast.LENGTH_SHORT).show();
                    }
                }).setNegativeButton("取消", null).show();
    }

    private void openInEditor(String path) {
        if (path.endsWith(".ui.py")) {
            try {
                ScriptRuntime runtime = ServiceRegistry.INSTANCE.get(ScriptRuntime.class);
                if (runtime != null) runtime.hintUiWarmup(requireContext());
            } catch (Throwable t) {
                com.wumin.logger.AppLog.w("BaseFileBrowser", "ui warmup hint failed", t);
            }
        }
        Intent intent = new Intent(requireContext(), com.wumin.codeeditor.EditorActivity.class);
        intent.putExtra("file_path", path);
        startActivity(intent);
    }

    private void runScript(FileItem item) {
        ScriptRuntime runtime = ServiceRegistry.INSTANCE.get(ScriptRuntime.class);
        if (runtime == null) {
            Toast.makeText(requireContext(), "脚本运行时不可用", Toast.LENGTH_SHORT).show();
            return;
        }
        runtime.runScript(item.getPath(), false);
        Toast.makeText(requireContext(),
                item.getName().endsWith(".ui.py") ? "正在启动 UI 脚本" : "正在运行脚本",
                Toast.LENGTH_SHORT).show();
    }

    private void writePythonScriptTemplate(File file) {
        String template = "\"\"\"WuminPy Python script.\"\"\"\n\n"
                + "print(\"hello wuminpy\", flush=True)\n";
        try {
            Files.write(file.toPath(), template.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            AppLog.e("BaseFileBrowser", "writePythonScriptTemplate failed", e);
        }
    }

    private void writeUiScriptTemplate(File file) {
        String template = ""
                + "\"\"\"WuminPy UI script.\"\"\"\n\n"
                + "from wumin.util.context import show_toast\n"
                + "from wumin.ui import App, Button, Text, VStack\n\n\n"
                + "app = App()\n\n"
                + "@app\n"
                + "def page():\n"
                + "    def on_click(_view=None):\n"
                + "        show_toast(\"Button clicked\")\n\n"
                + "    return VStack(\n"
                + "        Text(\"Hello WuminPy\").text_size(22),\n"
                + "        Button(\"Click me\", on_click=on_click).fill_width(),\n"
                + "    ).padding(24).fill()\n\n\n"
                + "app.on_resume(lambda: print(\"[ui] resumed\", flush=True))\n"
                + "app.run()\n";
        try {
            Files.write(file.toPath(), template.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            AppLog.e("BaseFileBrowser", "writeUiScriptTemplate failed", e);
        }
    }

    // ======== 排序菜单（带勾选标识） ========

    private void showSortMenu(View anchor) {
        PopupMenu popup = new PopupMenu(requireContext(), anchor);
        Menu menu = popup.getMenu();

        String nameLabel = "按名称";
        String sizeLabel = "按大小";
        String dateLabel = "按日期";
        int checked = viewModel.getCurrentSortMode();
        if (checked == BaseFileBrowserViewModel.SORT_NAME) nameLabel = "✓ " + nameLabel;
        else if (checked == BaseFileBrowserViewModel.SORT_SIZE) sizeLabel = "✓ " + sizeLabel;
        else dateLabel = "✓ " + dateLabel;

        menu.add(nameLabel).setOnMenuItemClickListener(i -> {
            viewModel.setSort(BaseFileBrowserViewModel.SORT_NAME, viewModel.getCurrentSortOrder());
            return true;
        });
        menu.add(sizeLabel).setOnMenuItemClickListener(i -> {
            viewModel.setSort(BaseFileBrowserViewModel.SORT_SIZE, viewModel.getCurrentSortOrder());
            return true;
        });
        menu.add(dateLabel).setOnMenuItemClickListener(i -> {
            viewModel.setSort(BaseFileBrowserViewModel.SORT_DATE, viewModel.getCurrentSortOrder());
            return true;
        });

        boolean isAsc = viewModel.getCurrentSortOrder() == BaseFileBrowserViewModel.SORT_ASCENDING;
        menu.add(isAsc ? "切换为降序 ↓" : "切换为升序 ↑").setOnMenuItemClickListener(i -> {
            viewModel.setSortOrder(isAsc ? BaseFileBrowserViewModel.SORT_DESCENDING : BaseFileBrowserViewModel.SORT_ASCENDING);
            return true;
        });
        popup.show();
    }

    // ======== Adapter + ViewHolder ========

    private interface OnItemClickListener { void onItemClick(FileItem item); }

    private class FileItemAdapter extends ListAdapter<FileItem, FileItemAdapter.ViewHolder> {
        private final OnItemClickListener listener;
        private final Fragment fragment;

        FileItemAdapter(OnItemClickListener listener, Fragment fragment) {
            super(new DiffUtil.ItemCallback<FileItem>() {
                @Override public boolean areItemsTheSame(@NonNull FileItem a, @NonNull FileItem b) { return a.getPath().equals(b.getPath()); }
                @Override public boolean areContentsTheSame(@NonNull FileItem a, @NonNull FileItem b) {
                    return a.getPath().equals(b.getPath()) && a.getName().equals(b.getName()) && a.isDirectory() == b.isDirectory();
                }
            });
            this.listener = listener;
            this.fragment = fragment;
        }

        @NonNull @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new ViewHolder(LayoutInflater.from(parent.getContext()).inflate(getItemLayoutResId(), parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
            holder.bind(getItem(position));
        }

        class ViewHolder extends RecyclerView.ViewHolder {
            /** 类型色容器填充 14%、描边 33%：彩色底 + 图标/徽标，让类型一眼可辨。 */
            private static final int FILL_ALPHA = 0x24;
            private static final int STROKE_ALPHA = 0x55;

            private final ImageView icon;
            private final TextView typeBadge;
            private final View iconFrame;
            private final GradientDrawable iconFrameDrawable = new GradientDrawable();
            private final TextView name, sizeText, timeText;
            private final View runButton, settingsButton;

            ViewHolder(View itemView) {
                super(itemView);
                icon = itemView.findViewById(R.id.image_view_item_transform);
                typeBadge = itemView.findViewById(R.id.file_type_badge);
                name = itemView.findViewById(R.id.text_view_item_transform_name);
                sizeText = itemView.findViewById(R.id.text_view_item_transform_size);
                timeText = itemView.findViewById(R.id.text_view_item_transform_time);
                runButton = itemView.findViewById(R.id.button_item_run);
                settingsButton = itemView.findViewById(R.id.button_item_settings);
                iconFrame = itemView.findViewById(R.id.icon_background);
                float density = itemView.getResources().getDisplayMetrics().density;
                iconFrameDrawable.setCornerRadius(10f * density);
                if (iconFrame != null) {
                    iconFrame.setBackground(iconFrameDrawable);
                }
            }

            void bind(FileItem item) {
                boolean isProject = isProjectItem(item);
                FileTypeStyle.Style style = FileTypeStyle.of(item.getName(), item.isDirectory());
                if (item.isDirectory()) {
                    name.setText(isProject ? item.getName() : getCategoryDisplayName(item.getName()));
                    sizeText.setText((isProject ? "WuminPy 项目" : "文件夹")
                            + " · " + formatRelativeDate(item.getLastModified()));
                } else {
                    name.setText(item.getName());
                    sizeText.setText(style.label + " · " + formatFileSize(item.getSize())
                            + " · " + formatRelativeDate(item.getLastModified()));
                }
                timeText.setText("");
                timeText.setVisibility(View.GONE);
                int typeColor = ContextCompat.getColor(itemView.getContext(), style.colorRes);
                if (isProject) {
                    typeColor = ContextCompat.getColor(itemView.getContext(), R.color.project_accent);
                }
                if (item.isDirectory()) {
                    // 文件夹/项目目录：彩色文件夹图标，不带字母徽标。
                    if (typeBadge != null) typeBadge.setVisibility(View.GONE);
                    icon.setVisibility(View.VISIBLE);
                    icon.setImageResource(style.iconRes);
                    icon.setColorFilter(typeColor);
                } else {
                    // 文件：类型色圆角底 + 短类型徽标（PY/UI/JSON/IMG/ZIP/APK/PDF…）。
                    icon.setVisibility(View.GONE);
                    if (typeBadge != null) {
                        typeBadge.setVisibility(View.VISIBLE);
                        typeBadge.setText(style.badge);
                        typeBadge.setTextColor(typeColor);
                    }
                }
                int rgb = typeColor & 0x00FFFFFF;
                iconFrameDrawable.setColor(rgb | (FILL_ALPHA << 24));
                iconFrameDrawable.setStroke(Math.round(itemView.getResources().getDisplayMetrics().density),
                        rgb | (STROKE_ALPHA << 24));
                itemView.setOnClickListener(v -> listener.onItemClick(item));
                boolean runnableScript = !item.isDirectory() && item.getName().endsWith(".py");
                if (runButton != null) {
                    runButton.setVisibility(runnableScript ? View.VISIBLE : View.GONE);
                    if (runnableScript) {
                        runButton.setOnClickListener(v -> runScript(item));
                    } else {
                        runButton.setOnClickListener(null);
                    }
                }
                if (settingsButton != null) settingsButton.setOnClickListener(v -> showActionMenu(item));
            }

            private String getCategoryDisplayName(String name) {
                switch (name) {
                    case "00_docs": return "文档与工具";
                    case "01_basics": return "基础入门";
                    case "02_ui": return "界面 UI";
                    case "03_automation": return "自动化";
                    case "04_plugins": return "插件开发";
                    case "05_ai": return "AI 能力";
                    case "06_packaging": return "打包发布";
                    case "07_testing": return "测试压测";
                    default: return name;
                }
            }

            private void showActionMenu(FileItem item) {
                PopupMenu popup = new PopupMenu(fragment.requireContext(), settingsButton);
                popup.getMenu().add("分享").setOnMenuItemClickListener(mi -> { shareFile(item); return true; });
                if (isProjectItem(item)) {
                    popup.getMenu().add("打包项目").setOnMenuItemClickListener(mi -> {
                        Intent intent = new Intent(fragment.requireContext(),
                                com.wumin.wuminpy.apkbuilder.BuildApkActivity.class);
                        intent.putExtra("project_path", item.getPath());
                        fragment.startActivity(intent);
                        return true;
                    });
                    popup.getMenu().add("重命名").setOnMenuItemClickListener(mi -> { showRenameDialog(item); return true; });
                } else if (!item.isDirectory()) {
                    popup.getMenu().add("重命名").setOnMenuItemClickListener(mi -> { showRenameDialog(item); return true; });
                    if (item.getName().endsWith(".py")) {
                        popup.getMenu().add(item.getName().endsWith(".ui.py") ? "运行 UI" : "运行")
                                .setOnMenuItemClickListener(mi -> { runScript(item); return true; });
                        popup.getMenu().add("打包为APK").setOnMenuItemClickListener(mi -> {
                            Intent intent = new Intent(fragment.requireContext(),
                                    com.wumin.wuminpy.apkbuilder.BuildApkActivity.class);
                            intent.putExtra("script_path", item.getPath());
                            fragment.startActivity(intent);
                            return true;
                        });
                    }
                }
                popup.getMenu().add("删除").setOnMenuItemClickListener(mi -> { showDeleteDialog(item); return true; });
                popup.show();
            }

            private boolean isProjectItem(FileItem item) {
                return item.isDirectory() && BuildProfileStore.isProjectDir(new File(item.getPath()));
            }

            private void shareFile(FileItem item) {
                File source = new File(item.getPath());
                if (source.isDirectory()) {
                    // Zip directory to temp file, then share
                    File tempDir = new File(fragment.requireContext().getCacheDir(), "share");
                    tempDir.mkdirs();
                    File zipFile = new File(tempDir, item.getName() + ".zip");
                    try {
                        zipDirectory(source, zipFile);
                        Uri uri = FileProvider.getUriForFile(fragment.requireContext(),
                                fragment.requireContext().getPackageName() + ".fileprovider",
                                zipFile);
                        Intent share = new Intent(Intent.ACTION_SEND);
                        share.setDataAndType(uri, "application/zip");
                        share.putExtra(Intent.EXTRA_STREAM, uri);
                        share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        fragment.startActivity(Intent.createChooser(share,
                                "分享 " + item.getName() + ".zip"));
                    } catch (Exception e) {
                        Toast.makeText(fragment.requireContext(),
                                "压缩失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                    }
                } else {
                    Intent share = new Intent(Intent.ACTION_SEND);
                    Uri uri = FileProvider.getUriForFile(fragment.requireContext(),
                            fragment.requireContext().getPackageName() + ".fileprovider", source);
                    share.setDataAndType(uri, getMimeType(item.getPath()));
                    share.putExtra(Intent.EXTRA_STREAM, uri);
                    share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    fragment.startActivity(Intent.createChooser(share, "分享 " + item.getName()));
                }
            }

            private void zipDirectory(File sourceDir, File zipFile) throws Exception {
                try (java.io.FileOutputStream fos = new java.io.FileOutputStream(zipFile);
                     java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(fos)) {
                    zipDir(sourceDir, sourceDir.getName(), zos);
                }
            }

            private void zipDir(File dir, String baseName,
                                java.util.zip.ZipOutputStream zos) throws Exception {
                File[] files = dir.listFiles();
                if (files == null) return;
                byte[] buf = new byte[8192];
                for (File file : files) {
                    String entryName = baseName + "/" + file.getName();
                    if (file.isDirectory()) {
                        zos.putNextEntry(new java.util.zip.ZipEntry(entryName + "/"));
                        zos.closeEntry();
                        zipDir(file, entryName, zos);
                    } else {
                        zos.putNextEntry(new java.util.zip.ZipEntry(entryName));
                        try (java.io.FileInputStream fis = new java.io.FileInputStream(file)) {
                            int n;
                            while ((n = fis.read(buf)) != -1) zos.write(buf, 0, n);
                        }
                        zos.closeEntry();
                    }
                }
            }

            private void showRenameDialog(FileItem item) {
                View dv = LayoutInflater.from(fragment.requireContext()).inflate(R.layout.dialog_create_file, null);
                EditText input = dv.findViewById(R.id.editFileName);
                input.setText(item.getName());
                new AlertDialog.Builder(fragment.requireContext()).setTitle("重命名").setView(dv)
                        .setPositiveButton("确定", (d, w) -> {
                            String newName = input.getText().toString().trim();
                            if (newName.isEmpty() || newName.equals(item.getName())) return;
                            if (new File(item.getPath()).renameTo(new File(new File(item.getPath()).getParent(), newName))) {
                                Toast.makeText(fragment.requireContext(), "重命名成功", Toast.LENGTH_SHORT).show();
                                refreshFileList();
                            } else {
                                Toast.makeText(fragment.requireContext(), "重命名失败", Toast.LENGTH_SHORT).show();
                            }
                        }).setNegativeButton("取消", null).show();
            }

            private void showDeleteDialog(FileItem item) {
                new AlertDialog.Builder(fragment.requireContext()).setTitle("删除")
                        .setMessage("确定删除 " + item.getName() + " 吗？")
                        .setPositiveButton("确定", (d, w) -> {
                            File file = new File(item.getPath());
                            boolean deleted = file.isDirectory() ? deleteRecursive(file) : file.delete();
                            Toast.makeText(fragment.requireContext(), deleted ? "删除成功" : "删除失败", Toast.LENGTH_SHORT).show();
                            if (deleted) refreshFileList();
                        }).setNegativeButton("取消", null).show();
            }

            private boolean deleteRecursive(File fileOrDirectory) {
                if (fileOrDirectory.isDirectory()) {
                    Path path = fileOrDirectory.toPath();
                    try (DirectoryStream<Path> stream = Files.newDirectoryStream(path)) {
                        for (Path entry : stream) deleteRecursive(entry.toFile());
                    } catch (IOException e) { return false; }
                }
                return fileOrDirectory.delete();
            }

            private void refreshFileList() {
                File currentPath = viewModel.getCurrentPath().getValue();
                if (currentPath != null) viewModel.loadFiles(currentPath);
            }

            private void openFile(FileItem item) {
                Intent intent = new Intent(Intent.ACTION_VIEW);
                Uri uri = FileProvider.getUriForFile(fragment.requireContext(),
                        fragment.requireContext().getPackageName() + ".fileprovider", new File(item.getPath()));
                intent.setDataAndType(uri, getMimeType(item.getPath()));
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                try {
                    fragment.startActivity(Intent.createChooser(intent, "选择应用打开"));
                } catch (ActivityNotFoundException e) {
                    Toast.makeText(fragment.requireContext(), "没有应用可以打开此文件", Toast.LENGTH_SHORT).show();
                }
            }

            private String getMimeType(String path) {
                String ext = MimeTypeMap.getFileExtensionFromUrl(path);
                return ext != null ? MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) : "*/*";
            }

            private String formatFileSize(long size) {
                if (size <= 0) return "0 B";
                String[] units = {"B", "KB", "MB", "GB", "TB"};
                int g = (int) (Math.log10(size) / Math.log10(1024));
                return String.format(Locale.getDefault(), "%.1f %s", size / Math.pow(1024, g), units[g]);
            }

            private String formatDate(long ts) {
                if (ts <= 0) return "";
                return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(new Date(ts));
            }

            /**
             * 列表里的时间用相对格式：近一周显示「刚刚 / N 分钟前 / N 小时前 / 昨天 / N 天前」，
             * 超过一周显示「N 周前」，超过一个月才退回绝对日期。
             * 绝对日期「2026-11-20 23:28」在每行都出现会把副标题撑长，扫读时反而是噪音。
             */
            private String formatRelativeDate(long ts) {
                if (ts <= 0) return "";
                long now = System.currentTimeMillis();
                long diff = now - ts;
                if (diff < 0) return formatDate(ts);

                final long minute = 60L * 1000;
                final long hour = 60 * minute;
                final long day = 24 * hour;

                if (diff < minute) return "刚刚";
                if (diff < hour) return (diff / minute) + " 分钟前";
                if (diff < day) return (diff / hour) + " 小时前";
                if (diff < 2 * day) return "昨天";
                if (diff < 7 * day) return (diff / day) + " 天前";
                if (diff < 30 * day) return (diff / (7 * day)) + " 周前";
                return formatDate(ts);
            }
        }
    }
}
