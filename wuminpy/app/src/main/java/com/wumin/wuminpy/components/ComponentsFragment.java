package com.wumin.wuminpy.components;

import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.color.MaterialColors;
import com.wumin.wuminpy.R;

import android.app.AlertDialog;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

/**
 * 「扩展 → 扩展包」子页：列出可下载的运行组件（NumPy、ONNX、NDK 等），
 * 支持安装、暂停/续传、删除和远程清单设置。
 *
 * <p>原侧边栏「组件管理」的 UI 本体迁到这里，旧 Activity 已删除。
 * 数据格式仍由 {@link ComponentManager} 管理，未改变。</p>
 */
public class ComponentsFragment extends Fragment {

    private final ExecutorService loader = Executors.newSingleThreadExecutor();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());

    private LinearLayout container;
    private TextView status;
    private volatile boolean busy;
    private int viewGeneration;

    private final Map<String, Holder> holders = new HashMap<>();
    private final Map<String, TaskState> taskStates = new HashMap<>();
    private final Map<String, ComponentManager.DownloadControl> controls = new HashMap<>();
    private String activeTaskId;

    /** 单个组件的下载/校验/解压状态，仅在主线程读写。 */
    private static final class TaskState {
        String stage = "";
        long done;
        long total;
        boolean active;
        boolean paused;
        boolean pausing;
        String error;
    }

    private static final class Holder {
        final ComponentManager.Component component;
        final TextView state;
        final TextView meta;
        final View progressBox;
        final ProgressBar progressBar;
        final TextView progressText;
        final MaterialButton action;

        Holder(ComponentManager.Component component, View card) {
            this.component = component;
            this.state = card.findViewById(R.id.tv_component_state);
            this.meta = card.findViewById(R.id.tv_component_meta);
            this.progressBox = card.findViewById(R.id.component_progress_box);
            this.progressBar = card.findViewById(R.id.component_progress);
            this.progressText = card.findViewById(R.id.tv_component_progress);
            this.action = card.findViewById(R.id.btn_component_action);
        }
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_components, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        viewGeneration++;
        container = view.findViewById(R.id.listContainer);
        status = view.findViewById(R.id.txtStatus);
        refresh();
    }

    @Override
    public void onDestroyView() {
        container = null;
        status = null;
        holders.clear();
        super.onDestroyView();
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        loader.shutdownNow();
        executor.shutdownNow();
        super.onDestroy();
    }

    /** 重新加载组件清单。宿主「刷新」按钮在扩展包子页时调用。 */
    public void refresh() {
        if (container == null) return;
        final int generation = viewGeneration;
        final Context appContext = requireContext().getApplicationContext();
        container.removeAllViews();
        holders.clear();
        setStatus("加载清单中…");
        loader.execute(() -> {
            final List<ComponentManager.Component> list = ComponentManager.load(appContext);
            handler.post(() -> {
                if (!isAdded() || generation != viewGeneration || container == null) return;
                container.removeAllViews();
                holders.clear();
                if (list.isEmpty()) {
                    setStatus("清单为空");
                    return;
                }
                setStatus("");
                for (ComponentManager.Component c : list) addRow(c);
            });
        });
    }

    /** 宿主顶部「清单」按钮：编辑远程清单 URL。 */
    public void showManifestDialog() {
        if (!isAdded()) return;
        final Context ctx = requireContext();
        View form = LayoutInflater.from(ctx).inflate(
                com.wumin.core.ui.R.layout.view_theme_input_dialog, null);
        final com.google.android.material.textfield.TextInputLayout inputLayout =
                form.findViewById(com.wumin.core.ui.R.id.theme_dialog_input_layout_1);
        final com.google.android.material.textfield.TextInputEditText input =
                form.findViewById(com.wumin.core.ui.R.id.theme_dialog_input_edit_1);
        form.findViewById(com.wumin.core.ui.R.id.theme_dialog_input_layout_2)
                .setVisibility(View.GONE);
        inputLayout.setHint("远程清单 URL");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setSingleLine(true);
        input.setText(ComponentManager.getRemoteManifest(ctx));

        new AlertDialog.Builder(ctx)
                .setTitle("扩展包清单")
                .setMessage("远程清单 URL（可留空；留空时只使用内置清单）")
                .setView(form)
                .setPositiveButton("保存", (dialog, which) -> {
                    if (!isAdded()) return;
                    ComponentManager.setRemoteManifest(requireContext(), input.getText().toString().trim());
                    Toast.makeText(requireContext(), "已保存，正在刷新清单", Toast.LENGTH_SHORT).show();
                    refresh();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void addRow(ComponentManager.Component c) {
        Context ctx = requireContext();
        View card = LayoutInflater.from(ctx).inflate(R.layout.item_component, container, false);
        TextView title = card.findViewById(R.id.tv_component_name);
        TextView desc = card.findViewById(R.id.tv_component_desc);

        title.setText(c.name);
        String detail = c.description;
        if (TextUtils.isEmpty(detail)) detail = c.url;
        desc.setText(detail);

        Holder holder = new Holder(c, card);
        holders.put(c.id, holder);
        holder.action.setOnClickListener(v -> onAction(holder));
        container.addView(card);
        applyHolder(holder);
    }

    private void onAction(Holder h) {
        ComponentManager.Component c = h.component;
        Context ctx = requireContext();
        boolean installed = ComponentManager.isInstalled(ctx, c);
        if (installed) {
            if (busy) {
                Toast.makeText(ctx, "正在处理其他任务", Toast.LENGTH_SHORT).show();
                return;
            }
            busy = true;
            final Context appContext = ctx.getApplicationContext();
            updateAllRows();
            executor.execute(() -> {
                String error = null;
                try {
                    ComponentManager.remove(appContext, c);
                } catch (Exception e) {
                    error = String.valueOf(e.getMessage());
                }
                final String err = error;
                handler.post(() -> {
                    busy = false;
                    if (!isAdded()) return;
                    if (err != null) {
                        if (container != null) {
                            setStatus("删除失败: " + err);
                            Toast.makeText(requireContext(), "删除失败: " + err,
                                    Toast.LENGTH_LONG).show();
                            updateAllRows();
                        }
                        return;
                    }
                    if (container != null) {
                        setStatus("已删除 " + c.name);
                        Toast.makeText(requireContext(), "已删除 " + c.name,
                                Toast.LENGTH_SHORT).show();
                        updateAllRows();
                    }
                });
            });
            return;
        }

        TaskState task = taskStates.get(c.id);
        if (task != null && task.active) {
            if (!task.pausing && "下载".equals(task.stage)) {
                ComponentManager.DownloadControl control = controls.get(c.id);
                if (control != null) {
                    task.pausing = true;
                    control.pause();
                    applyHolder(h);
                }
            }
            return;
        }
        if (busy) {
            Toast.makeText(ctx, "正在处理其他任务", Toast.LENGTH_SHORT).show();
            return;
        }
        startInstall(h.component);
    }

    private void startInstall(ComponentManager.Component c) {
        if (container == null) return;
        final Context appContext = requireContext().getApplicationContext();
        busy = true;
        activeTaskId = c.id;
        final ComponentManager.DownloadControl control = new ComponentManager.DownloadControl();
        controls.put(c.id, control);
        TaskState state = new TaskState();
        state.stage = "下载";
        state.done = ComponentManager.cachedBytes(appContext, c);
        state.total = c.size;
        state.active = true;
        taskStates.put(c.id, state);
        updateAllRows();
        executor.execute(() -> ComponentManager.install(appContext, c, new ComponentManager.Listener() {
            @Override
            public void onProgress(String stage, long done, long total) {
                handler.post(() -> {
                    TaskState cur = taskStates.get(c.id);
                    if (cur == null) return;
                    cur.active = true;
                    cur.paused = false;
                    cur.pausing = false;
                    cur.stage = stage;
                    cur.done = done;
                    cur.total = total;
                    cur.error = null;
                    if (!isAdded() || container == null) return;
                    updateRow(c.id);
                });
            }

            @Override
            public void onPaused(String stage, long done, long total) {
                handler.post(() -> {
                    TaskState cur = taskStates.get(c.id);
                    if (cur != null) {
                        cur.active = false;
                        cur.paused = true;
                        cur.pausing = false;
                        cur.stage = stage;
                        cur.done = done;
                        cur.total = total;
                    }
                    if (c.id.equals(activeTaskId)) activeTaskId = null;
                    controls.remove(c.id);
                    busy = false;
                    if (!isAdded() || container == null) return;
                    updateAllRows();
                });
            }

            @Override
            public void onDone(String message) {
                handler.post(() -> {
                    taskStates.remove(c.id);
                    controls.remove(c.id);
                    if (c.id.equals(activeTaskId)) activeTaskId = null;
                    busy = false;
                    if (!isAdded() || container == null) return;
                    setStatus(message);
                    updateAllRows();
                    Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show();
                });
            }

            @Override
            public void onError(String message) {
                handler.post(() -> {
                    TaskState cur = taskStates.get(c.id);
                    if (cur == null) {
                        cur = new TaskState();
                        taskStates.put(c.id, cur);
                    }
                    cur.active = false;
                    cur.paused = false;
                    cur.pausing = false;
                    cur.stage = "下载";
                    cur.error = message;
                    cur.done = ComponentManager.cachedBytes(appContext, c);
                    if (c.id.equals(activeTaskId)) activeTaskId = null;
                    controls.remove(c.id);
                    busy = false;
                    if (!isAdded() || container == null) return;
                    setStatus("失败: " + message);
                    updateAllRows();
                    Toast.makeText(requireContext(), "失败: " + message,
                            Toast.LENGTH_LONG).show();
                });
            }
        }, control));
    }

    private void updateRow(String id) {
        Holder h = holders.get(id);
        if (h != null && container != null) applyHolder(h);
    }

    private void updateAllRows() {
        if (container == null) return;
        for (Holder h : holders.values()) applyHolder(h);
    }

    private void applyHolder(Holder h) {
        Context ctx = requireContext();
        ComponentManager.Component c = h.component;
        boolean installed = ComponentManager.isInstalled(ctx, c);
        TaskState task = taskStates.get(c.id);
        long partial = installed ? 0 : ComponentManager.partialBytes(ctx, c);
        long cached = installed ? 0 : ComponentManager.cachedBytes(ctx, c);

        h.state.setText(installed ? "已安装" : "未安装");
        applyStateChip(h.state, installed);

        String size = ComponentManager.humanSize(c.size);
        h.meta.setText(installed
                ? size + "  ·  " + ComponentManager.installDir(ctx, c).getAbsolutePath()
                : size);

        boolean showProgress = task != null || partial > 0;
        h.progressBox.setVisibility(showProgress ? View.VISIBLE : View.GONE);
        h.progressBar.setVisibility(View.VISIBLE);
        h.progressBar.setIndeterminate(false);
        h.progressBar.setProgress(0);
        if (task != null) {
            int percent = task.total > 0
                    ? (int) Math.max(0, Math.min(100, task.done * 100 / task.total)) : 0;
            if (task.error != null) {
                h.progressBar.setIndeterminate(false);
                h.progressBar.setProgress(percent);
                h.progressBar.setVisibility(cached > 0 || percent > 0
                        ? View.VISIBLE : View.GONE);
                h.progressText.setText("失败: " + task.error
                        + (percent > 0 ? "（已下载 " + percent + "%）" : ""));
            } else if (task.paused) {
                h.progressBar.setIndeterminate(false);
                h.progressBar.setProgress(percent);
                h.progressText.setText("已暂停 · " + percent + "%"
                        + progressDetail(task.done, task.total));
            } else if (task.active && "下载".equals(task.stage)) {
                h.progressBar.setIndeterminate(false);
                h.progressBar.setProgress(percent);
                h.progressText.setText("下载 " + percent + "%"
                        + progressDetail(task.done, task.total));
            } else {
                h.progressBar.setIndeterminate(true);
                h.progressText.setText(stageLabel(task.stage));
            }
        } else if (partial > 0) {
            int percent = c.size > 0
                    ? (int) Math.max(0, Math.min(100, partial * 100 / c.size)) : 0;
            h.progressBar.setIndeterminate(false);
            h.progressBar.setProgress(percent);
            h.progressText.setText("已下载 " + percent + "% · 可继续下载"
                    + progressDetail(partial, c.size));
        }

        boolean errorColor = false;
        if (installed) {
            boolean removable = ComponentManager.canRemove(ctx, c);
            h.action.setText(removable ? "删除" : "已安装（共享目录）");
            h.action.setEnabled(removable && !busy);
            errorColor = removable;
        } else if (task != null && task.error != null) {
            h.action.setText("重试");
            h.action.setEnabled(!busy);
        } else if (task != null && task.paused) {
            h.action.setText("继续");
            h.action.setEnabled(!busy);
        } else if (task != null && task.active) {
            if (task.pausing) {
                h.action.setText("暂停中…");
                h.action.setEnabled(false);
            } else if ("下载".equals(task.stage)) {
                h.action.setText("暂停");
                h.action.setEnabled(true);
            } else {
                h.action.setText("安装中…");
                h.action.setEnabled(false);
            }
        } else {
            h.action.setText(partial > 0 ? "继续下载" : "下载安装");
            h.action.setEnabled(!busy);
        }
        int textColorAttr = errorColor
                ? androidx.appcompat.R.attr.colorError
                : androidx.appcompat.R.attr.colorPrimary;
        h.action.setTextColor(MaterialColors.getColor(h.action, textColorAttr));
    }

    private static String stageLabel(String stage) {
        if ("校验".equals(stage)) return "正在校验安装包…";
        if ("校验归档".equals(stage)) return "正在校验归档…";
        if ("解压".equals(stage)) return "正在解压…";
        if (TextUtils.isEmpty(stage)) return "处理中…";
        return stage + "…";
    }

    private static String progressDetail(long done, long total) {
        if (total <= 0) return "";
        return "（" + ComponentManager.humanSize(done)
                + " / " + ComponentManager.humanSize(total) + "）";
    }

    private static void applyStateChip(TextView chip, boolean installed) {
        if (installed) {
            chip.setBackgroundResource(R.drawable.app_bg_chip_active);
            chip.setTextColor(MaterialColors.getColor(
                    chip, com.google.android.material.R.attr.colorOnTertiaryContainer));
        } else {
            chip.setBackgroundResource(R.drawable.app_bg_chip_neutral);
            chip.setTextColor(MaterialColors.getColor(
                    chip, com.google.android.material.R.attr.colorOnSurfaceVariant));
        }
    }

    private void setStatus(String text) {
        if (status == null) return;
        status.setVisibility(TextUtils.isEmpty(text) ? View.GONE : View.VISIBLE);
        status.setText(text);
    }
}
