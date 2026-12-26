package com.wumin.wuminpy.apkbuilder;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Handler;
import com.wumin.logger.AppLog;
import android.widget.Toast;

import androidx.core.content.FileProvider;
import androidx.core.content.ContextCompat;

import java.io.File;
import java.io.FileInputStream;
import java.io.OutputStream;

/**
 * APK 安装助手：把"构建完成后安装"的逻辑从 Activity 里拆出来。
 *
 * 优先走 PackageInstaller 会话安装，失败时回退到 FileProvider + 系统安装器。
 */
public final class ApkInstaller {

    /** 把安装进度写回构建日志。 */
    public interface LogSink {
        void log(String text);
    }

    private static final String TAG = "ApkInstaller";
    private static final String ACTION_INSTALL_RESULT = "com.wumin.wuminpy.INSTALL_RESULT";
    /** 每次安装会话的随机令牌：只有当前 PendingIntent 的回调才带它。 */
    private static final String EXTRA_INSTALL_TOKEN = "com.wumin.wuminpy.INSTALL_TOKEN";

    private final Activity activity;
    private final Handler mainHandler;
    private final LogSink logSink;
    private BroadcastReceiver receiver;
    private volatile String installToken;

    public ApkInstaller(Activity activity, Handler mainHandler, LogSink logSink) {
        this.activity = activity;
        this.mainHandler = mainHandler;
        this.logSink = logSink;
    }

    /** 注册安装结果广播，Activity onCreate 里调用。 */
    public void register() {
        receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String expected = installToken;
                String token = intent.getStringExtra(EXTRA_INSTALL_TOKEN);
                if (expected == null || token == null || !expected.equals(token)) {
                    AppLog.w(TAG, "忽略未匹配当前安装会话的广播", null);
                    return;
                }
                int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1);
                if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    Intent confirmIntent = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                    if (confirmIntent != null && isTrustedInstallerConfirm(confirmIntent)) {
                        confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        activity.startActivity(confirmIntent);
                    } else {
                        AppLog.w(TAG, "忽略不在系统安装器范围内的确认 Intent", null);
                    }
                } else if (status == PackageInstaller.STATUS_SUCCESS) {
                    installToken = null;
                    mainHandler.post(() -> logSink.log("安装成功\n"));
                } else {
                    installToken = null;
                    final String msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                    mainHandler.post(() -> logSink.log("安装失败: " + msg + "\n"));
                }
            }
        };
        IntentFilter filter = new IntentFilter(ACTION_INSTALL_RESULT);
        // API < 33 也使用 NOT_EXPORTED，避免其它 App 伪造安装结果广播。
        ContextCompat.registerReceiver(activity, receiver, filter,
                ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    /** 只允许启动系统 App 的确认界面（各厂商安装器包名不同，不硬编码包名）。 */
    private boolean isTrustedInstallerConfirm(Intent confirmIntent) {
        try {
            ResolveInfo ri = activity.getPackageManager().resolveActivity(confirmIntent, 0);
            if (ri == null || ri.activityInfo == null) return false;
            String pkg = ri.activityInfo.packageName;
            if (pkg == null || pkg.equals(activity.getPackageName())) return false;
            ApplicationInfo ai = activity.getPackageManager().getApplicationInfo(pkg, 0);
            return (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Activity onDestroy 里调用。 */
    public void unregister() {
        if (receiver == null) return;
        installToken = null;
        try {
            activity.unregisterReceiver(receiver);
        } catch (Exception ignored) {
        }
        receiver = null;
    }

    /** 安装指定的 APK 文件。 */
    public void install(File apk) {
        if (apk == null || !apk.exists()) {
            Toast.makeText(activity, "未找到 APK 文件", Toast.LENGTH_SHORT).show();
            return;
        }

        PackageInfo pi = activity.getPackageManager()
                .getPackageArchiveInfo(apk.getAbsolutePath(), 0);
        if (pi == null) {
            Toast.makeText(activity, "APK 解析失败", Toast.LENGTH_LONG).show();
            logSink.log("系统无法解析 APK\n");
            return;
        }

        if (!activity.getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(activity, "请先允许安装未知来源应用", Toast.LENGTH_SHORT).show();
            activity.startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + activity.getPackageName())));
            return;
        }

        final String token = java.util.UUID.randomUUID().toString();
        installToken = token;
        new Thread(() -> {
            try {
                PackageInstaller installer = activity.getPackageManager().getPackageInstaller();
                PackageInstaller.SessionParams params =
                        new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);

                int sessionId = installer.createSession(params);
                PackageInstaller.Session session = installer.openSession(sessionId);

                try (OutputStream out = session.openWrite("package", 0, apk.length());
                     FileInputStream in = new FileInputStream(apk)) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                    session.fsync(out);
                }

                Intent broadcast = new Intent(ACTION_INSTALL_RESULT);
                broadcast.setPackage(activity.getPackageName());
                broadcast.putExtra(EXTRA_INSTALL_TOKEN, token);
                PendingIntent statusReceiver = PendingIntent.getBroadcast(
                        activity, sessionId, broadcast,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);

                session.commit(statusReceiver.getIntentSender());
                session.close();
            } catch (Exception e) {
                AppLog.w(TAG, "Session install failed, fallback", e);
                installToken = null;
                mainHandler.post(() -> fallback(apk));
            }
        }).start();
    }

    /** PackageInstaller 失败时的兜底：交给系统安装器。 */
    private void fallback(File apk) {
        installToken = null;
        try {
            Uri uri = FileProvider.getUriForFile(activity,
                    activity.getPackageName() + ".fileprovider", apk);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(intent);
        } catch (Exception e) {
            logSink.log("备用安装方式失败: " + e.getMessage() + "\n");
            mainHandler.post(() ->
                    Toast.makeText(activity, "安装失败", Toast.LENGTH_SHORT).show());
        }
    }
}
