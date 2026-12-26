package com.wumin.wuminpy.components;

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
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.color.MaterialColors;
import com.wumin.wuminpy.R;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 「扩展 → 扩展包」子页：列出可下载的运行组件（NumPy、ONNX、NDK 等），
 * 支持安装、删除和远程清单设置。
 *
 * <p>原侧边栏「组件管理」的 UI 本体迁到这里，旧 Activity 已删除。
 * 数据格式仍由 {@link ComponentManager} 管理，未改变。</p>
 */
public class ComponentsFragment extends Fragment {

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());

    private LinearLayout container;
    private ProgressBar progress;
    private TextView status;
    private volatile boolean busy;
    private int viewGeneration;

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
        progress = view.findViewById(R.id.progress);
        status = view.findViewById(R.id.txtStatus);
        refresh();
    }

    @Override
    public void onDestroyView() {
        handler.removeCallbacksAndMessages(null);
        container = null;
        progress = null;
        status = null;
        super.onDestroyView();
    }

    @Override
    public void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }

    /** 重新加载组件清单。宿主「刷新」按钮在扩展包子页时调用。 */
    public void refresh() {
        if (container == null) return;
        final int generation = viewGeneration;
        final Context appContext = requireContext().getApplicationContext();
        container.removeAllViews();
        setStatus("加载清单中…");
        executor.execute(() -> {
            final List<ComponentManager.Component> list = ComponentManager.load(appContext);
            handler.post(() -> {
                if (!isAdded() || generation != viewGeneration || container == null) return;
                container.removeAllViews();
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
        TextView state = card.findViewById(R.id.tv_component_state);
        TextView desc = card.findViewById(R.id.tv_component_desc);
        TextView meta = card.findViewById(R.id.tv_component_meta);
        MaterialButton action = card.findViewById(R.id.btn_component_action);

        title.setText(c.name);
        String detail = c.description;
        if (TextUtils.isEmpty(detail)) detail = c.url;
        desc.setText(detail);

        final boolean installed = ComponentManager.isInstalled(ctx, c);
        state.setText(installed ? "已安装" : "未安装");
        applyStateChip(state, installed);

        String size = ComponentManager.humanSize(c.size);
        meta.setText(installed
                ? size + "  ·  " + ComponentManager.installDir(ctx, c).getAbsolutePath()
                : size);

        final boolean removable = !installed || ComponentManager.canRemove(ctx, c);
        action.setText(installed ? (removable ? "删除" : "已安装（共享目录）") : "下载安装");
        action.setEnabled(!installed || removable);
        int textColorAttr = installed && removable
                ? androidx.appcompat.R.attr.colorError
                : androidx.appcompat.R.attr.colorPrimary;
        action.setTextColor(MaterialColors.getColor(action, textColorAttr));
        action.setOnClickListener(v -> {
            if (busy) {
                Toast.makeText(ctx, "正在处理其他任务", Toast.LENGTH_SHORT).show();
                return;
            }
            if (installed) {
                final Context appContext = ctx.getApplicationContext();
                executor.execute(() -> {
                    try {
                        ComponentManager.remove(appContext, c);
                    } catch (Exception e) {
                        handler.post(() -> {
                            if (!isAdded() || getView() == null) return;
                            Toast.makeText(requireContext(), "删除失败: " + e.getMessage(),
                                    Toast.LENGTH_LONG).show();
                        });
                        return;
                    }
                    handler.post(() -> {
                        if (!isAdded() || getView() == null) return;
                        Toast.makeText(requireContext(), "已删除 " + c.name, Toast.LENGTH_SHORT).show();
                        refresh();
                    });
                });
            } else {
                startInstall(c);
            }
        });

        container.addView(card);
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

    private void startInstall(ComponentManager.Component c) {
        busy = true;
        progress.setVisibility(View.VISIBLE);
        progress.setProgress(0);
        setStatus("准备下载 " + c.name);
        final Context appContext = requireContext().getApplicationContext();
        executor.execute(() -> ComponentManager.install(appContext, c, new ComponentManager.Listener() {
            @Override
            public void onProgress(String stage, long done, long total) {
                handler.post(() -> {
                    if (!isAdded() || getView() == null || progress == null) return;
                    setStatus(stage + (total > 0
                            ? String.format(java.util.Locale.US, " %d%% (%s/%s)",
                            (int) (done * 100 / total),
                            ComponentManager.humanSize(done),
                            ComponentManager.humanSize(total))
                            : "…"));
                    if (total > 0) progress.setProgress((int) (done * 100 / total));
                });
            }

            @Override
            public void onDone(String message) {
                busy = false;
                handler.post(() -> {
                    if (!isAdded() || getView() == null || progress == null) return;
                    progress.setVisibility(View.GONE);
                    setStatus(message);
                    Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show();
                    refresh();
                });
            }

            @Override
            public void onError(String message) {
                busy = false;
                handler.post(() -> {
                    if (!isAdded() || getView() == null || progress == null) return;
                    progress.setVisibility(View.GONE);
                    setStatus("失败: " + message);
                    Toast.makeText(requireContext(), "失败: " + message, Toast.LENGTH_LONG).show();
                });
            }
        }));
    }

    private void setStatus(String text) {
        if (status == null) return;
        status.setVisibility(TextUtils.isEmpty(text) ? View.GONE : View.VISIBLE);
        status.setText(text);
    }
}
