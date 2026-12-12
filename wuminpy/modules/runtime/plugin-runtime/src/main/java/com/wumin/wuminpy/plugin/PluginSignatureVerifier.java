package com.wumin.wuminpy.plugin;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import android.util.Log;

import java.io.File;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.Set;

/**
 * 插件 APK 的签名校验。
 *
 * 策略：只信任与本应用同一证书签名的插件。插件在宿主进程内用 DexClassLoader 加载，
 * 拿到的是宿主全部权限，所以必须确认它不是第三方改包。
 */
public final class PluginSignatureVerifier {

    private static final String TAG = "PluginSig";

    private PluginSignatureVerifier() {
    }

    /** 插件是否与本应用同签名。读不到签名信息一律按不可信处理。 */
    public static boolean isTrusted(Context context, String apkPath) {
        if (apkPath == null || apkPath.trim().isEmpty()) return false;
        File apk = new File(apkPath);
        if (!apk.isFile()) return false;

        Set<String> host = signaturesOfInstalledApp(context);
        if (host.isEmpty()) {
            Log.w(TAG, "读不到宿主签名，拒绝加载插件");
            return false;
        }

        Set<String> plugin = signaturesOfApk(context, apkPath);
        if (plugin.isEmpty()) {
            Log.w(TAG, "读不到插件签名，拒绝加载: " + apkPath);
            return false;
        }

        for (String sig : plugin) {
            if (host.contains(sig)) {
                return true;
            }
        }

        Log.w(TAG, "插件签名与宿主不一致，拒绝加载: " + apkPath);
        return false;
    }

    private static Set<String> signaturesOfInstalledApp(Context context) {
        Set<String> result = new HashSet<>();
        try {
            PackageInfo info = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), signatureFlag());
            collect(info, result);
        } catch (Exception e) {
            Log.w(TAG, "读取宿主签名失败: " + e.getMessage());
        }
        return result;
    }

    private static Set<String> signaturesOfApk(Context context, String apkPath) {
        Set<String> result = new HashSet<>();
        try {
            PackageInfo info = context.getPackageManager()
                    .getPackageArchiveInfo(apkPath, signatureFlag());
            if (info != null) {
                collect(info, result);
            }
        } catch (Exception e) {
            Log.w(TAG, "读取插件签名失败: " + e.getMessage());
        }
        return result;
    }

    private static int signatureFlag() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                ? PackageManager.GET_SIGNING_CERTIFICATES
                : PackageManager.GET_SIGNATURES;
    }

    @SuppressWarnings("deprecation")
    private static void collect(PackageInfo info, Set<String> out) {
        Signature[] signatures = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                && info.signingInfo != null) {
            signatures = info.signingInfo.hasMultipleSigners()
                    ? info.signingInfo.getApkContentsSigners()
                    : info.signingInfo.getSigningCertificateHistory();
        } else if (info.signatures != null) {
            signatures = info.signatures;
        }
        if (signatures == null) return;

        for (Signature signature : signatures) {
            String digest = sha256(signature.toByteArray());
            if (digest != null) out.add(digest);
        }
    }

    private static String sha256(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(data);
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }
}
