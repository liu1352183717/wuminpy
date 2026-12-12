package com.wumin.ui2;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 两套命名空间：自定义控件按 Python 的 control 名注册，内置控件按 UI2 / UiBatchBuilder
 * 类型名注册，二者互不覆盖。当前内置控件只统一了 View 创建；apply / bindEvents 仍在
 * PythonUI2Renderer 中，按 docs/optimization-plan-phase2.md 的 C 阶段迁移。
 */
public final class PythonUI2ControlRegistry {
    private static final Map<String, PythonUI2Control> CONTROLS = new ConcurrentHashMap<>();
    private static final Map<String, PythonUI2Control> BUILTINS = new ConcurrentHashMap<>();

    static {
        BuiltinUi2Controls.install();
    }

    private PythonUI2ControlRegistry() {}

    public static void register(String name, PythonUI2Control control) {
        String normalized = normalize(name);
        if (control == null) throw new IllegalArgumentException("control must not be null");
        PythonUI2Control previous = CONTROLS.putIfAbsent(normalized, control);
        if (previous != null && previous != control) {
            throw new IllegalStateException("UI2 control already registered: " + normalized);
        }
    }

    public static void unregister(String name) {
        CONTROLS.remove(normalize(name));
    }

    static PythonUI2Control get(String name) {
        return CONTROLS.get(normalize(name));
    }

    /** 内置控件与 PythonUI2ControlRegistry 的自定义控件分属两个命名空间，避免同名冲突。 */
    public static void registerBuiltin(String name, PythonUI2Control control) {
        String normalized = normalize(name);
        if (control == null) throw new IllegalArgumentException("control must not be null");
        BUILTINS.put(normalized, control);
    }

    public static PythonUI2Control getBuiltin(String name) {
        if (name == null) return null;
        return BUILTINS.get(normalize(name));
    }

    private static String normalize(String name) {
        if (name == null || !name.matches("[A-Za-z][A-Za-z0-9_.-]{0,127}")) {
            throw new IllegalArgumentException("Invalid UI2 control name: " + name);
        }
        return name;
    }
}
