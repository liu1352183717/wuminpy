package com.wumin.host.core.util;

import android.os.Build;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * targetSdk 29+ 禁止直接 exec 应用私有目录（可写数据目录）里的 ELF。
 * 动态 PIE（ET_DYN）可以改由 /system/bin/linker64 拉起；静态 ELF 无法这样启动。
 */
public final class NativeExec {

    private static final String LINKER64 = "/system/bin/linker64";

    private NativeExec() {
    }

    /**
     * 如果 command[0] 是私有目录下的动态 ELF（非系统分区），返回
     * [linker64, command[0], ...command[1..]]；否则原样返回。
     */
    public static String[] wrap(String... command) {
        if (command == null || command.length == 0) return command;
        String first = command[0];
        if (!needsLinker(first)) return command;
        String[] out = new String[command.length + 1];
        out[0] = LINKER64;
        System.arraycopy(command, 0, out, 1, command.length);
        return out;
    }

    public static List<String> wrap(List<String> command) {
        if (command == null || command.isEmpty()) return command;
        if (!needsLinker(command.get(0))) return command;
        List<String> out = new ArrayList<>(command.size() + 1);
        out.add(LINKER64);
        out.addAll(command);
        return out;
    }

    private static boolean needsLinker(String path) {
        if (path == null || !path.startsWith("/")) return false;
        if (isSystemPath(path)) return false;
        if (Build.VERSION.SDK_INT < 29) {
            // 旧系统不需要，但动态链接器同样支持；保持原行为避免多余进程层。
            return false;
        }
        if (!new File(LINKER64).canExecute()) return false;
        return isDynamicElf(path);
    }

    private static boolean isSystemPath(String path) {
        return path.startsWith("/system/") || path.startsWith("/system_ext/")
                || path.startsWith("/apex/") || path.startsWith("/vendor/")
                || path.startsWith("/product/") || path.startsWith("/odm/")
                || path.startsWith("/bin/") || path.startsWith("/usr/");
    }

    private static boolean isDynamicElf(String path) {
        byte[] head = new byte[18];
        int n;
        try (FileInputStream in = new FileInputStream(path)) {
            n = in.read(head);
        } catch (IOException e) {
            return false;
        }
        if (n < 18) return false;
        if ((head[0] & 0xFF) != 0x7F || head[1] != 'E' || head[2] != 'L' || head[3] != 'F') return false;
        if ((head[4] & 0xFF) != 2 || (head[5] & 0xFF) != 1) return false; // ELFCLASS64, LSB
        int type = (head[16] & 0xFF) | ((head[17] & 0xFF) << 8);
        return type == 3; // ET_DYN
    }
}
