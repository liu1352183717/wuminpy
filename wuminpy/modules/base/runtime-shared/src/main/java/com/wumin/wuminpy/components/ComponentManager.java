package com.wumin.wuminpy.components;

import android.content.Context;
import android.content.SharedPreferences;

import com.wumin.core.NotificationFacade;
import com.wumin.host.core.util.NativeExec;
import com.wumin.logger.AppLog;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.Locale;

/**
 * 组件管理器：App 只带最小运行时，NDK、模型等重的组件按需联网下载。
 *
 * 清单来源（按优先级合并）：apk 内置 assets/components.json、远程清单 URL、
 * 本地覆盖文件 files/home/.wumin/components.json。
 */
public final class ComponentManager {

    private static final String TAG = "Components";
    private static final String PREFS = "components";
    private static final String CHANNEL_ID = "components";
    private static final int NOTIFY_ID = 8801;
    private static final String PREF_REMOTE = "remote_manifest";

    public static final class Component {
        public String id = "";
        public String name = "";
        public String version = "";
        public String url = "";
        public String sha256 = "";
        public String archive = "";
        public String installTo = "";
        public String verifyPath = "";
        public String description = "";
        public long size = 0;
        /** 共享安装目录时，删除只清理这些相对路径；为空表示整个目录归组件所有。 */
        public java.util.List<String> files = new java.util.ArrayList<>();
        /** 解压后需要 chmod +x 的相对路径。 */
        public java.util.List<String> exec = new java.util.ArrayList<>();

        public static Component from(JSONObject o) {
            Component c = new Component();
            c.id = o.optString("id");
            c.name = o.optString("name", c.id);
            c.version = o.optString("version");
            c.url = o.optString("url");
            c.sha256 = o.optString("sha256");
            c.archive = o.optString("archive");
            c.installTo = o.optString("install_to", "home/components/" + c.id);
            c.verifyPath = o.optString("verify_path");
            c.description = o.optString("description");
            c.size = o.optLong("size", 0);
            JSONArray exec = o.optJSONArray("exec");
            if (exec != null) {
                for (int i = 0; i < exec.length(); i++) {
                    String f = exec.optString(i);
                    if (f != null && !f.isEmpty()) c.exec.add(f);
                }
            }
            JSONArray files = o.optJSONArray("files");
            if (files != null) {
                for (int i = 0; i < files.length(); i++) {
                    String f = files.optString(i);
                    if (f != null && !f.isEmpty()) c.files.add(f);
                }
            }
            return c;
        }
    }

    /** 进度回调，全部在调用线程上触发（请在后台线程调用 install）。 */
    public interface Listener {
        void onProgress(String stage, long done, long total);

        void onDone(String message);

        void onError(String message);
    }

    private ComponentManager() {
    }

    // ================= 清单 =================

    public static List<Component> load(Context context) {
        List<Component> result = new ArrayList<>();
        java.util.LinkedHashMap<String, Component> index = new java.util.LinkedHashMap<>();

        merge(index, readAsset(context, "components.json"));
        String remote = getRemoteManifest(context);
        if (remote != null && !remote.isEmpty()) {
            try {
                merge(index, new JSONObject(httpGetString(remote)));
            } catch (Exception e) {
                AppLog.w(TAG, "远程清单加载失败: " + e.getMessage());
            }
        }
        File local = new File(context.getFilesDir(), "home/.wumin/components.json");
        if (local.isFile()) {
            try {
                merge(index, new JSONObject(readFile(local)));
            } catch (Exception e) {
                AppLog.w(TAG, "本地清单解析失败: " + e.getMessage());
            }
        }
        result.addAll(index.values());
        return result;
    }

    public static Component find(Context context, String id) {
        for (Component c : load(context)) {
            if (c.id.equals(id)) return c;
        }
        return null;
    }

    private static void merge(java.util.LinkedHashMap<String, Component> index, JSONObject manifest) {
        if (manifest == null) return;
        JSONArray list = manifest.optJSONArray("components");
        if (list == null) return;
        for (int i = 0; i < list.length(); i++) {
            JSONObject o = list.optJSONObject(i);
            if (o == null) continue;
            Component c = Component.from(o);
            if (!c.id.isEmpty()) index.put(c.id, c);
        }
    }

