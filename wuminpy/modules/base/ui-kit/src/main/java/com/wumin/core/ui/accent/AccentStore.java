package com.wumin.core.ui.accent;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.annotation.NonNull;

/** 两套主色（日间/夜间）的存取。键名固定，未知值回落 ROSE。 */
public final class AccentStore {

    private static final String PREFS = "accent_presets";
    private static final String KEY_DAY = "day";
    private static final String KEY_NIGHT = "night";
    private static final String KEY_BG_DAY = "bg_day";
    private static final String KEY_BG_NIGHT = "bg_night";
    /** 旧版全局背景键，只在迁移时用到。 */
    private static final String KEY_BG_LEGACY = "bg";

    private AccentStore() {
    }

    @NonNull
    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    @NonNull
    public static AccentPreset get(Context context, boolean night) {
        return AccentPreset.fromId(prefs(context).getString(night ? KEY_NIGHT : KEY_DAY, null));
    }

    public static void set(Context context, boolean night, @NonNull AccentPreset preset) {
        prefs(context).edit().putString(night ? KEY_NIGHT : KEY_DAY, preset.id()).apply();
    }

    /** 背景的存储键：日间、夜间各一份，互不覆盖。public 是为了跨模块单测能直接断言键名。 */
    public static String bgKey(boolean night) {
        return night ? KEY_BG_NIGHT : KEY_BG_DAY;
    }

    /** 把磁盘上的字符串解析成档位；缺失或不认识的值回落该模式的默认档。 */
    @NonNull
    public static BgPreset resolveBg(String raw, boolean night) {
        BgPreset v = BgPreset.fromId(raw);
        return (raw != null && raw.equals(v.id())) ? v : BgPreset.defaultFor(night);
    }

    @NonNull
    public static BgPreset getBg(Context context, boolean night) {
        SharedPreferences p = prefs(context);
        String key = bgKey(night);
        if (!p.contains(key) && p.contains(KEY_BG_LEGACY)) {
            migrateLegacyBg(p);
        }
        return resolveBg(p.getString(key, null), night);
    }

    public static void setBg(Context context, boolean night, @NonNull BgPreset preset) {
        prefs(context).edit().putString(bgKey(night), preset.id()).apply();
    }

    /** 旧版只有一个全局 bg 键：升级后按旧值补写还缺的模式，已有值的模式不覆盖，最后删旧键。 */
    private static void migrateLegacyBg(@NonNull SharedPreferences p) {
        String legacy = p.getString(KEY_BG_LEGACY, null);
        SharedPreferences.Editor editor = p.edit();
        if (!p.contains(KEY_BG_DAY)) {
            editor.putString(KEY_BG_DAY, resolveBg(legacy, false).id());
        }
        if (!p.contains(KEY_BG_NIGHT)) {
            editor.putString(KEY_BG_NIGHT, resolveBg(legacy, true).id());
        }
        editor.remove(KEY_BG_LEGACY).apply();
    }

    public static void reset(Context context) {
        prefs(context).edit().clear().apply();
    }
}
