package com.wumin.wuminpy.apkbuilder;

import android.content.Context;
import android.util.Log;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

public final class BridgePackagePolicy {
    private static final String TAG = "BridgePackagePolicy";
    private static final String SCOPE_HOST_ONLY = "host_only";

    private final Map<String, Entry> entries;

    private BridgePackagePolicy(Map<String, Entry> entries) {
        this.entries = Collections.unmodifiableMap(new LinkedHashMap<>(entries));
    }

    public static BridgePackagePolicy load(Context context) {
        Map<String, Entry> entries = new LinkedHashMap<>();
        try (InputStream in = context.getAssets().open("bridge_packages.json")) {
            String json = new String(readAll(in), StandardCharsets.UTF_8);
            JSONObject packages = new JSONObject(json).getJSONObject("packages");
            Iterator<String> it = packages.keys();
            while (it.hasNext()) {
                String name = it.next();
                JSONObject pkg = packages.getJSONObject(name);
                entries.put(name, new Entry(
                        name,
                        pkg.optString("scope", "common"),
                        pkg.optString("template_feature", ""),
                        pkg.optString("packaging_error", "")));
            }
        } catch (Exception e) {
            Log.w(TAG, "Could not load bridge package policy", e);
        }
        return new BridgePackagePolicy(entries);
    }

    public Set<String> findHostOnly(Set<String> modules) {
        LinkedHashSet<String> result = new LinkedHashSet<>();
        if (modules == null || modules.isEmpty()) return result;
        for (String module : modules) {
            Entry entry = entryFor(module);
            if (entry != null && SCOPE_HOST_ONLY.equals(entry.scope)) {
                result.add(entry.name);
            }
        }
        return result;
    }

    public String errorFor(String module) {
        Entry entry = entryFor(module);
        if (entry == null || entry.packagingError.isEmpty()) {
            return module + " is host-only and cannot be packaged into standalone APK.";
        }
        return entry.packagingError;
    }

    public Set<String> filterHostOnly(Set<String> modules) {
        LinkedHashSet<String> result = new LinkedHashSet<>();
        if (modules == null) return result;
        for (String module : modules) {
            Entry entry = entryFor(module);
            if (entry == null || !SCOPE_HOST_ONLY.equals(entry.scope)) {
                result.add(module);
            }
        }
        return result;
    }

    private Entry entryFor(String module) {
        if (module == null) return null;
        String value = module.trim();
        if (value.isEmpty()) return null;
        Entry exact = entries.get(value);
        if (exact != null) return exact;
        int lastDot = value.lastIndexOf('.');
        while (lastDot > 0) {
            Entry parent = entries.get(value.substring(0, lastDot));
            if (parent != null) return parent;
            lastDot = value.lastIndexOf('.', lastDot - 1);
        }
        return null;
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) bos.write(buf, 0, n);
        return bos.toByteArray();
    }

    private static final class Entry {
        final String name;
        final String scope;
        final String templateFeature;
        final String packagingError;

        Entry(String name, String scope, String templateFeature, String packagingError) {
            this.name = name;
            this.scope = scope == null ? "" : scope;
            this.templateFeature = templateFeature == null ? "" : templateFeature;
            this.packagingError = packagingError == null ? "" : packagingError;
        }
    }
}
