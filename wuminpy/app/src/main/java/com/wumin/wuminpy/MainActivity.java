package com.wumin.wuminpy;

import java.io.File;
import java.util.List;
import java.util.Objects;

import com.hjq.permissions.permission.PermissionLists;
import com.hjq.permissions.XXPermissions;
import com.wumin.ai.api.AINavigation;
import com.wumin.codeeditor.LogActivity;
import com.wumin.codeeditor.PylspServerManager;
import com.wumin.core.AppConfig;
import com.wumin.core.ServiceRegistry;
import com.wumin.core.TerminalNavigation;
import com.wumin.debug.VSCodeDebugServer;
import com.wumin.floating.FloatingWindowService;
import com.wumin.logger.AppLog;
import com.wumin.merminal.TerminalSetupHelper;
import com.wumin.python.PythonRunner;
import com.wumin.screen.ScreenCaptureService;
import com.wumin.wuminpy.databinding.ActivityMainBinding;
import com.wumin.wuminpy.drawer.DrawerAdapter;
import com.wumin.wuminpy.drawer.DrawerMenuConfig;
import com.wumin.wuminpy.drawer.DrawerMenuItem;
import com.wumin.wuminpy.drawer.FrostDrawerBinder;
import com.wumin.wuminpy.git.GitConfigActivity;
import com.wumin.wuminpy.ui.IOnBackPressed;
import com.wumin.wuminpy.update.AppUpdateManager;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.MenuItem;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.core.view.GravityCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.fragment.app.Fragment;
import androidx.navigation.fragment.NavHostFragment;
import androidx.navigation.NavController;
import androidx.navigation.Navigation;
import androidx.navigation.ui.AppBarConfiguration;
import androidx.navigation.ui.NavigationUI;
import androidx.recyclerview.widget.RecyclerView;

public class MainActivity extends com.wumin.core.ui.BaseHostActivity {

    private static final String TAG = "MainActivity";
    private static final String PREF_DRAWER_EXPANDED = "drawer_expanded";
    private static final String PREF_DISCLAIMER_ACCEPTED = "disclaimer_accepted";
    private static final String PREF_ENVIRONMENT_STATE = "environment_state";
    private static final String PREF_RUNTIME_READY = "runtime_ready";
    private static final String PREF_RUNTIME_BUNDLE_VERSION = "runtime_bundle_version";
    private static final String PREF_ASSET_BUNDLE_VERSION = "asset_bundle_version";
    private static final String PREF_LAST_UPDATE_TIME = "last_update_time"; // Legacy marker.
    private static final long DOUBLE_BACK_INTERVAL = 2000;
    /** 每次进程启动只做一次后台版本检查，避免回到首页时反复弹。 */
    private static boolean sStartupUpdateChecked;

    // ── 抽屉 ──
    private ActivityMainBinding binding;
    private DrawerLayout drawerLayout;
    private DrawerController drawerController;
    private VSCodeBridge vscodeBridge;
    private PylspServerManager pylspManager;

