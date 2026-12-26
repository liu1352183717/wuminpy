package com.wumin.wuminpy.update;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import java.util.Locale;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import com.wumin.logger.AppLog;
import com.wumin.wuminpy.R;

import android.app.Activity;
import android.app.ProgressDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.widget.Toast;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.FileProvider;

/**
 * Releases 更新器。
 *
 * 发布规则：
 * 1. 在 Gitee / GitHub Releases 创建新版本，tag 使用 v1.0.1 / 1.0.1 这类语义版本。
 * 2. Release assets 中上传一个 .apk 文件。
 * 3. APK 必须和当前应用包名一致，并使用同一签名，否则系统会拒绝覆盖安装。
 */
public final class AppUpdateManager {

    private static final String TAG = "AppUpdateManager";
    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 30_000;
    private static final int BUFFER_SIZE = 16 * 1024;
    /** 记录"这个版本先不更新"，同一个版本不再打扰，出现更高版本才再弹。 */
    private static final String PREFS_UPDATE = "app_update";
    private static final String KEY_SKIP_VERSION = "skip_version";
    /** 已经下载好、等用户在系统设置里授予「安装未知应用」后继续安装的包。 */
    private static final String KEY_PENDING_APK = "pending_apk";
    private static final AtomicLong DOWNLOAD_SEQUENCE = new AtomicLong();

    private final Activity activity;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Object checkLock = new Object();

    private ProgressDialog progressDialog;
    private AlertDialog activeDialog;
    private DownloadJob downloadJob;
    private volatile boolean destroyed;
    private boolean checking;
    /** 静默模式：不显示"正在检查"遮罩，没有更新时完全不打扰用户。 */
    private volatile boolean silent;

    /** 每次下载独立的取消令牌、线程与文件名；旧任务不能删除/覆盖新任务的产物。 */
    private static final class DownloadJob {
        final long id = DOWNLOAD_SEQUENCE.incrementAndGet();
        volatile boolean cancelled;
        volatile File tempFile;
        volatile File targetFile;
        volatile Future<?> task;
        volatile ExecutorService executor;

        void cancel() {
            cancelled = true;
            Future<?> running = task;
            if (running != null) running.cancel(true);
            ExecutorService pool = executor;
            if (pool != null) pool.shutdownNow();
        }
    }

    public AppUpdateManager(Activity activity) {
        this.activity = activity;
    }

    /** Activity 销毁时调用：停止下载、关闭弹窗，避免窗口泄漏与销毁后弹窗。 */
    public void onDestroy() {
        destroyed = true;
        DownloadJob job = downloadJob;
        downloadJob = null;
        if (job != null) job.cancel();
        dismissProgress();
        dismissAlert();
    }

    private boolean canShowUi() {
        return !destroyed && !activity.isFinishing() && !activity.isDestroyed();
    }

    /** 手动检查：显示进度遮罩，无论有没有更新都给结果。 */
    public void checkForUpdates() {
        check(false);
    }

    /** 启动时后台检查：有更高版本才弹窗，用户可记住"本版本不更新"。 */
    public void checkForUpdatesSilently() {
        check(true);
    }

