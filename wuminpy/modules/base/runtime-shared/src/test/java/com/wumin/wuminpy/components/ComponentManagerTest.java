package com.wumin.wuminpy.components;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

public class ComponentManagerTest {

    private static JSONObject component(String id, String installTo, String... files) throws Exception {
        JSONObject o = new JSONObject();
        o.put("id", id);
        o.put("name", id);
        o.put("url", "https://github.com/liu1352183717/wuminpy/releases/download/android_ndk/x.tar.gz");
        if (installTo != null) o.put("install_to", installTo);
        JSONArray list = new JSONArray();
        for (String f : files) list.put(f);
        o.put("files", list);
        return o;
    }

    @Test
    public void acceptsSafeComponentPaths() throws Exception {
        JSONObject o = component("numpy-cp314", "usr/lib/python3.14/site-packages",
                "numpy", "numpy-2.5.4.dist-info");
        o.put("verify_path", "numpy/__init__.py");
        assertTrue(ComponentManager.isValidComponent(ComponentManager.Component.from(o)));

        JSONObject owned = component("onnxruntime", "home/components/onnxruntime");
        owned.put("verify_path", "lib/libonnxruntime.so");
        assertTrue(ComponentManager.isValidComponent(ComponentManager.Component.from(owned)));

        JSONObject defaultDir = component("ndk-r29", null);
        assertTrue(ComponentManager.isValidComponent(ComponentManager.Component.from(defaultDir)));
    }

    @Test
    public void rejectsManifestPathTraversalAndBadIds() throws Exception {
        assertFalse(ComponentManager.isValidComponent(
                ComponentManager.Component.from(component("a/b", null))));
        assertFalse(ComponentManager.isValidComponent(
                ComponentManager.Component.from(component("..", null))));
        assertFalse(ComponentManager.isValidComponent(
                ComponentManager.Component.from(component("ok", "../usr"))));
        assertFalse(ComponentManager.isValidComponent(
                ComponentManager.Component.from(component("ok", "/data/data/com.wumin.wuminpy/files/usr"))));
        assertFalse(ComponentManager.isValidComponent(
                ComponentManager.Component.from(component("ok", "home/components/ok", "../evil"))));
        assertFalse(ComponentManager.isValidComponent(
                ComponentManager.Component.from(component("ok", "home/components/ok", "/system/bin/sh"))));
        assertFalse(ComponentManager.isValidComponent(
                ComponentManager.Component.from(component("ok", "home/components/ok", "lib\\evil"))));

        JSONObject badVerify = component("ok", "home/components/ok");
        badVerify.put("verify_path", "../x");
        assertFalse(ComponentManager.isValidComponent(ComponentManager.Component.from(badVerify)));

        JSONObject badExec = component("ok", "home/components/ok");
        badExec.put("exec", new JSONArray().put("../bin/tool"));
        assertFalse(ComponentManager.isValidComponent(ComponentManager.Component.from(badExec)));

        JSONObject badUrl = component("ok", null);
        badUrl.put("url", "file:///data/local/tmp/x.tar.gz");
        assertFalse(ComponentManager.isValidComponent(ComponentManager.Component.from(badUrl)));
    }

    @Test
    public void builtInManifestEntriesAreValid() throws Exception {
        File manifest = null;
        for (String path : new String[]{
                "../../../app/src/main/assets/components.json",
                "app/src/main/assets/components.json"}) {
            File candidate = new File(path);
            if (candidate.isFile()) {
                manifest = candidate;
                break;
            }
        }
        assertNotNull("components.json not found", manifest);
        String text = new String(Files.readAllBytes(manifest.toPath()), StandardCharsets.UTF_8);
        JSONArray list = new JSONObject(text).getJSONArray("components");
        assertTrue(list.length() >= 8);
        for (int i = 0; i < list.length(); i++) {
            ComponentManager.Component c = ComponentManager.Component.from(list.getJSONObject(i));
            assertTrue("invalid component: " + c.id, ComponentManager.isValidComponent(c));
            assertFalse("missing verify_path: " + c.id, c.verifyPath.isEmpty());
        }
    }
}