    // ── 悬浮窗 ──
    private FloatingWindowService.MsgBinder binder;
    private boolean isBound;
    private boolean pendingShowFloat;
    private final ServiceConnection floatConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            binder = (FloatingWindowService.MsgBinder) service;
            isBound = true;
            if (pendingShowFloat) {
                binder.showFloatingWindow();
                pendingShowFloat = false;
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            isBound = false;
            binder = null;
        }
    };

    // ── 录屏 ──
    private MediaProjectionManager mProjectionManager;
    private final ActivityResultLauncher<Intent> screenCaptureLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                    Intent serviceIntent = new Intent(this, ScreenCaptureService.class);
                    serviceIntent.putExtra("resultCode", result.getResultCode());
                    serviceIntent.putExtra("resultData", result.getData());

                    DisplayMetrics metrics = new DisplayMetrics();
                    getWindowManager().getDefaultDisplay().getRealMetrics(metrics);
                    serviceIntent.putExtra("screenWidth", metrics.widthPixels);
                    serviceIntent.putExtra("screenHeight", metrics.heightPixels);
                    serviceIntent.putExtra("screenDensity", metrics.densityDpi);

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        startForegroundService(serviceIntent);
                    } else {
                        startService(serviceIntent);
                    }
                    // 🌟 不再在这里通知 VS Code，改由 ScreenCaptureService 在 H264 服务器就绪后通知
                } else {
                    Toast.makeText(this, "已取消投屏", Toast.LENGTH_SHORT).show();
                    vscodeBridge.notifyScreenRejected();
                }
            });

    // ═══════════════════════════════════════════════════════
    // 生命周期
    // ═══════════════════════════════════════════════════════

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        // 界面效果：页面只负责"告诉基类结构在哪"，具体渲染由效果决定
        View drawerPanel = findViewById(R.id.drawer_panel);
        applySystemBarInsets(findViewById(R.id.app_bar), drawerPanel,
                binding.appBarMain.contentMain.bottomNavView);
        FrostDrawerBinder.bind(binding.drawerLayout, drawerPanel);
        setSupportActionBar(binding.appBarMain.toolbar);

        mProjectionManager = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);

        if (savedInstanceState == null) {
            showDisclaimerIfNeeded();
        }
        if (new File(getFilesDir(), "home").exists()) {
            // 写 shell 配置是磁盘 IO，别压在主线程
            new Thread(() -> {
                try {
                    TerminalSetupHelper.createBashConfig(this);
                } catch (Exception e) {
                    AppLog.w(TAG, "createBashConfig failed", e);
                }
            }, "bash-config").start();
        }

        // 导航
        NavHostFragment navHostFragment = (NavHostFragment) getSupportFragmentManager()
                .findFragmentById(R.id.nav_host_fragment_content_main);
        NavController navController = Objects.requireNonNull(navHostFragment).getNavController();
        AppBarConfiguration appBarConfig = new AppBarConfiguration.Builder(
                R.id.nav_transform, R.id.nav_reflow, R.id.nav_slideshow,
                R.id.nav_script, R.id.nav_plugin, R.id.nav_settings)
                .setOpenableLayout(binding.drawerLayout).build();
        NavigationUI.setupActionBarWithNavController(this, navController, appBarConfig);
        NavigationUI.setupWithNavController(binding.appBarMain.contentMain.bottomNavView, navController);
        tintDrawerArrow();

        // 抽屉
        drawerLayout = findViewById(R.id.drawer_layout);
        RecyclerView drawerRecycler = findViewById(R.id.drawer_recycler);
        drawerController = new DrawerController(this, this::handleNavigation);
        drawerController.setup(drawerRecycler, savedInstanceState);
        findViewById(R.id.btn_drawer_exit).setOnClickListener(v -> finishAffinity());

        // 返回键
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            private long lastBackPressTime;

            @Override
            public void handleOnBackPressed() {
                if (drawerLayout.isDrawerOpen(GravityCompat.START)) {
                    drawerLayout.closeDrawer(GravityCompat.START);
                    return;
                }
                Fragment f = getCurrentFragment();
                if (f instanceof IOnBackPressed && ((IOnBackPressed) f).onBackPressed()) return;

                long now = System.currentTimeMillis();
                if (now - lastBackPressTime < DOUBLE_BACK_INTERVAL) {
                    startHomeActivity();
                } else {
                    lastBackPressTime = now;
                    Toast.makeText(MainActivity.this, "再按一次退出程序", Toast.LENGTH_SHORT).show();
                }
            }
        });

        // VS Code 指令桥接
        vscodeBridge = new VSCodeBridge(this);
        vscodeBridge.setup();

        // Debug builds expose the ADB remote bridge on 127.0.0.1:8080 after launch.
        if (BuildConfig.DEBUG && !VSCodeDebugServer.getInstance().isRunning()) {
            VSCodeDebugServer.getInstance().start(VSCodeDebugServer.DebugMode.ADB, 8080);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (drawerController != null) drawerController.refreshStates();
        // 用户可能刚从「安装未知应用」设置页回来：续上刚才中断的安装
        new AppUpdateManager(this).resumePendingInstall();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (drawerController != null) drawerController.saveExpandedState();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        // Pass avatar picker result to the drawer adapter
        DrawerAdapter drawerAdapter = drawerController == null ? null : drawerController.getAdapter();
        if (drawerAdapter != null) {
            for (int i = 0; i < drawerAdapter.getItemCount(); i++) {
                if (drawerAdapter.getItemViewType(i) == DrawerMenuItem.TYPE_HEADER) {
                    RecyclerView.ViewHolder holder = binding.drawerRecycler
                            .findViewHolderForAdapterPosition(i);
                    if (holder instanceof DrawerAdapter.HeaderViewHolder) {
                        ((DrawerAdapter.HeaderViewHolder) holder)
                                .handleAvatarResult(requestCode, resultCode, data);
                    }
                    break;
                }
            }
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (isBound) {
            unbindService(floatConnection);
            isBound = false;
        }
    }

    // ═══════════════════════════════════════════════════════
    // 抽屉
    // ═══════════════════════════════════════════════════════

    private void handleNavigation(int itemId) {
        if (itemId == DrawerMenuConfig.ID_RECORD)
            startActivity(new Intent(this, com.wumin.automation.scheduler.RecordActivity.class));
        else if (itemId == DrawerMenuConfig.ID_TRIGGERS)
            startActivity(new Intent(this, com.wumin.automation.scheduler.TriggersActivity.class));
        else if (itemId == DrawerMenuConfig.ID_COMPONENTS)
            startActivity(new Intent(this, com.wumin.wuminpy.components.ComponentsActivity.class));
        else if (itemId == DrawerMenuConfig.ID_EXIT)
            finishAffinity();
        else if (itemId == DrawerMenuConfig.ID_LSP_CONFIG)
            startActivity(new Intent(this, com.wumin.codeeditor.LspConfigActivity.class));
        else if (itemId == DrawerMenuConfig.ID_MORE_SETTINGS)
            startActivity(new Intent(this, MoreActivity.class));
        else if (itemId == DrawerMenuConfig.ID_GIT_CONFIG)
            startActivity(new Intent(this, GitConfigActivity.class));
        else if (itemId == DrawerMenuConfig.ID_ACCENT)
            startActivity(new Intent(this, com.wumin.wuminpy.ui.AccentPresetsActivity.class));
        else if (itemId == DrawerMenuConfig.ID_AI_CONFIG) {
            ServiceRegistry.INSTANCE.get(AINavigation.class).openConfig(this);
        } else if (itemId == DrawerMenuConfig.ID_DEV_TUTORIAL) {
            showConnectionTutorial();
        } else if (itemId == DrawerMenuConfig.ID_CHECK_UPDATE) {
            new AppUpdateManager(this).checkForUpdates();
        } else if (itemId == DrawerMenuConfig.ID_OPENSOURCE) {
            startInfoPage(getString(R.string.opensource_title), getString(R.string.opensource_content));
        } else if (itemId == DrawerMenuConfig.ID_PRIVACY) {
            startInfoPage(getString(R.string.privacy_title), getString(R.string.privacy_content));
        } else if (itemId == DrawerMenuConfig.ID_SPONSOR) {
            startActivity(new Intent(this, SponsorActivity.class));
        }
    }

    private void startInfoPage(String title, String content) {
        Intent intent = new Intent(this, InfoPageActivity.class);
        intent.putExtra(InfoPageActivity.EXTRA_TITLE, title);
        intent.putExtra(InfoPageActivity.EXTRA_CONTENT, content);
        startActivity(intent);
    }

    private void showDisclaimerIfNeeded() {
        SharedPreferences prefs = getSharedPreferences(PREF_DISCLAIMER_ACCEPTED, MODE_PRIVATE);
        if (prefs.getBoolean(PREF_DISCLAIMER_ACCEPTED, false)) {
            initEnvironment();
            return;
        }

        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle(getString(R.string.disclaimer_title))
                .setMessage(getString(R.string.disclaimer_message))
                .setCancelable(false)
                .setPositiveButton(getString(R.string.disclaimer_agree), (dialog, which) -> {
                    prefs.edit().putBoolean(PREF_DISCLAIMER_ACCEPTED, true).apply();
                    initEnvironment();
                })
                .setNegativeButton(getString(R.string.disclaimer_disagree), (dialog, which) -> finishAffinity())
                .show();
    }

    private void showConnectionTutorial() {
        String tutorial =
                "═══ VS Code 连接教程 ═══\n\n" +
                        "【方式一：USB 数据线连接】\n" +
                        "需要电脑安装 ADB 并配置环境变量：\n" +
                        "1. 将 adb.exe 所在目录添加到系统 Path\n" +
                        "   例如：C:\\adb\n" +
                        "2. 终端输入 adb version 验证成功\n\n" +
                        "连接步骤：\n" +
                        "1. 手机开启 USB 调试\n" +
                        "   （设置 → 开发者选项 → USB 调试）\n" +
                        "2. 数据线连接手机和电脑，点击允许\n" +
                        "3. App 中打开「电脑连接(ADB)」开关\n" +
                        "4. VS Code 点左下角「WuminPy 离线」\n" +
                        "   → 选择 USB 连接（自动转发端口）\n" +
                        "5. 投屏工具栏点击操作模式选 ADB\n\n\n" +
                        "【方式二：Wi-Fi 无线连接】\n" +
                        "无需 ADB，点击滑动走无障碍手势：\n" +
                        "1. 确保手机和电脑在同一 Wi-Fi\n" +
                        "2. 先开启「无障碍权限」\n" +
                        "3. App 中打开「无线连接(LAN)」\n" +
                        "   记下弹出的 IP 和端口\n" +
                        "4. VS Code 点左下角「WuminPy 离线」\n" +
                        "   → 选择 WIFI，输入 IP:端口\n" +
                        "5. 投屏工具栏操作模式选 无障碍\n\n\n" +
                        "【连接成功后】\n" +
                        "• 状态栏变蓝 = 已连接\n" +
                        "• 点击「手机投屏」查看实时画面\n" +
                        "• 点击「远程终端」打开手机 Shell\n" +
                        "• 代码保存自动同步到手机\n\n" +
                        "操作模式说明：\n" +
                        "• ADB 模式 → 通过 adb 命令点击滑动\n" +
                        "• 无障碍模式 → 通过无障碍服务操作";

        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("📖 连接教程")
                .setMessage(tutorial)
                .setPositiveButton("知道了", null)
                .show();
    }

    // ═══════════════════════════════════════════════════════
    // 悬浮窗
    // ═══════════════════════════════════════════════════════

    public void showFloat() {
        if (isBound && binder != null) {
            binder.showFloatingWindow();
            return;
        }
        pendingShowFloat = true;
        Intent intent = new Intent(this, FloatingWindowService.class);
        startService(intent);
        bindService(intent, floatConnection, Context.BIND_AUTO_CREATE);
    }

    public void hideFloat() {
        if (isBound && binder != null) binder.hideFloatingWindow();
    }

    // ═══════════════════════════════════════════════════════
    // 录屏
    // ═══════════════════════════════════════════════════════

    public void startScreenCapture() {
        if (mProjectionManager != null) {
            screenCaptureLauncher.launch(mProjectionManager.createScreenCaptureIntent());
        }
    }

    // ═══════════════════════════════════════════════════════
    // 屏幕常亮
    // ═══════════════════════════════════════════════════════

    public void setKeepScreenOn(boolean enable) {
        if (enable) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    // ═══════════════════════════════════════════════════════
    // 工具栏菜单
    // ═══════════════════════════════════════════════════════

    @Override
    public boolean onCreateOptionsMenu(android.view.Menu menu) {
        getMenuInflater().inflate(R.menu.toolbar_menu, menu);
        return true;
    }

    /**
     * 汉堡（DrawerArrowDrawable）由 NavigationUI 内部塞入，不吃 Toolbar 的 navigationIconTint，
     * 这里显式按主色重染；toggle 是延迟设置图标的，所以 post 两次兜住。
     */
    private void tintDrawerArrow() {
        android.util.TypedValue value = new android.util.TypedValue();
        if (!getTheme().resolveAttribute(androidx.appcompat.R.attr.colorPrimary, value, true)) return;
        final int color = value.resourceId != 0
                ? androidx.core.content.ContextCompat.getColor(this, value.resourceId)
                : value.data;
        com.google.android.material.appbar.MaterialToolbar toolbar = binding.appBarMain.toolbar;
        Runnable apply = () -> {
            android.graphics.drawable.Drawable nav = toolbar.getNavigationIcon();
            if (nav != null) {
                nav.setColorFilter(color, android.graphics.PorterDuff.Mode.SRC_IN);
            }
        };
        apply.run();
        toolbar.post(apply);
        toolbar.postDelayed(apply, 300);
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        int id = item.getItemId();
        if (id == android.R.id.home) {
            drawerLayout.openDrawer(GravityCompat.START);
            return true;
        }
        if (id == R.id.action_btn_1) {
            ServiceRegistry.INSTANCE.get(TerminalNavigation.class).startActivity(this);
            return true;
        }
        if (id == R.id.action_btn_2) {
            startActivity(new Intent(this, LogActivity.class));
            return true;
        }
        if (id == R.id.action_btn_3) {
            startActivity(new Intent(this, PythonDocsActivity.class));
            return true;
        }
        if (id == R.id.action_btn_4) {
            if (Settings.canDrawOverlays(this)) {
                ServiceRegistry.INSTANCE.get(AINavigation.class).startFloating(this);
            } else {
                XXPermissions.with(this)
                        .permissions(java.util.Arrays.asList(PermissionLists.getSystemAlertWindowPermission()))
                        .request((granted, denied) -> {
                        });
            }
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    public boolean onSupportNavigateUp() {
        NavController nav = Navigation.findNavController(this, R.id.nav_host_fragment_content_main);
        return NavigationUI.navigateUp(nav, (DrawerLayout) null) || super.onSupportNavigateUp();
    }

    // ═══════════════════════════════════════════════════════
    // 内部
    // ═══════════════════════════════════════════════════════

    private Fragment getCurrentFragment() {
        NavHostFragment nav = (NavHostFragment) getSupportFragmentManager()
                .findFragmentById(R.id.nav_host_fragment_content_main);
        if (nav != null) {
            List<Fragment> fragments = nav.getChildFragmentManager().getFragments();
            if (!fragments.isEmpty()) return fragments.get(0);
        }
        return null;
    }

    private void startHomeActivity() {
        Intent intent = new Intent(Intent.ACTION_MAIN);
        intent.addCategory(Intent.CATEGORY_HOME);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(intent);
    }

    private void initEnvironment() {
        new EnvironmentBootstrapper(this).ensure(new EnvironmentBootstrapper.Callback() {
            @Override
            public void onReady() {
                initPythonAndLsp();
            }

            @Override
            public void onIncomplete() {
                initPythonAndLsp();
            }
        });
    }

    private void initPythonAndLsp() {
        // 环境损坏时不要直接 crash：给用户一个重建入口
        try {
            PythonRunner.ensureInitialized(App.getInstance());
        } catch (Throwable t) {
            AppLog.e(TAG, "Python 运行环境初始化失败", t);
            showRuntimeRepairDialog(t);
            return;
        }
        pylspManager = new PylspServerManager(this);
        ServiceRegistry.INSTANCE.register(com.wumin.codeeditor.PylspServerManager.class, pylspManager);
        if (AppConfig.INSTANCE.getLspEnabled()) {
            pylspManager.start();
        }
        maybeCheckUpdateSilently();
    }

    /** 启动后静默问一次更新：有更高版本才弹，用户选"本版本不更新"后同版本不再打扰。 */
    private void maybeCheckUpdateSilently() {
        if (sStartupUpdateChecked || isFinishing()) {
            return;
        }
        sStartupUpdateChecked = true;
        new AppUpdateManager(this).checkForUpdatesSilently();
    }

    /** 内置 Python 环境加载失败时的兜底界面。 */
    private void showRuntimeRepairDialog(Throwable cause) {
        if (isFinishing() || isDestroyed()) return;
        new android.app.AlertDialog.Builder(this)
                .setTitle("运行环境初始化失败")
                .setMessage("内置 Python 环境没能加载：\n"
                        + (cause.getMessage() != null ? cause.getMessage() : cause.getClass().getSimpleName())
                        + "\n\n重建环境会重新解压内置资源，不会删除你的脚本和项目。")
                .setPositiveButton("重建运行环境", (d, w) -> rebuildRuntimeEnvironment())
                .setNegativeButton("退出", (d, w) -> finish())
                .setCancelable(false)
                .show();
    }

    private void rebuildRuntimeEnvironment() {
        try {
            EnvironmentBootstrapper.clearState(this);
            AppLog.i(TAG, "已清除环境标记，重新解压内置资源");
            recreate();
        } catch (Exception e) {
            AppLog.e(TAG, "重建环境失败", e);
            Toast.makeText(this, "重建失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

}