    private void check(boolean silentCheck) {
        if (destroyed || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        boolean start = false;
        boolean promoted = false;
        synchronized (checkLock) {
            if (!checking) {
                checking = true;
                silent = silentCheck;
                start = true;
            } else if (!silentCheck && silent) {
                // A manual request upgrades the in-flight startup check instead
                // of being swallowed when the silent check finds no update.
                silent = false;
                promoted = true;
            }
        }
        if (promoted) {
            if (canShowUi()) showCheckingDialog();
            return;
        }
        if (!start) {
            if (!silentCheck && canShowUi()) {
                Toast.makeText(activity, "正在检查更新，请稍候", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        try {
            if (!silentCheck) showCheckingDialog();
            Thread thread = new Thread(() -> {
                try {
                    ReleaseInfo release = fetchLatestRelease();
                    mainHandler.post(() -> finishCheckSuccess(release));
                } catch (Throwable e) {
                    AppLog.w(TAG, "check update failed", e);
                    mainHandler.post(() -> finishCheckFailure(e));
                }
            }, "AppUpdate-check");
            thread.start();
        } catch (Throwable failure) {
            resetCheck();
            dismissProgress();
            throw failure;
        }
    }

    private void resetCheck() {
        synchronized (checkLock) {
            checking = false;
        }
    }

    private void finishCheckSuccess(ReleaseInfo release) {
        boolean wasSilent;
        synchronized (checkLock) {
            checking = false;
            wasSilent = silent;
        }
        // handleRelease expects the check's silent mode, not the manual flag.
        handleRelease(release, wasSilent);
    }

    private void finishCheckFailure(Throwable error) {
        boolean manual;
        synchronized (checkLock) {
            checking = false;
            manual = !silent;
        }
        dismissProgress();
        if (manual && canShowUi()) {
            showMessage("检查更新失败", friendlyError(error));
        }
    }

    private void showCheckingDialog() {
        dismissProgress();
        if (!canShowUi()) {
            return;
        }
        progressDialog = new ProgressDialog(activity);
        progressDialog.setTitle("检查更新");
        progressDialog.setMessage("正在连接更新源...");
        progressDialog.setIndeterminate(true);
        progressDialog.setCancelable(false);
        progressDialog.show();
    }

    private ReleaseInfo fetchLatestRelease() throws IOException, JSONException {
        UpdateSource[] sources = new UpdateSource[]{
                new UpdateSource(
                        "Gitee",
                        activity.getString(R.string.app_update_gitee_owner).trim(),
                        activity.getString(R.string.app_update_gitee_repo).trim(),
                        "https://gitee.com/api/v5/repos/%s/%s/releases/latest",
                        "https://gitee.com/%s/%s/releases/download/%s/%s",
                        "application/json"),
                new UpdateSource(
                        "GitHub",
                        activity.getString(R.string.app_update_github_owner).trim(),
                        activity.getString(R.string.app_update_github_repo).trim(),
                        "https://api.github.com/repos/%s/%s/releases/latest",
                        "https://github.com/%s/%s/releases/download/%s/%s",
                        "application/vnd.github+json")
        };

        StringBuilder errors = new StringBuilder();
        ReleaseInfo best = null;
        for (UpdateSource source : sources) {
            if (TextUtils.isEmpty(source.owner) || TextUtils.isEmpty(source.repo)) {
                continue;
            }
            try {
                ReleaseInfo candidate = fetchLatestRelease(source);
                // 两个源可能进度不一致（例如 Gitee 还没发新版），取版本号更大的那个
                if (best == null || compareVersions(candidate.tagName, best.tagName) > 0) {
                    best = candidate;
                }
            } catch (Exception e) {
                AppLog.w(TAG, "check update source failed: " + source.name, e);
                errors.append(source.name).append(": ").append(friendlyError(e)).append('\n');
            }
        }
        if (best != null) {
            return best;
        }

        throw new IOException("所有更新源都不可用：\n" + errors);
    }

    private ReleaseInfo fetchLatestRelease(UpdateSource source) throws IOException, JSONException {
        String apiUrl = String.format(Locale.US, source.latestApiUrl, source.owner, source.repo);

        HttpURLConnection connection = openConnection(apiUrl, source.acceptHeader);
        int code = -1;
        String body = "";
        try {
            code = connection.getResponseCode();
            body = readString(code >= 200 && code < 300
                    ? connection.getInputStream()
                    : connection.getErrorStream());
        } finally {
            connection.disconnect();
        }

        if (code < 200 || code >= 300) {
            throw new IOException(source.name + " 返回 " + code + ": " + body);
        }

        JSONObject root = new JSONObject(body);
        ReleaseInfo release = new ReleaseInfo();
        release.sourceName = source.name;
        release.tagName = root.optString("tag_name");
        release.name = root.optString("name", release.tagName);
        release.body = root.optString("body");
        release.htmlUrl = root.optString("html_url");

        JSONArray assets = root.optJSONArray("assets");
        if (assets != null) {
            for (int i = 0; i < assets.length(); i++) {
                JSONObject asset = assets.optJSONObject(i);
                if (asset == null) {
                    continue;
                }
                String name = asset.optString("name");
                String url = asset.optString("browser_download_url");
                if (TextUtils.isEmpty(url)) {
                    url = asset.optString("download_url");
                }
                if (TextUtils.isEmpty(url)) {
                    url = asset.optString("url");
                }
                if (!TextUtils.isEmpty(name)
                        && name.toLowerCase(Locale.US).endsWith(".apk")
                        && (!TextUtils.isEmpty(url) || !TextUtils.isEmpty(source.downloadUrlFormat))) {
                    release.assetName = name;
                    release.downloadUrl = !TextUtils.isEmpty(url)
                            ? url
                            : String.format(Locale.US, source.downloadUrlFormat,
                            source.owner, source.repo, release.tagName, name);
                    release.assetSize = asset.optLong("size", -1);
                    break;
                }
            }
        }

        if (TextUtils.isEmpty(release.tagName)) {
            throw new IOException("Release 缺少 tag_name");
        }
        if (TextUtils.isEmpty(release.downloadUrl)) {
            throw new IOException("最新 Release 没有上传 APK 附件");
        }
        return release;
    }

    private HttpURLConnection openConnection(String url) throws IOException {
        return openConnection(url, "application/json");
    }

    private HttpURLConnection openConnection(String url, String acceptHeader) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
        connection.setReadTimeout(READ_TIMEOUT_MS);
        connection.setRequestProperty("Accept", acceptHeader);
        connection.setRequestProperty("User-Agent", "WuminPy-Android");
        return connection;
    }

    private void handleRelease(ReleaseInfo release, boolean silentCheck) {
        dismissProgress();
        if (!canShowUi()) {
            return;
        }
        String currentVersion = getCurrentVersionName();
        String remoteVersion = cleanVersion(release.tagName);
        int compare = compareVersions(release.tagName, currentVersion);
        if (compare <= 0) {
            if (!silentCheck) {
                StringBuilder text = new StringBuilder();
                text.append("当前版本：").append(currentVersion);
                if (compare < 0) {
                    text.append("\n发布源上的最新版本是 ").append(remoteVersion)
                            .append("，比当前版本旧，请检查发布是否漏了版本号。");
                }
                showMessage("已是最新版本", text.toString());
            }
            return;
        }

        if (silentCheck && TextUtils.equals(remoteVersion, getSkippedVersion())) {
            AppLog.i(TAG, "skip update prompt for version " + remoteVersion);
            return;
        }

        StringBuilder message = new StringBuilder();
        message.append("当前版本：").append(currentVersion).append('\n');
        message.append("最新版本：").append(remoteVersion).append('\n');
        if (release.assetSize > 0) {
            message.append("安装包：").append(formatSize(release.assetSize)).append('\n');
        }
        if (!TextUtils.isEmpty(release.body)) {
            message.append("\n更新内容：\n")
                    .append(limitText(formatReleaseNotes(release.body), silentCheck ? 2000 : 1200));
        } else {
            message.append("\n更新内容：发布页未填写更新说明。");
        }

        AlertDialog.Builder builder = new AlertDialog.Builder(activity)
                .setTitle("发现新版本 " + remoteVersion)
                .setMessage(message.toString())
                .setPositiveButton("下载更新", (dialog, which) -> downloadApk(release));
        if (silentCheck) {
            builder.setNegativeButton("本版本不更新", (dialog, which) -> setSkippedVersion(remoteVersion));
        } else {
            builder.setNegativeButton("稍后", null);
        }
        if (!TextUtils.isEmpty(release.htmlUrl)) {
            builder.setNeutralButton("发布页", (dialog, which) -> openUrl(release.htmlUrl));
        }
        showAlert(builder);
    }

    /** Release 的 body 是 Markdown，弹窗里直接显示会看到 # ** 这类符号，先揉成纯文本。 */
    private static String formatReleaseNotes(String body) {
        if (TextUtils.isEmpty(body)) {
            return "";
        }
        String text = body.replace("\r\n", "\n");
        text = text.replaceAll("(?m)^\\s*#{1,6}\\s*", "");
        text = text.replaceAll("\\*\\*([^*]+)\\*\\*", "$1");
        text = text.replaceAll("__([^_]+)__", "$1");
        text = text.replaceAll("\\[([^\\]]+)]\\(([^)]+)\\)", "$1");
        text = text.replace("`", "");
        text = text.replaceAll("(?m)^\\s*[-*+]\\s+", "· ");
        text = text.replaceAll("\n{3,}", "\n\n");
        return text.trim();
    }

    private String getSkippedVersion() {
        SharedPreferences prefs = activity.getSharedPreferences(PREFS_UPDATE, Context.MODE_PRIVATE);
        return cleanVersion(prefs.getString(KEY_SKIP_VERSION, ""));
    }

    private void setSkippedVersion(String version) {
        SharedPreferences prefs = activity.getSharedPreferences(PREFS_UPDATE, Context.MODE_PRIVATE);
        prefs.edit().putString(KEY_SKIP_VERSION, version).apply();
    }

    private void downloadApk(ReleaseInfo release) {
        if (!canShowUi()) {
            return;
        }
        dismissProgress();
        dismissAlert();
        DownloadJob previous = downloadJob;
        if (previous != null) previous.cancel();
        final DownloadJob job = new DownloadJob();
        downloadJob = job;
        progressDialog = new ProgressDialog(activity);
        progressDialog.setTitle("下载更新");
        progressDialog.setMessage("准备下载...");
        progressDialog.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        progressDialog.setIndeterminate(false);
        progressDialog.setMax(100);
        progressDialog.setCancelable(false);
        progressDialog.setButton(ProgressDialog.BUTTON_NEGATIVE, "取消", (dialog, which) -> {
            job.cancel();
            if (downloadJob == job) downloadJob = null;
            dismissProgress();
        });
        progressDialog.show();

        final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
            Thread thread = new Thread(r, "AppUpdate-download");
            thread.setDaemon(true);
            return thread;
        });
        job.executor = executor;
        try {
            job.task = executor.submit(() -> {
                File apkFile = null;
                try {
                    apkFile = downloadReleaseAsset(release, job);
                    final File finalApk = apkFile;
                    mainHandler.post(() -> finishDownloadSuccess(job, finalApk, release));
                } catch (Throwable e) {
                    AppLog.w(TAG, "download update failed", e);
                    deleteQuietly(apkFile);
                    deleteQuietly(job.tempFile);
                    deleteQuietly(job.targetFile);
                    mainHandler.post(() -> finishDownloadFailure(job, e));
                } finally {
                    executor.shutdown();
                }
            });
        } catch (Throwable failure) {
            executor.shutdownNow();
            if (downloadJob == job) downloadJob = null;
            dismissProgress();
            throw failure;
        }
    }

    private void finishDownloadSuccess(DownloadJob job, File apkFile, ReleaseInfo release) {
        if (downloadJob != job) {
            // A newer download (or onDestroy) already took ownership.
            deleteQuietly(apkFile);
            return;
        }
        downloadJob = null;
        dismissProgress();
        if (job.cancelled || destroyed) {
            deleteQuietly(apkFile);
            return;
        }
        if (canShowUi()) verifyAndInstall(apkFile, release);
    }

    private void finishDownloadFailure(DownloadJob job, Throwable error) {
        if (downloadJob != job) return;
        downloadJob = null;
        if (job.cancelled || destroyed) return;
        dismissProgress();
        if (canShowUi()) showMessage("下载失败", friendlyError(error));
    }

    private File downloadReleaseAsset(ReleaseInfo release, DownloadJob job) throws IOException {
        File dir = new File(activity.getCacheDir(), "apk");
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("无法创建下载目录");
        }

        // Unique names mean a cancelled job still blocked in socket read can
        // only ever clean up its own files, never the replacement download.
        String fileName = safeFileName("wuminpy-" + cleanVersion(release.tagName) + "-" + job.id + ".apk");
        File tempFile = new File(dir, fileName + ".download");
        File targetFile = new File(dir, fileName);
        job.tempFile = tempFile;
        job.targetFile = targetFile;
        deleteQuietly(tempFile);

        HttpURLConnection connection = openConnection(release.downloadUrl);
        try {
            if (job.cancelled) throw new IOException("下载已取消");
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) {
                String body = readString(connection.getErrorStream());
                throw new IOException("下载地址返回 " + code + ": " + body);
            }
            if (job.cancelled) throw new IOException("下载已取消");

            long total = connection.getContentLengthLong();
            if (total <= 0) {
                total = release.assetSize;
            }

            long downloaded = 0;
            try (InputStream input = new BufferedInputStream(connection.getInputStream());
                 FileOutputStream output = new FileOutputStream(tempFile)) {
                byte[] buffer = new byte[BUFFER_SIZE];
                int lastPercent = -1;
                long lastPostMs = 0;
                int read;
                while ((read = input.read(buffer)) != -1) {
                    if (job.cancelled || destroyed || Thread.currentThread().isInterrupted()) {
                        throw new IOException("下载已取消");
                    }
                    output.write(buffer, 0, read);
                    downloaded += read;
                    // 进度只按 1% 或 250ms 节流，避免大包下载时每 16KB 刷一次主线程
                    if (total > 0) {
                        int percent = (int) Math.min(100, downloaded * 100 / total);
                        if (percent != lastPercent) {
                            lastPercent = percent;
                            postProgress(job, downloaded, total);
                        }
                    } else {
                        long now = SystemClock.uptimeMillis();
                        if (now - lastPostMs >= 250) {
                            lastPostMs = now;
                            postProgress(job, downloaded, total);
                        }
                    }
                }
            }

            if (job.cancelled || destroyed) {
                throw new IOException("下载已取消");
            }
            if (total > 0 && downloaded != total) {
                throw new IOException("下载不完整：" + formatSize(downloaded) + " / " + formatSize(total));
            }
        } catch (IOException | RuntimeException e) {
            // 取消或失败时清理半成品，避免缓存目录残留 .download 文件
            deleteQuietly(tempFile);
            throw e;
        } finally {
            connection.disconnect();
        }

