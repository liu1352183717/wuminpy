package com.wumin.wuminpy.apkbuilder;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Small binary AndroidManifest.xml editor for the prebuilt template APK.
 * It rewrites the XML string pool and patches manifest/application attributes
 * without depending on aapt on the Android device.
 */
final class BinaryManifestEditor {
    private static final int RES_XML_TYPE = 0x0003;
    private static final int RES_STRING_POOL_TYPE = 0x0001;
    private static final int RES_XML_START_ELEMENT_TYPE = 0x0102;
    private static final int UTF8_FLAG = 0x00000100;
    private static final int TYPE_STRING = 0x03;
    private static final int TYPE_INT_DEC = 0x10;

    private static final String TEMPLATE_PACKAGE = "com.wumin.script";
    private static final String TEMPLATE_DYNAMIC_PERMISSION =
            TEMPLATE_PACKAGE + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION";
    private static final String TEMPLATE_STARTUP_AUTHORITY =
            TEMPLATE_PACKAGE + ".androidx-startup";

    private BinaryManifestEditor() {}

    static byte[] edit(byte[] manifest, ApkBuildOptions options) throws IOException {
        if (manifest.length < 16 || readU16(manifest, 0) != RES_XML_TYPE) {
            throw new IOException("not a binary AndroidManifest.xml");
        }

        StringPool pool = StringPool.parse(manifest, 8);
        List<String> strings = new ArrayList<>(pool.strings);
        replaceAll(strings, TEMPLATE_PACKAGE, options.packageName);
        replaceAll(strings, TEMPLATE_DYNAMIC_PERMISSION,
                options.packageName + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION");
        replaceAll(strings, TEMPLATE_STARTUP_AUTHORITY,
                options.packageName + ".androidx-startup");

        int packageIdx = ensureString(strings, options.packageName);
        int appNameIdx = ensureString(strings, options.appName);
        int versionNameIdx = ensureString(strings, options.versionName);
        List<String> requestedPermissions = normalizePermissions(options.requestedPermissions);
        for (String permission : requestedPermissions) {
            ensureString(strings, permission);
        }

        byte[] newPool = StringPool.build(strings, pool.utf8);
        int delta = newPool.length - pool.chunkSize;
        byte[] out = new byte[manifest.length + delta];
        System.arraycopy(manifest, 0, out, 0, pool.offset);
        System.arraycopy(newPool, 0, out, pool.offset, newPool.length);
        System.arraycopy(manifest, pool.offset + pool.chunkSize, out,
                pool.offset + newPool.length,
                manifest.length - pool.offset - pool.chunkSize);
        writeU32(out, 4, out.length);

        patchXml(out, pool.offset + newPool.length, packageIdx, appNameIdx,
                versionNameIdx, options.versionCode);
        out = insertUsesPermissions(out, pool.offset + newPool.length, requestedPermissions);
        return out;
    }

    private static void patchXml(byte[] data, int offset, int packageIdx,
                                 int appNameIdx, int versionNameIdx, int versionCode) {
        int pos = offset;
        while (pos + 8 <= data.length) {
            int type = readU16(data, pos);
            int size = readU32(data, pos + 4);
            if (size <= 0 || pos + size > data.length) break;
            if (type == RES_XML_START_ELEMENT_TYPE) {
                patchStartElement(data, pos, packageIdx, appNameIdx, versionNameIdx, versionCode);
            }
            pos += size;
        }
    }

    private static void patchStartElement(byte[] data, int chunk, int packageIdx,
                                          int appNameIdx, int versionNameIdx,
                                          int versionCode) {
        int elementNameIdx = readU32(data, chunk + 20);
        String elementName = StringPool.lastStrings.get(elementNameIdx);
        int attrStart = readU16(data, chunk + 24);
        int attrSize = readU16(data, chunk + 26);
        int attrCount = readU16(data, chunk + 28);
        int attrBase = chunk + 16 + attrStart;

        for (int i = 0; i < attrCount; i++) {
            int attr = attrBase + i * attrSize;
            int attrNameIdx = readU32(data, attr + 4);
            String attrName = StringPool.lastStrings.get(attrNameIdx);
            if ("manifest".equals(elementName) && "package".equals(attrName)) {
                setStringAttr(data, attr, packageIdx);
            } else if ("manifest".equals(elementName) && "versionName".equals(attrName)) {
                setStringAttr(data, attr, versionNameIdx);
            } else if ("manifest".equals(elementName) && "versionCode".equals(attrName)) {
                setIntAttr(data, attr, versionCode);
            } else if ("application".equals(elementName) && "label".equals(attrName)) {
                setStringAttr(data, attr, appNameIdx);
            }
        }
    }

    private static void setStringAttr(byte[] data, int attr, int stringIdx) {
        writeU32(data, attr + 8, stringIdx);
        writeU16(data, attr + 12, 8);
        data[attr + 14] = 0;
        data[attr + 15] = TYPE_STRING;
        writeU32(data, attr + 16, stringIdx);
    }

    private static void setIntAttr(byte[] data, int attr, int value) {
        writeU32(data, attr + 8, 0xFFFFFFFF);
        writeU16(data, attr + 12, 8);
        data[attr + 14] = 0;
        data[attr + 15] = TYPE_INT_DEC;
        writeU32(data, attr + 16, value);
    }

    private static byte[] insertUsesPermissions(byte[] data, int offset,
                                                List<String> requestedPermissions)
            throws IOException {
        if (requestedPermissions == null || requestedPermissions.isEmpty()) {
            return data;
        }

        List<String> strings = StringPool.lastStrings;
        Set<String> existing = new LinkedHashSet<>();
        int templateStart = -1;
        int templateEnd = -1;
        int insertAt = -1;

        int pos = offset;
        while (pos + 8 <= data.length) {
            int type = readU16(data, pos);
            int size = readU32(data, pos + 4);
            if (size <= 0 || pos + size > data.length) break;
            if (type == RES_XML_START_ELEMENT_TYPE) {
                int elementNameIdx = readU32(data, pos + 20);
                String elementName = strings.get(elementNameIdx);
                if ("uses-permission".equals(elementName)) {
                    if (templateStart < 0) {
                        templateStart = pos;
                        int next = pos + size;
                        if (next + 8 <= data.length
                                && readU16(data, next) == 0x0103
                                && readU32(data, next + 20) == elementNameIdx) {
                            templateEnd = next + readU32(data, next + 4);
                        } else {
                            templateEnd = pos + size;
                        }
                    }
                    String permission = getNamedAttrValue(data, pos, "name");
                    if (permission != null) existing.add(permission);
                    if (templateEnd > 0) insertAt = Math.max(insertAt, templateEnd);
                } else if ("application".equals(elementName) && insertAt < 0) {
                    insertAt = pos;
                }
            }
            pos += size;
        }

        List<String> toAdd = new ArrayList<>();
        for (String permission : requestedPermissions) {
            if (!existing.contains(permission)) {
                toAdd.add(permission);
            }
        }
        if (toAdd.isEmpty()) {
            return data;
        }
        if (templateStart < 0 || templateEnd <= templateStart) {
            throw new IOException("template manifest has no uses-permission node to clone");
        }
        if (insertAt < 0) {
            insertAt = templateEnd;
        }

        byte[] template = new byte[templateEnd - templateStart];
        System.arraycopy(data, templateStart, template, 0, template.length);

        ByteArrayOutputStream injected = new ByteArrayOutputStream(template.length * toAdd.size());
        for (String permission : toAdd) {
            byte[] clone = template.clone();
            patchPermissionNode(clone, 0, permission);
            injected.write(clone);
        }

        byte[] insert = injected.toByteArray();
        byte[] out = new byte[data.length + insert.length];
        System.arraycopy(data, 0, out, 0, insertAt);
        System.arraycopy(insert, 0, out, insertAt, insert.length);
        System.arraycopy(data, insertAt, out, insertAt + insert.length,
                data.length - insertAt);
        writeU32(out, 4, out.length);
        return out;
    }

    private static void patchPermissionNode(byte[] data, int chunk, String permission) {
        int permissionIdx = indexOfString(StringPool.lastStrings, permission);
        if (permissionIdx < 0) {
            throw new IllegalArgumentException("permission string missing: " + permission);
        }
        int attrStart = readU16(data, chunk + 24);
        int attrSize = readU16(data, chunk + 26);
        int attrCount = readU16(data, chunk + 28);
        int attrBase = chunk + 16 + attrStart;
        for (int i = 0; i < attrCount; i++) {
            int attr = attrBase + i * attrSize;
            int attrNameIdx = readU32(data, attr + 4);
            String attrName = StringPool.lastStrings.get(attrNameIdx);
            if ("name".equals(attrName)) {
                setStringAttr(data, attr, permissionIdx);
                return;
            }
        }
        throw new IllegalArgumentException("uses-permission node missing android:name");
    }

    private static String getNamedAttrValue(byte[] data, int chunk, String requestedName) {
        int attrStart = readU16(data, chunk + 24);
        int attrSize = readU16(data, chunk + 26);
        int attrCount = readU16(data, chunk + 28);
        int attrBase = chunk + 16 + attrStart;
        for (int i = 0; i < attrCount; i++) {
            int attr = attrBase + i * attrSize;
            int attrNameIdx = readU32(data, attr + 4);
            String attrName = StringPool.lastStrings.get(attrNameIdx);
            if (!requestedName.equals(attrName)) {
                continue;
            }
            int rawValueIdx = readU32(data, attr + 8);
            if (rawValueIdx >= 0 && rawValueIdx < StringPool.lastStrings.size()) {
                return StringPool.lastStrings.get(rawValueIdx);
            }
            int type = data[attr + 15] & 0xFF;
            int valueIdx = readU32(data, attr + 16);
            if (type == TYPE_STRING && valueIdx >= 0 && valueIdx < StringPool.lastStrings.size()) {
                return StringPool.lastStrings.get(valueIdx);
            }
        }
        return null;
    }

    private static List<String> normalizePermissions(List<String> permissions) {
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        if (permissions != null) {
            for (String permission : permissions) {
                if (permission == null) continue;
                String value = permission.trim();
                if (value.isEmpty()) continue;
                if (!value.startsWith("android.permission.")
                        && !value.contains(".")) {
                    value = "android.permission." + value;
                }
                unique.add(value);
            }
        }
        return new ArrayList<>(unique);
    }

    private static int indexOfString(List<String> strings, String value) {
        for (int i = 0; i < strings.size(); i++) {
            if (Objects.equals(strings.get(i), value)) {
                return i;
            }
        }
        return -1;
    }

    private static void replaceAll(List<String> strings, String oldValue, String newValue) {
        for (int i = 0; i < strings.size(); i++) {
            if (Objects.equals(strings.get(i), oldValue)) strings.set(i, newValue);
        }
    }

    private static int ensureString(List<String> strings, String value) {
        for (int i = 0; i < strings.size(); i++) {
            if (Objects.equals(strings.get(i), value)) return i;
        }
        strings.add(value);
        return strings.size() - 1;
    }

    private static final class StringPool {
        static List<String> lastStrings;

        final int offset;
        final int chunkSize;
        final boolean utf8;
        final List<String> strings;

        StringPool(int offset, int chunkSize, boolean utf8, List<String> strings) {
            this.offset = offset;
            this.chunkSize = chunkSize;
            this.utf8 = utf8;
            this.strings = strings;
            lastStrings = strings;
        }

        static StringPool parse(byte[] data, int offset) throws IOException {
            if (readU16(data, offset) != RES_STRING_POOL_TYPE) {
                throw new IOException("manifest string pool missing");
            }
            int chunkSize = readU32(data, offset + 4);
            int stringCount = readU32(data, offset + 8);
            int flags = readU32(data, offset + 16);
            int stringsStart = readU32(data, offset + 20);
            boolean utf8 = (flags & UTF8_FLAG) != 0;
            List<String> strings = new ArrayList<>(stringCount);
            for (int i = 0; i < stringCount; i++) {
                int stringOffset = readU32(data, offset + 28 + i * 4);
                strings.add(readString(data, offset + stringsStart + stringOffset, utf8));
            }
            return new StringPool(offset, chunkSize, utf8, strings);
        }

        static byte[] build(List<String> strings, boolean utf8) throws IOException {
            ByteArrayOutputStream stringData = new ByteArrayOutputStream();
            int[] offsets = new int[strings.size()];
            for (int i = 0; i < strings.size(); i++) {
                offsets[i] = stringData.size();
                if (utf8) writeUtf8String(stringData, strings.get(i));
                else writeUtf16String(stringData, strings.get(i));
            }
            while ((stringData.size() & 3) != 0) stringData.write(0);

            int headerSize = 28;
            int stringsStart = headerSize + strings.size() * 4;
            int chunkSize = stringsStart + stringData.size();
            byte[] out = new byte[chunkSize];
            writeU16(out, 0, RES_STRING_POOL_TYPE);
            writeU16(out, 2, headerSize);
            writeU32(out, 4, chunkSize);
            writeU32(out, 8, strings.size());
            writeU32(out, 12, 0);
            writeU32(out, 16, utf8 ? UTF8_FLAG : 0);
            writeU32(out, 20, stringsStart);
            writeU32(out, 24, 0);
            for (int i = 0; i < offsets.length; i++) {
                writeU32(out, 28 + i * 4, offsets[i]);
            }
            byte[] bytes = stringData.toByteArray();
            System.arraycopy(bytes, 0, out, stringsStart, bytes.length);
            lastStrings = new ArrayList<>(strings);
            return out;
        }

        private static String readString(byte[] data, int offset, boolean utf8) {
            if (utf8) {
                int[] r1 = readLength8(data, offset);
                int[] r2 = readLength8(data, offset + r1[1]);
                int start = offset + r1[1] + r2[1];
                return new String(data, start, r2[0], StandardCharsets.UTF_8);
            }
            int[] r = readLength16(data, offset);
            int start = offset + r[1];
            return new String(data, start, r[0] * 2, StandardCharsets.UTF_16LE);
        }

        private static void writeUtf8String(ByteArrayOutputStream out, String value)
                throws IOException {
            byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
            writeLength8(out, value.length());
            writeLength8(out, bytes.length);
            out.write(bytes);
            out.write(0);
        }

        private static void writeUtf16String(ByteArrayOutputStream out, String value)
                throws IOException {
            byte[] bytes = value.getBytes(StandardCharsets.UTF_16LE);
            writeLength16(out, value.length());
            out.write(bytes);
            out.write(0);
            out.write(0);
        }
    }

    private static int[] readLength8(byte[] data, int offset) {
        int first = data[offset] & 0xFF;
        if ((first & 0x80) == 0) return new int[]{first, 1};
        return new int[]{((first & 0x7F) << 8) | (data[offset + 1] & 0xFF), 2};
    }

    private static int[] readLength16(byte[] data, int offset) {
        int first = readU16(data, offset);
        if ((first & 0x8000) == 0) return new int[]{first, 2};
        return new int[]{((first & 0x7FFF) << 16) | readU16(data, offset + 2), 4};
    }

    private static void writeLength8(ByteArrayOutputStream out, int value) {
        if (value > 0x7F) {
            out.write((value >> 8) | 0x80);
            out.write(value & 0xFF);
        } else {
            out.write(value);
        }
    }

    private static void writeLength16(ByteArrayOutputStream out, int value) {
        if (value > 0x7FFF) {
            writeU16(out, (value >> 16) | 0x8000);
            writeU16(out, value & 0xFFFF);
        } else {
            writeU16(out, value);
        }
    }

    private static int readU16(byte[] data, int offset) {
        return (data[offset] & 0xFF) | ((data[offset + 1] & 0xFF) << 8);
    }

    private static int readU32(byte[] data, int offset) {
        return (data[offset] & 0xFF)
                | ((data[offset + 1] & 0xFF) << 8)
                | ((data[offset + 2] & 0xFF) << 16)
                | ((data[offset + 3] & 0xFF) << 24);
    }

    private static void writeU16(byte[] data, int offset, int value) {
        data[offset] = (byte) (value & 0xFF);
        data[offset + 1] = (byte) ((value >> 8) & 0xFF);
    }

    private static void writeU32(byte[] data, int offset, int value) {
        data[offset] = (byte) (value & 0xFF);
        data[offset + 1] = (byte) ((value >> 8) & 0xFF);
        data[offset + 2] = (byte) ((value >> 16) & 0xFF);
        data[offset + 3] = (byte) ((value >> 24) & 0xFF);
    }

    private static void writeU16(ByteArrayOutputStream out, int value) {
        out.write(value & 0xFF);
        out.write((value >> 8) & 0xFF);
    }
}