    public static String getRemoteManifest(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(PREF_REMOTE, "");
    }

    public static void setRemoteManifest(Context context, String url) {
        SharedPreferences.Editor editor = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        if (url == null || url.isEmpty()) {
            editor.remove(PREF_REMOTE);
        } else {
            editor.putString(PREF_REMOTE, url);
        }
        editor.apply();
    }

    // ================= 安装 / 删除 =================

    public static File installDir(Context context, Component c) {
        if (c.installTo.startsWith("/")) return new File(c.installTo);
        return new File(context.getFilesDir(), c.installTo);
    }

    public static boolean isInstalled(Context context, Component c) {
        File dir = installDir(context, c);
        if (c.verifyPath != null && !c.verifyPath.isEmpty()) {
            return new File(dir, c.verifyPath).exists();
        }
        File[] children = dir.listFiles();
        return children != null && children.length > 0;
    }

    public static void install(Context context, Component c, Listener listener) {
        final Listener target = listener;
        final int[] lastPercent = new int[]{-10};
        final long[] lastTick = new long[]{0};
        Listener notifying = new Listener() {
            @Override
            public void onProgress(String stage, long done, long total) {
                int percent = total > 0 ? (int) (done * 100 / total) : 0;
                long now = System.currentTimeMillis();
                if (Math.abs(percent - lastPercent[0]) >= 5 || now - lastTick[0] > 1000) {
                    lastPercent[0] = percent;
                    lastTick[0] = now;
                    notifyProgress(context, c.name, stage, percent, true);
                }
                target.onProgress(stage, done, total);
            }

            @Override
            public void onDone(String message) {
                notifyDone(context, c.name, message, true);
                target.onDone(message);
            }

            @Override
            public void onError(String message) {
                notifyDone(context, c.name, "安装失败: " + message, false);
                target.onError(message);
            }
        };
        installInternal(context, c, notifying);
    }

    /** 下载/安装过程通知：离开组件页也能看到进度。 */
    private static void notifyProgress(Context context, String name, String stage, int percent,
                                       boolean ongoing) {
        try {
            android.app.NotificationManager manager =
                    (android.app.NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager == null) return;
            NotificationFacade.createChannel(context, CHANNEL_ID, "组件下载",
                    android.app.NotificationManager.IMPORTANCE_LOW);
            android.app.Notification.Builder builder = NotificationFacade.builder(context, CHANNEL_ID);
            builder.setSmallIcon(android.R.drawable.stat_sys_download)
                    .setContentTitle("组件: " + name)
                    .setContentText(stage + (percent > 0 ? " " + percent + "%" : ""))
                    .setProgress(100, Math.max(0, Math.min(100, percent)), percent <= 0)
                    .setOngoing(ongoing)
                    .setOnlyAlertOnce(true);
            manager.notify(NOTIFY_ID, builder.build());
        } catch (Exception ignored) {
        }
    }

    private static void notifyDone(Context context, String name, String message, boolean success) {
        try {
            android.app.NotificationManager manager =
                    (android.app.NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager == null) return;
            android.app.Notification.Builder builder = NotificationFacade.builder(context, CHANNEL_ID);
            builder.setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("组件: " + name)
                    .setContentText(message)
                    .setAutoCancel(true);
            manager.notify(NOTIFY_ID + 1, builder.build());
            manager.cancel(NOTIFY_ID);
        } catch (Exception ignored) {
        }
    }

