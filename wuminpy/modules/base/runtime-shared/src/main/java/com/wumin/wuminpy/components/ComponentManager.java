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

        /** 下载被 pause() 暂停；断点已保留，再次 install 会续传。 */
        default void onPaused(String stage, long done, long total) {
        }

        void onDone(String message);

        void onError(String message);
    }

    /** 下载控制：pause() 会中断当前连接并保留 .part 断点，之后再次 install 从断点续传。 */
    public static final class DownloadControl {
        private volatile boolean paused;
        private volatile HttpURLConnection connection;

        public void pause() {
            paused = true;
            HttpURLConnection conn = connection;
            if (conn != null) {
                try {
                    conn.disconnect();
                } catch (Exception ignored) {
                }
            }
        }

        boolean isPaused() {
            return paused;
        }

        void attach(HttpURLConnection conn) {
            connection = conn;
            if (paused && conn != null) {
                try {
                    conn.disconnect();
                } catch (Exception ignored) {
                }
            }
        }

        void detach() {
            connection = null;
        }
    }

    private static final class PausedException extends Exception {
        final long done;
        final long total;

        PausedException(long done, long total) {
            this.done = done;
            this.total = total;
        }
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
            if (!isHttpUrl(remote.trim())) {
                AppLog.w(TAG, "远程清单 URL 仅支持 http/https: " + remote);
            } else {
                try {
                    merge(index, new JSONObject(httpGetString(remote.trim())));
                } catch (Exception e) {
                    AppLog.w(TAG, "远程清单加载失败: " + e.getMessage());
                }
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
            if (!isValidComponent(c)) {
                AppLog.w(TAG, "忽略非法组件清单项: " + c.id);
                continue;
            }
            index.put(c.id, c);
        }
    }

    /** 组件 id 仅允许简单字符，避免默认安装目录被 id 穿越。 */
    private static boolean isValidId(String id) {
        if (id == null || id.isEmpty() || id.length() > 80) return false;
        if (".".equals(id) || "..".equals(id)) return false;
        for (int i = 0; i < id.length(); i++) {
            char ch = id.charAt(i);
            boolean ok = (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z')
                    || (ch >= '0' && ch <= '9') || ch == '-' || ch == '_' || ch == '.';
            if (!ok) return false;
        }
        return true;
    }

    /** 清单内路径必须是相对路径且不含空段/./..，防止越界写入或删除运行环境。 */
    private static boolean isSafeRelativePath(String path) {
        if (path == null || path.isEmpty()) return false;
        if (path.indexOf('\\') >= 0 || path.indexOf('\0') >= 0) return false;
        if (path.startsWith("/")) return false;
        String[] parts = path.split("/", -1);
        for (String part : parts) {
            if (part.isEmpty() || ".".equals(part) || "..".equals(part)) return false;
        }
        return true;
    }

    private static boolean isHttpUrl(String url) {
        return url != null && (url.regionMatches(true, 0, "https://", 0, 8)
                || url.regionMatches(true, 0, "http://", 0, 7));
    }

    static boolean isValidComponent(Component c) {
        if (c == null || !isValidId(c.id)) return false;
        if (!isHttpUrl(c.url)) return false;
        if (!isSafeRelativePath(c.installTo)) return false;
        if (c.verifyPath != null && !c.verifyPath.isEmpty()
                && !isSafeRelativePath(c.verifyPath)) return false;
        for (String f : c.files) if (!isSafeRelativePath(f)) return false;
        for (String f : c.exec) if (!isSafeRelativePath(f)) return false;
        return true;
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
        File filesDir = context.getFilesDir();
        File dir;
        if (c.installTo.startsWith("/")) dir = new File(c.installTo);
        else dir = new File(filesDir, c.installTo);
        try {
            String base = filesDir.getCanonicalPath();
            String target = dir.getCanonicalPath();
            if (!target.equals(base) && !target.startsWith(base + File.separator)) {
                throw new IllegalArgumentException("组件安装目录越界: " + c.installTo);
            }
        } catch (java.io.IOException e) {
            throw new IllegalArgumentException("组件安装目录非法: " + c.installTo, e);
        }
        return dir;
    }

    public static boolean isInstalled(Context context, Component c) {
        try {
            File dir = installDir(context, c);
            if (c.verifyPath != null && !c.verifyPath.isEmpty()) {
                return new File(dir, c.verifyPath).exists();
            }
            File[] children = dir.listFiles();
            return children != null && children.length > 0;
        } catch (RuntimeException e) {
            return false;
        }
    }

    public static void install(Context context, Component c, Listener listener) {
        install(context, c, listener, null);
    }

    public static void install(Context context, Component c, Listener listener,
                               DownloadControl control) {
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
            public void onPaused(String stage, long done, long total) {
                int percent = total > 0 ? (int) (done * 100 / total) : 0;
                notifyProgress(context, c.name, "已暂停", percent, false);
                target.onPaused(stage, done, total);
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
        installInternal(context, c, notifying, control);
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

    private static void installInternal(Context context, Component c, Listener listener,
                                        DownloadControl control) {
        File archive = null;
        File target = null;
        boolean targetCreated = false;
        try {
            listener.onProgress("下载", cachedBytes(context, c), c.size);
            archive = download(context, c, listener, control);

            listener.onProgress("校验", 0, 0);
            try {
                verifySize(c, archive);
                verifySha256(c, archive);
            } catch (Exception e) {
                // 缓存文件校验失败时删除，避免下次复用坏缓存反复失败
                if (archive != null && archive.isFile() && !archive.delete()) {
                    AppLog.w(TAG, "删除校验失败的缓存失败: " + archive);
                }
                throw e;
            }

            listener.onProgress("校验归档", 0, 0);
            validateArchive(context, archive);

            target = installDir(context, c);
            targetCreated = !target.exists();
            if (targetCreated && !target.mkdirs()) {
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
        } catch (PausedException e) {
            listener.onPaused("下载", e.done, e.total);
        } catch (Exception e) {
            if (targetCreated && target != null) deleteRecursively(target);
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
            if (!path.startsWith(filesDir + File.separator)) return true;
            // files/usr 整棵子树与缓存目录属于运行环境，只能按 files 清单逐项清理
            String usr = new File(filesDir, "usr").getCanonicalPath();
            String cache = new File(filesDir, "cache").getCanonicalPath();
            if (path.equals(usr) || path.startsWith(usr + File.separator)) return true;
            if (path.equals(cache) || path.startsWith(cache + File.separator)) return true;
            // files、files/home、files/home/components 自身不能被组件整体删除
            String home = new File(filesDir, "home").getCanonicalPath();
            String components = new File(home, "components").getCanonicalPath();
            if (path.equals(filesDir) || path.equals(home) || path.equals(components)) return true;
            // 其余位于 files/home 下的组件自有目录（如 home/components/<id>、home/ndk）可以整体删除
            return false;
        } catch (Exception e) {
            return true;
        }
    }

    /** 删除操作是否安全（供界面判断是否显示删除按钮）。 */
    public static boolean canRemove(Context context, Component c) {
        try {
            File dir = installDir(context, c);
            return !isSharedDir(context, dir) || !c.files.isEmpty();
        } catch (RuntimeException e) {
            return false;
        }
    }

    // ================= 下载 =================

    private static String downloadName(Component c) {
        String name = c.url.substring(c.url.lastIndexOf('/') + 1);
        int query = name.indexOf('?');
        if (query >= 0) name = name.substring(0, query);
        int fragment = name.indexOf('#');
        if (fragment >= 0) name = name.substring(0, fragment);
        if (name.isEmpty() || ".".equals(name) || "..".equals(name)) {
            name = "component-" + c.id + ".bin";
        }
        return name;
    }

    /** 当前缓存进度：完整缓存或可续传的 .part 字节数；没有则 0。 */
    public static long cachedBytes(Context context, Component c) {
        try {
            File cacheDir = new File(context.getCacheDir(), "components");
            String name = downloadName(c);
            File dest = new File(cacheDir, name);
            if (c.size > 0 && dest.isFile() && dest.length() == c.size) return c.size;
            File part = new File(cacheDir, name + ".part");
            if (part.isFile()) {
                long len = part.length();
                return c.size > 0 ? Math.min(len, c.size) : len;
            }
        } catch (Exception ignored) {
        }
        return 0;
    }

    /** 未完成的断点字节数（仅 .part，不含已下载完整的缓存）；用于界面提示可继续下载。 */
    public static long partialBytes(Context context, Component c) {
        try {
            File part = new File(new File(context.getCacheDir(), "components"),
                    downloadName(c) + ".part");
            if (!part.isFile()) return 0;
            long len = part.length();
            return c.size > 0 ? Math.min(len, c.size) : len;
        } catch (Exception ignored) {
            return 0;
        }
    }

    private static File download(Context context, Component c, Listener listener,
                                 DownloadControl control) throws Exception {
        File cacheDir = new File(context.getCacheDir(), "components");
        if (!cacheDir.exists() && !cacheDir.mkdirs()) {
            throw new java.io.IOException("无法创建缓存目录");
        }
        File dest = new File(cacheDir, downloadName(c));
        File part = new File(cacheDir, dest.getName() + ".part");

        if (dest.length() > 0 && c.size > 0 && dest.length() == c.size) {
            listener.onProgress("下载", dest.length(), c.size);
            return dest;
        }
        if (dest.exists() && !dest.delete()) {
            AppLog.w(TAG, "清理旧缓存失败: " + dest);
        }
        long existing = part.isFile() ? part.length() : 0;
        if (c.size > 0 && existing > c.size) {
            if (!part.delete()) AppLog.w(TAG, "清理超长断点失败: " + part);
            existing = 0;
        }
        if (c.size > 0 && existing == c.size) {
            if (dest.exists()) dest.delete();
            if (part.renameTo(dest)) return dest;
            existing = 0;
            part.delete();
        }

        Exception last = null;
        for (String url : candidates(c.url)) {
            HttpURLConnection conn = null;
            long done = existing;
            long total = c.size;
            try {
                if (control != null && control.isPaused()) {
                    throw new PausedException(done, total > 0 ? total : c.size);
                }
                listener.onProgress("下载", existing, c.size);
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(30000);
                conn.setRequestProperty("User-Agent", "wuminpy-components");
                conn.setInstanceFollowRedirects(true);
                boolean append = existing > 0;
                if (append) conn.setRequestProperty("Range", "bytes=" + existing + "-");
                if (control != null) control.attach(conn);
                conn.connect();

                int code = conn.getResponseCode();
                if (code == 206 && append) {
                    long[] range = parseContentRange(conn.getHeaderField("Content-Range"));
                    if (range[0] >= 0 && range[0] != existing) {
                        throw new java.io.IOException("续传位置不一致: " + range[0] + " != " + existing);
                    }
                    if (range[1] > 0) {
                        if (c.size > 0 && range[1] != c.size) {
                            throw new java.io.IOException("续传总大小不符: " + range[1] + " != " + c.size);
                        }
                        if (total <= 0) total = range[1];
                    }
                } else if (code == 200) {
                    // 服务端不支持 Range（或首次下载）：从头写入
                    append = false;
                    existing = 0;
                    done = 0;
                    long length = conn.getContentLengthLong();
                    if (length > 0) {
                        if (c.size > 0 && length != c.size) {
                            throw new java.io.IOException("下载大小不符: " + length + " != " + c.size);
                        }
                        if (total <= 0) total = length;
                    }
                } else if (code == 416 && append) {
                    throw new java.io.IOException("续传请求被拒绝(416)");
                } else {
                    throw new java.io.IOException("HTTP " + code);
                }
                if (control != null && control.isPaused()) {
                    throw new PausedException(done, total > 0 ? total : c.size);
                }
                if (total <= 0) total = c.size;

                try (InputStream in = new BufferedInputStream(conn.getInputStream());
                     OutputStream out = new BufferedOutputStream(new FileOutputStream(part, append))) {
                    byte[] buf = new byte[256 * 1024];
                    long lastTick = 0;
                    int read;
                    while ((read = in.read(buf)) > 0) {
                        if (control != null && control.isPaused()) {
                            throw new PausedException(done, total);
                        }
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
                if (control != null && control.isPaused()) {
                    throw new PausedException(done, total);
                }
                if (dest.exists() && !dest.delete()) {
                    throw new java.io.IOException("无法覆盖旧缓存: " + dest);
                }
                if (!part.renameTo(dest)) {
                    throw new java.io.IOException("无法保存下载文件");
                }
                return dest;
            } catch (PausedException e) {
                throw e;
            } catch (Exception e) {
                if (control != null && control.isPaused()) {
                    throw new PausedException(done, total > 0 ? total : c.size);
                }
                last = e;
                AppLog.w(TAG, "下载失败(" + url + "): " + e.getMessage());
                // 保留 .part 供后续续传；损坏或超长的断点丢弃
                long len = part.isFile() ? part.length() : 0;
                if (c.size > 0 && len > c.size) {
                    part.delete();
                    len = 0;
                }
                existing = len;
                if (c.size > 0 && existing == c.size) {
                    if (dest.exists()) dest.delete();
                    if (part.renameTo(dest)) return dest;
                    existing = 0;
                    part.delete();
                }
            } finally {
                if (control != null) control.detach();
                if (conn != null) conn.disconnect();
            }
        }
        throw new java.io.IOException("下载失败: " + (last == null ? "unknown" : last.getMessage()));
    }

    /** 解析 Content-Range: "bytes start-end/total"；无法解析时返回 {-1, -1}。 */
    private static long[] parseContentRange(String header) {
        long[] out = {-1, -1};
        if (header == null) return out;
        String value = header.trim();
        if (value.regionMatches(true, 0, "bytes ", 0, 6)) value = value.substring(6).trim();
        int slash = value.indexOf('/');
        if (slash <= 0) return out;
        String range = value.substring(0, slash).trim();
        String length = value.substring(slash + 1).trim();
        int dash = range.indexOf('-');
        if (dash <= 0) return out;
        try {
            out[0] = Long.parseLong(range.substring(0, dash).trim());
            if (!"*".equals(length)) out[1] = Long.parseLong(length);
        } catch (NumberFormatException ignored) {
        }
        return out;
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
        for (byte b : digest.digest()) sb.append(String.format(Locale.US, "%02x", b));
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
                String canonicalOut = out.getCanonicalPath();
                if (!canonicalOut.equals(canonicalTarget)
                        && !canonicalOut.startsWith(canonicalTarget + File.separator)) {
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
        if (file == null) return;
        boolean symlink = false;
        try {
            symlink = java.nio.file.Files.isSymbolicLink(file.toPath());
        } catch (Exception ignored) {
        }
        if (!symlink && file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) deleteRecursively(child);
            }
        }
        if (!file.delete() && (file.exists() || symlink)) {
            AppLog.w(TAG, "删除失败: " + file);
        }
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
