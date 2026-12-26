package com.wumin.virtualui;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;

/**
 * 虚拟屏后端注册表。
 *
 * <p>现在只有应用内 DisplayManager 后端。ADB / Shizuku 后端将来只要实现
 * {@link VirtualUiBackend} 并在此注册，会话层通过 {@link #resolve(Context, String)} 取用，
 * 不需要改 Presentation、预览、调试命令或 MCP 工具。</p>
 */
public final class VirtualUiBackends {

    private static final List<VirtualUiBackend> BACKENDS = new ArrayList<>();

    static {
        register(new DisplayManagerBackend());
    }

    private VirtualUiBackends() {
    }

    /** 注册一个后端；同 id 重复注册时覆盖旧的。 */
    public static synchronized void register(VirtualUiBackend backend) {
        if (backend == null || backend.id() == null) {
            return;
        }
        for (int i = 0; i < BACKENDS.size(); i++) {
            if (backend.id().equals(BACKENDS.get(i).id())) {
                BACKENDS.set(i, backend);
                return;
            }
        }
        BACKENDS.add(backend);
    }

    public static synchronized List<VirtualUiBackend> list() {
        return new ArrayList<>(BACKENDS);
    }

    /**
     * 取一个可用后端。preferredId 为空或不可用时退回第一个可用后端；都没有则返回 null。
     */
    public static synchronized VirtualUiBackend resolve(Context context, String preferredId) {
        if (preferredId != null && !preferredId.isEmpty()) {
            for (VirtualUiBackend b : BACKENDS) {
                if (preferredId.equals(b.id()) && b.isAvailable(context)) {
                    return b;
                }
            }
        }
        for (VirtualUiBackend b : BACKENDS) {
            if (b.isAvailable(context)) {
                return b;
            }
        }
        return null;
    }
}