        if (targetFile.exists() && !targetFile.delete()) {
            throw new IOException("无法覆盖旧安装包");
        }
        if (!tempFile.renameTo(targetFile)) {
            copyFile(tempFile, targetFile);
            if (!tempFile.delete()) {
                AppLog.w(TAG, "delete temp apk failed: " + tempFile);
            }
        }
        return targetFile;
    }

    private void postProgress(DownloadJob job, long downloaded, long total) {
        mainHandler.post(() -> {
            if (downloadJob != job || job.cancelled || progressDialog == null || !canShowUi()) {
                return;
            }
            if (total > 0) {
                int progress = (int) Math.min(100, downloaded * 100 / total);
                progressDialog.setIndeterminate(false);
                progressDialog.setProgress(progress);
                progressDialog.setMessage(formatSize(downloaded) + " / " + formatSize(total));
            } else {
                progressDialog.setIndeterminate(true);
                progressDialog.setMessage("已下载 " + formatSize(downloaded));
            }
        });
    }

    private void verifyAndInstall(File apkFile, ReleaseInfo release) {
        if (!canShowUi()) {
            return;
        }
        PackageInfo info = activity.getPackageManager()
                .getPackageArchiveInfo(apkFile.getAbsolutePath(), 0);
        if (info == null) {
            deleteQuietly(apkFile);
            showMessage("安装包无效", "系统无法解析下载的 APK。");
            return;
        }
        if (!activity.getPackageName().equals(info.packageName)) {
            deleteQuietly(apkFile);
            showMessage("安装包不匹配",
                    "下载的 APK 包名是 " + info.packageName
                            + "\n当前应用包名是 " + activity.getPackageName());
            return;
        }

        showAlert(new AlertDialog.Builder(activity)
                .setTitle("下载完成")
                .setMessage("版本 " + cleanVersion(release.tagName) + " 已下载完成，是否立即安装？")
                .setNegativeButton("稍后", null)
                .setPositiveButton("安装", (dialog, which) -> installApk(apkFile)));
    }

    private void installApk(File apkFile) {
        if (!canShowUi()) {
            return;
        }
        if (!activity.getPackageManager().canRequestPackageInstalls()) {
            // 记下已下载的包：用户去设置授权、回到 App 后由 resumePendingInstall() 续上安装
            markPendingInstall(apkFile);
            showAlert(new AlertDialog.Builder(activity)
                    .setTitle("需要「安装未知应用」权限")
                    .setMessage("系统不允许本应用安装其他应用。\n"
                            + "打开设置，允许本应用安装应用后返回，会继续安装这个已下载好的版本。")
                    .setNegativeButton("稍后", null)
                    .setPositiveButton("去授权", (dialog, which) -> openUnknownSourcesSettings()));
            return;
        }

        startInstaller(apkFile);
    }

    private void openUnknownSourcesSettings() {
        if (!canShowUi()) {
            return;
        }
        try {
            Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + activity.getPackageName()));
            activity.startActivity(intent);
        } catch (Exception e) {
            AppLog.w(TAG, "open unknown sources settings failed", e);
            showMessage("无法打开设置", friendlyError(e));
        }
    }

    private void startInstaller(File apkFile) {
        if (!canShowUi()) {
            return;
        }
        clearPendingInstall();
        try {
            Uri uri = FileProvider.getUriForFile(activity,
                    activity.getPackageName() + ".fileprovider", apkFile);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(intent);
        } catch (ActivityNotFoundException e) {
            showMessage("无法安装", "系统没有可用的 APK 安装器。");
        } catch (Exception e) {
            AppLog.w(TAG, "install apk failed", e);
            showMessage("无法安装", friendlyError(e));
        }
    }

    private SharedPreferences updatePrefs() {
        return activity.getSharedPreferences(PREFS_UPDATE, Context.MODE_PRIVATE);
    }

    private void markPendingInstall(File apkFile) {
        updatePrefs().edit()
                .putString(KEY_PENDING_APK, apkFile.getAbsolutePath())
                .apply();
    }

    private void clearPendingInstall() {
        updatePrefs().edit()
                .remove(KEY_PENDING_APK)
                .apply();
    }

    /** 从设置页返回后调用：权限已给就把刚才那个包接着装上。 */
    public void resumePendingInstall() {
        if (!canShowUi()) {
            return;
        }
        String path = updatePrefs().getString(KEY_PENDING_APK, "");
        if (TextUtils.isEmpty(path)) {
            return;
        }
        File apkFile = new File(path);
        if (!apkFile.isFile()) {
            clearPendingInstall();
            return;
        }
        if (!activity.getPackageManager().canRequestPackageInstalls()) {
            return;
        }
        clearPendingInstall();
        installPendingApk(apkFile);
    }

    private void installPendingApk(File apkFile) {
        if (!canShowUi()) {
            return;
        }
        showAlert(new AlertDialog.Builder(activity)
                .setTitle("安装更新")
                .setMessage("安装包已经下载好了，现在安装吗？")
                .setNegativeButton("稍后", (dialog, which) -> clearPendingInstall())
                .setPositiveButton("安装", (dialog, which) -> {
                    if (!activity.getPackageManager().canRequestPackageInstalls()) {
                        openUnknownSourcesSettings();
                        return;
                    }
                    startInstaller(apkFile);
                }));
    }

    private String getCurrentVersionName() {
        try {
            PackageInfo info = activity.getPackageManager()
                    .getPackageInfo(activity.getPackageName(), 0);
            return TextUtils.isEmpty(info.versionName) ? "0" : info.versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "0";
        }
    }

    private static int compareVersions(String remote, String current) {
        String[] left = cleanVersion(remote).split("[^0-9]+");
        String[] right = cleanVersion(current).split("[^0-9]+");
        int max = Math.max(left.length, right.length);
        for (int i = 0; i < max; i++) {
            int a = i < left.length ? parseInt(left[i]) : 0;
            int b = i < right.length ? parseInt(right[i]) : 0;
            if (a != b) {
                return a > b ? 1 : -1;
            }
        }
        return 0;
    }

    private static int parseInt(String value) {
        if (TextUtils.isEmpty(value)) {
            return 0;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String cleanVersion(String version) {
        if (version == null) {
            return "0";
        }
        String clean = version.trim();
        while (clean.startsWith("v") || clean.startsWith("V")) {
            clean = clean.substring(1);
        }
        return TextUtils.isEmpty(clean) ? "0" : clean;
    }

    private static String formatSize(long bytes) {
        if (bytes < 0) {
            return "未知大小";
        }
        if (bytes < 1024) {
            return bytes + " B";
        }
        double kb = bytes / 1024.0;
        if (kb < 1024) {
            return String.format(Locale.US, "%.1f KB", kb);
        }
        double mb = kb / 1024.0;
        return String.format(Locale.US, "%.1f MB", mb);
    }

    private static String limitText(String text, int maxLength) {
        if (text == null || text.length() <= maxLength) {
            return text;
        }
        return text.substring(0, maxLength) + "\n...";
    }

    private static String safeFileName(String fileName) {
        return fileName.replaceAll("[\\\\/:*?\"<>|\\s]+", "_");
    }

    private static String readString(InputStream inputStream) throws IOException {
        if (inputStream == null) {
            return "";
        }
        StringBuilder builder = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(inputStream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                builder.append(line).append('\n');
            }
        }
        return builder.toString().trim();
    }

    private static void copyFile(File source, File target) throws IOException {
        try (FileInputStream input = new FileInputStream(source);
             FileOutputStream output = new FileOutputStream(target)) {
            byte[] buffer = new byte[BUFFER_SIZE];
            int read;
            while ((read = input.read(buffer)) != -1) {
                output.write(buffer, 0, read);
            }
        }
    }

    private void openUrl(String url) {
        if (!canShowUi()) {
            return;
        }
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(activity, "无法打开链接", Toast.LENGTH_SHORT).show();
        }
    }

    private void showMessage(String title, String message) {
        if (!canShowUi()) {
            return;
        }
        showAlert(new AlertDialog.Builder(activity)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("确定", null));
    }

    /** Track every AlertDialog so Activity destruction cannot leak its window. */
    private void showAlert(AlertDialog.Builder builder) {
        if (!canShowUi()) return;
        dismissAlert();
        AlertDialog dialog = builder.create();
        activeDialog = dialog;
        dialog.setOnDismissListener(d -> {
            if (activeDialog == dialog) activeDialog = null;
        });
        dialog.show();
    }

    private void dismissAlert() {
        AlertDialog dialog = activeDialog;
        activeDialog = null;
        if (dialog == null) return;
        try {
            if (dialog.isShowing()) dialog.dismiss();
        } catch (Exception e) {
            AppLog.w(TAG, "dismiss update dialog failed", e);
        }
    }

    private void dismissProgress() {
        ProgressDialog dialog = progressDialog;
        progressDialog = null;
        if (dialog == null) {
            return;
        }
        try {
            if (dialog.isShowing()) {
                dialog.dismiss();
            }
        } catch (Exception e) {
            AppLog.w(TAG, "dismiss progress dialog failed", e);
        }
    }

    private static void deleteQuietly(File file) {
        if (file != null && file.exists() && !file.delete()) {
            AppLog.w(TAG, "delete file failed: " + file);
        }
    }

    private static String friendlyError(Throwable e) {
        String message = e.getMessage();
        if (TextUtils.isEmpty(message)) {
            return "未知错误：" + e.getClass().getSimpleName();
        }
        return message;
    }

    private static final class ReleaseInfo {
        String tagName;
        String sourceName;
        String name;
        String body;
        String htmlUrl;
        String assetName;
        String downloadUrl;
        long assetSize;
    }

    private static final class UpdateSource {
        final String name;
        final String owner;
        final String repo;
        final String latestApiUrl;
        final String downloadUrlFormat;
        final String acceptHeader;

        UpdateSource(String name, String owner, String repo, String latestApiUrl,
                     String downloadUrlFormat, String acceptHeader) {
            this.name = name;
            this.owner = owner;
            this.repo = repo;
            this.latestApiUrl = latestApiUrl;
            this.downloadUrlFormat = downloadUrlFormat;
            this.acceptHeader = acceptHeader;
        }
    }
}