    private static void installInternal(Context context, Component c, Listener listener) {
        File archive = null;
        try {
            listener.onProgress("下载", 0, c.size);
            archive = download(context, c, listener);

            listener.onProgress("校验", 0, 0);
            verifySize(c, archive);
            verifySha256(c, archive);

            listener.onProgress("校验归档", 0, 0);
            validateArchive(context, archive);

            File target = installDir(context, c);
            if (!target.exists() && !target.mkdirs()) {
                throw new java.io.IOException("无法创建目录: " + target);
            }
            listener.onProgress("解压", 0, 0);
            extract(context, c, archive, target);

            for (String rel : c.exec) {
                File exe = new File(target, rel);
                if (exe.isFile() && !exe.setExecutable(true, false)) {
                    AppLog.w(TAG, "设置可执行位失败: " + exe);
                }
            }
            if (c.verifyPath != null && !c.verifyPath.isEmpty()
                    && !new File(target, c.verifyPath).exists()) {
                throw new java.io.IOException("安装校验失败，缺少 " + c.verifyPath);
            }
            listener.onDone("已安装到 " + target.getAbsolutePath());
        } catch (Exception e) {
            AppLog.e(TAG, "安装失败", e);
            listener.onError(String.valueOf(e.getMessage()));
        }
    }

    public static void remove(Context context, Component c) {
        File dir = installDir(context, c);
        // 共享目录（例如 files/usr）绝不能整目录删除，否则会毁掉整个运行环境
        boolean shared = isSharedDir(context, dir);
        if (shared) {
            if (c.files.isEmpty()) {
                throw new IllegalStateException("该组件安装在共享目录，无法整体删除");
            }
            for (String rel : c.files) {
                deleteRecursively(new File(dir, rel));
            }
            return;
        }
        deleteRecursively(dir);
    }

    /** 判断目录是否为 App 运行环境的一部分（不允许整体删除）。 */
    public static boolean isSharedDir(Context context, File dir) {
        try {
            String path = dir.getCanonicalPath();
            String filesDir = context.getFilesDir().getCanonicalPath();
            for (String shared : new String[]{"usr", "home", "cache", ""}) {
                if (path.equals(shared.isEmpty() ? filesDir : new File(filesDir, shared).getCanonicalPath())) {
                    return true;
                }
            }
            if (path.equals(filesDir)) return true;
            // 任何位于 files/usr 或 files/home 之下的目录也按共享处理，只删清单条目
            if (path.startsWith(new File(filesDir, "usr").getCanonicalPath())) return true;
            return false;
        } catch (Exception e) {
            return true;
        }
    }

    /** 删除操作是否安全（供界面判断是否显示删除按钮）。 */
    public static boolean canRemove(Context context, Component c) {
        File dir = installDir(context, c);
        return !isSharedDir(context, dir) || !c.files.isEmpty();
    }

    // ================= 下载 =================

    private static File download(Context context, Component c, Listener listener) throws Exception {
        File cacheDir = new File(context.getCacheDir(), "components");
        if (!cacheDir.exists() && !cacheDir.mkdirs()) {
            throw new java.io.IOException("无法创建缓存目录");
        }
        String name = c.url.substring(c.url.lastIndexOf('/') + 1);
        if (name.contains("?")) name = name.substring(0, name.indexOf('?'));
        File dest = new File(cacheDir, name);

        if (dest.length() > 0 && c.size > 0 && dest.length() == c.size) {
            listener.onProgress("下载", dest.length(), c.size);
            return dest;
        }

        Exception last = null;
        for (String url : candidates(c.url)) {
            HttpURLConnection conn = null;
            try {
                listener.onProgress("下载", 0, c.size);
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(30000);
                conn.setRequestProperty("User-Agent", "wuminpy-components");
                conn.setInstanceFollowRedirects(true);
                conn.connect();

                int code = conn.getResponseCode();
                if (code != 200) throw new java.io.IOException("HTTP " + code);

                long total = conn.getContentLengthLong();
                if (total <= 0) total = c.size;

                try (InputStream in = new BufferedInputStream(conn.getInputStream());
                     OutputStream out = new BufferedOutputStream(new FileOutputStream(dest))) {
                    byte[] buf = new byte[256 * 1024];
                    long done = 0;
                    long lastTick = 0;
                    int read;
                    while ((read = in.read(buf)) > 0) {
                        out.write(buf, 0, read);
                        done += read;
                        long now = System.currentTimeMillis();
                        if (now - lastTick > 300) {
                            lastTick = now;
                            listener.onProgress("下载", done, total);
                        }
                    }
                    listener.onProgress("下载", done, total);
                }
                return dest;
            } catch (Exception e) {
                last = e;
                AppLog.w(TAG, "下载失败(" + url + "): " + e.getMessage());
                if (dest.exists() && !dest.delete()) AppLog.w(TAG, "临时文件删除失败");
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        throw new java.io.IOException("下载失败: " + (last == null ? "unknown" : last.getMessage()));
    }

    /** GitHub 直连慢时先走镜像。 */
    private static List<String> candidates(String url) {
        List<String> list = new ArrayList<>();
        list.add(url);
        if (url.startsWith("https://github.com/")) {
            list.add("https://ghfast.top/" + url);
            list.add("https://ghproxy.net/" + url);
        }
        return list;
    }

    // ================= 校验 / 解压 =================

    private static void verifySize(Component c, File archive) throws Exception {
        if (c.size > 0 && archive.length() != c.size) {
            throw new java.io.IOException("文件大小不符: " + archive.length() + " != " + c.size);
        }
    }

    private static void verifySha256(Component c, File archive) throws Exception {
        if (c.sha256 == null || c.sha256.isEmpty()) {
            throw new java.io.IOException("清单缺少 sha256，拒绝安装（安全策略）");
        }
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(archive)) {
            byte[] buf = new byte[1 << 20];
            int read;
            while ((read = in.read(buf)) > 0) digest.update(buf, 0, read);
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : digest.digest()) sb.append(String.format("%02x", b));
        String actual = sb.toString();
        if (!actual.equalsIgnoreCase(c.sha256)) {
            throw new java.io.IOException("sha256 校验失败");
        }
    }

    /** 解压前检查归档内路径，拒绝绝对路径与 ../ 穿越。 */
    private static void validateArchive(Context context, File archive) throws Exception {
        String name = archive.getName().toLowerCase(Locale.ROOT);
        if (name.endsWith(".zip")) return; // zip 分支在写入时逐条校验
        File tar = new File(context.getFilesDir(), "usr/bin/tar");
        if (!tar.isFile()) return;
        List<String> cmd = new ArrayList<>();
        cmd.add(tar.getAbsolutePath());
        if (name.endsWith(".tar.xz") || name.endsWith(".txz")) {
            cmd.add("-tJf");
        } else if (name.endsWith(".tar.gz") || name.endsWith(".tgz")) {
            cmd.add("-tzf");
        } else {
            cmd.add("-tf");
        }
        cmd.add(archive.getAbsolutePath());
        // targetSdk 29+ 不能直接 exec 私有目录里的 ELF，动态 tar 要经 linker64 拉起
        ProcessBuilder pb = new ProcessBuilder(NativeExec.wrap(cmd));
        pb.redirectErrorStream(true);
        Process process = pb.start();
        try (InputStream in = process.getInputStream();
             java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(in))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String path = line.trim();
                if (path.isEmpty()) continue;
                if (!ArchiveGuard.isSafeEntry(path)) {
                    throw new java.io.IOException("压缩包包含非法路径: " + path);
                }
            }
        }
        int code = process.waitFor();
        if (code != 0) throw new java.io.IOException("归档列表读取失败（tar 退出码 " + code + "）");
    }

    private static void extract(Context context, Component c, File archive, File target) throws Exception {
        String name = archive.getName().toLowerCase(Locale.ROOT);
        File tar = new File(context.getFilesDir(), "usr/bin/tar");
        if (name.endsWith(".zip")) {
            unzip(archive, target);
            return;
        }
        if (tar.isFile()) {
            List<String> cmd = new ArrayList<>();
            cmd.add(tar.getAbsolutePath());
            if (name.endsWith(".tar.xz") || name.endsWith(".txz")) {
                cmd.add("-xJf");
            } else if (name.endsWith(".tar.gz") || name.endsWith(".tgz")) {
                cmd.add("-xzf");
            } else {
                cmd.add("-xf");
            }
            cmd.add(archive.getAbsolutePath());
            cmd.add("-C");
            cmd.add(target.getAbsolutePath());

            ProcessBuilder pb = new ProcessBuilder(NativeExec.wrap(cmd));
            pb.redirectErrorStream(true);
            pb.environment().put("PATH", new File(context.getFilesDir(), "usr/bin").getAbsolutePath()
                    + ":" + System.getenv("PATH"));
            Process process = pb.start();
            StringBuilder output = new StringBuilder();
            try (InputStream in = process.getInputStream()) {
                byte[] buf = new byte[4096];
                int read;
                while ((read = in.read(buf)) > 0) {
                    if (output.length() < 4000) output.append(new String(buf, 0, read));
                }
            }
            int code = process.waitFor();
            if (code != 0) throw new java.io.IOException("解压失败: " + output);
            return;
        }
        throw new java.io.IOException("缺少 tar，无法解压 " + name);
    }

    private static void unzip(File archive, File target) throws Exception {
        try (ZipInputStream zin = new ZipInputStream(new BufferedInputStream(new FileInputStream(archive)))) {
            ZipEntry entry;
            byte[] buf = new byte[64 * 1024];
            while ((entry = zin.getNextEntry()) != null) {
                File out = new File(target, entry.getName());
                String canonicalTarget = target.getCanonicalPath();
                if (!out.getCanonicalPath().startsWith(canonicalTarget)) {
                    throw new java.io.IOException("非法压缩包路径: " + entry.getName());
                }
                if (entry.isDirectory()) {
                    if (!out.exists() && !out.mkdirs()) throw new java.io.IOException("创建目录失败");
                    continue;
                }
                File parent = out.getParentFile();
                if (parent != null && !parent.exists() && !parent.mkdirs()) {
                    throw new java.io.IOException("创建目录失败");
                }
                try (OutputStream os = new BufferedOutputStream(new FileOutputStream(out))) {
                    int read;
                    while ((read = zin.read(buf)) > 0) os.write(buf, 0, read);
                }
            }
        }
    }

    private static void deleteRecursively(File file) {
        if (file == null || !file.exists()) return;
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) deleteRecursively(child);
        }
        if (!file.delete()) AppLog.w(TAG, "删除失败: " + file);
    }

    // ================= 小工具 =================

    private static JSONObject readAsset(Context context, String name) {
        try (InputStream in = context.getAssets().open(name)) {
            byte[] data = new byte[in.available()];
            int offset = 0;
            int read;
            while (offset < data.length && (read = in.read(data, offset, data.length - offset)) > 0) {
                offset += read;
            }
            return new JSONObject(new String(data, 0, offset, "UTF-8"));
        } catch (Exception e) {
            AppLog.w(TAG, "读取内置清单失败: " + e.getMessage());
            return null;
        }
    }

    private static String readFile(File file) throws Exception {
        try (InputStream in = new FileInputStream(file)) {
            byte[] data = new byte[(int) file.length()];
            int offset = 0;
            int read;
            while (offset < data.length && (read = in.read(data, offset, data.length - offset)) > 0) {
                offset += read;
            }
            return new String(data, 0, offset, "UTF-8");
        }
    }

    private static String httpGetString(String url) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(20000);
        conn.setRequestProperty("User-Agent", "wuminpy-components");
        try {
            int code = conn.getResponseCode();
            if (code != 200) throw new java.io.IOException("HTTP " + code);
            try (InputStream in = conn.getInputStream()) {
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int read;
                while ((read = in.read(buf)) > 0) out.write(buf, 0, read);
                return out.toString("UTF-8");
            }
        } finally {
            conn.disconnect();
        }
    }

    public static String humanSize(long size) {
        if (size <= 0) return "未知大小";
        double value = size;
        String[] units = {"B", "KB", "MB", "GB"};
        int i = 0;
        while (value >= 1024 && i < units.length - 1) {
            value /= 1024;
            i++;
        }
        return String.format(java.util.Locale.US, "%.1f %s", value, units[i]);
    }
}
