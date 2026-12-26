"""Device and app information helpers for WuminPy scripts."""

from __future__ import annotations

from wumin.bridge import JavaClass
from wumin.jtypes import jlong
from wumin.util import android


Build = JavaClass("android.os.Build")
BuildVersion = JavaClass("android.os.Build$VERSION")
Intent = JavaClass("android.content.Intent")
BatteryManager = JavaClass("android.os.BatteryManager")
Locale = JavaClass("java.util.Locale")
AudioManager = JavaClass("android.media.AudioManager")
Configuration = JavaClass("android.content.res.Configuration")
ConnectivityManager = JavaClass("android.net.ConnectivityManager")
NetworkCapabilities = JavaClass("android.net.NetworkCapabilities")
PowerManager = JavaClass("android.os.PowerManager")
SettingsSystem = JavaClass("android.provider.Settings$System")
ActivityManager = JavaClass("android.app.ActivityManager")
MemoryInfo = JavaClass("android.app.ActivityManager$MemoryInfo")
SystemClock = JavaClass("android.os.SystemClock")
VibrationEffect = JavaClass("android.os.VibrationEffect")

_AUDIO_STREAMS = {
    "music": "STREAM_MUSIC",
    "ring": "STREAM_RING",
    "alarm": "STREAM_ALARM",
    "notification": "STREAM_NOTIFICATION",
    "call": "STREAM_VOICE_CALL",
    "system": "STREAM_SYSTEM",
}


def manufacturer() -> str:
    return str(Build.MANUFACTURER)


def brand() -> str:
    return str(Build.BRAND)


def model() -> str:
    return str(Build.MODEL)


def device() -> str:
    return str(Build.DEVICE)


def product() -> str:
    return str(Build.PRODUCT)


def sdk_int() -> int:
    return int(BuildVersion.SDK_INT)


def android_release() -> str:
    return str(BuildVersion.RELEASE)


def package_name() -> str:
    return android.package_name()


def app_label() -> str:
    ctx = android.context(False)
    pm = ctx.getPackageManager()
    info = pm.getApplicationInfo(ctx.getPackageName(), 0)
    return str(pm.getApplicationLabel(info))


def screen_size() -> tuple[int, int]:
    metrics = android.context().getResources().getDisplayMetrics()
    return int(metrics.widthPixels), int(metrics.heightPixels)


def density() -> float:
    return float(android.context().getResources().getDisplayMetrics().density)


def dp(value: float) -> int:
    return int(float(value) * density() + 0.5)


def battery_level(default: int = -1) -> int:
    ctx = android.context(False)
    intent = ctx.registerReceiver(None, JavaClass("android.content.IntentFilter")(Intent.ACTION_BATTERY_CHANGED))
    if intent is None:
        return default
    level = int(intent.getIntExtra(BatteryManager.EXTRA_LEVEL, default))
    scale = int(intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100))
    if scale <= 0 or level < 0:
        return default
    return int(level * 100 / scale)


def is_charging() -> bool:
    ctx = android.context(False)
    intent = ctx.registerReceiver(None, JavaClass("android.content.IntentFilter")(Intent.ACTION_BATTERY_CHANGED))
    if intent is None:
        return False
    status = int(intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1))
    return status in (int(BatteryManager.BATTERY_STATUS_CHARGING), int(BatteryManager.BATTERY_STATUS_FULL))


def locale() -> str:
    return str(Locale.getDefault().toLanguageTag())


def screen_on() -> bool:
    """Return whether the screen is currently interactive (on)."""
    pm = android.context(False).getSystemService(android.Context.POWER_SERVICE)
    if pm is None:
        return False
    return bool(pm.isInteractive())


def orientation() -> str:
    """Return the current display orientation: 'portrait' or 'landscape'."""
    config = android.context(False).getResources().getConfiguration()
    if int(config.orientation) == int(Configuration.ORIENTATION_LANDSCAPE):
        return "landscape"
    return "portrait"


def _audio_manager():
    am = android.context(False).getSystemService(android.Context.AUDIO_SERVICE)
    if am is None:
        raise RuntimeError("AudioManager unavailable")
    return am


def _audio_stream_id(stream) -> int:
    if isinstance(stream, int):
        return stream
    key = str(stream).strip().lower()
    attr = _AUDIO_STREAMS.get(key)
    if attr is None:
        raise ValueError(
            "unknown audio stream %r (expected one of: %s)"
            % (stream, ", ".join(sorted(_AUDIO_STREAMS)))
        )
    return int(getattr(AudioManager, attr))


def volume(stream="music") -> int:
    """Return the current volume index for an audio stream."""
    am = _audio_manager()
    return int(am.getStreamVolume(_audio_stream_id(stream)))


def max_volume(stream="music") -> int:
    """Return the maximum volume index for an audio stream."""
    am = _audio_manager()
    return int(am.getStreamMaxVolume(_audio_stream_id(stream)))


def set_volume(value: int, stream="music", show_ui: bool = False) -> int:
    """Set a stream's volume index (clamped) and return the resulting index."""
    am = _audio_manager()
    sid = _audio_stream_id(stream)
    maximum = int(am.getStreamMaxVolume(sid))
    index = max(0, min(maximum, int(value)))
    flags = int(AudioManager.FLAG_SHOW_UI) if show_ui else 0
    am.setStreamVolume(sid, index, flags)
    return int(am.getStreamVolume(sid))


def vibrate(milliseconds: int = 100) -> bool:
    """Vibrate for the given duration (1..5000 ms). Returns False without a vibrator."""
    ms = int(milliseconds)
    if ms <= 0:
        raise ValueError("milliseconds must be > 0")
    ms = min(ms, 5000)
    vibrator = android.context(False).getSystemService(android.Context.VIBRATOR_SERVICE)
    if vibrator is None:
        return False
    if sdk_int() >= 26:
        vibrator.vibrate(
            VibrationEffect.createOneShot(
                jlong(ms), int(VibrationEffect.DEFAULT_AMPLITUDE)
            )
        )
    else:
        vibrator.vibrate(jlong(ms))
    return True


def can_write_settings() -> bool:
    """Return whether this app can modify system settings (e.g. brightness)."""
    return bool(SettingsSystem.canWrite(android.context(False)))


def _brightness_setting(name: str, default: int) -> int:
    try:
        res = android.context(False).getResources()
        rid = res.getIdentifier(name, "integer", "android")
        if rid:
            return int(res.getInteger(rid))
    except Exception:
        return default
    return default


def brightness_range() -> tuple[int, int]:
    """Return the device's supported (minimum, maximum) system brightness values."""
    lo = _brightness_setting("config_screenBrightnessSettingMinimum", 0)
    hi = _brightness_setting("config_screenBrightnessSettingMaximum", 255)
    if hi <= lo:
        lo, hi = 0, 255
    return lo, hi


def brightness() -> int:
    """Return the raw system screen brightness value (see brightness_range())."""
    resolver = android.context(False).getContentResolver()
    return int(SettingsSystem.getInt(resolver, SettingsSystem.SCREEN_BRIGHTNESS, 0))


def set_brightness(value: int, auto: bool | None = None) -> bool:
    """Set screen brightness, clamped to brightness_range(); auto=None keeps auto mode untouched.

    Returns False when the app lacks WRITE_SETTINGS permission.
    """
    if not can_write_settings():
        return False
    resolver = android.context(False).getContentResolver()
    lo, hi = brightness_range()
    level = max(lo, min(hi, int(value)))
    SettingsSystem.putInt(resolver, SettingsSystem.SCREEN_BRIGHTNESS, level)
    if auto is not None:
        mode = int(
            SettingsSystem.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
            if bool(auto)
            else SettingsSystem.SCREEN_BRIGHTNESS_MODE_MANUAL
        )
        SettingsSystem.putInt(resolver, SettingsSystem.SCREEN_BRIGHTNESS_MODE, mode)
    return True


def _network_capabilities():
    cm = android.context(False).getSystemService(android.Context.CONNECTIVITY_SERVICE)
    if cm is None:
        return None
    network = cm.getActiveNetwork()
    if network is None:
        return None
    return cm.getNetworkCapabilities(network)


def is_online() -> bool:
    """Return whether the active network has internet capability."""
    caps = _network_capabilities()
    if caps is None:
        return False
    return bool(caps.hasCapability(int(NetworkCapabilities.NET_CAPABILITY_INTERNET)))


def network_type() -> str:
    """Return 'wifi', 'cellular', 'ethernet', 'vpn', 'other' or 'none'."""
    caps = _network_capabilities()
    if caps is None:
        return "none"
    if caps.hasTransport(int(NetworkCapabilities.TRANSPORT_VPN)):
        return "vpn"
    if caps.hasTransport(int(NetworkCapabilities.TRANSPORT_WIFI)):
        return "wifi"
    if caps.hasTransport(int(NetworkCapabilities.TRANSPORT_CELLULAR)):
        return "cellular"
    if caps.hasTransport(int(NetworkCapabilities.TRANSPORT_ETHERNET)):
        return "ethernet"
    if caps.hasTransport(int(NetworkCapabilities.TRANSPORT_BLUETOOTH)):
        return "other"
    return "other"


def memory_info() -> dict:
    """Return app device memory information in MB."""
    am = android.context(False).getSystemService(android.Context.ACTIVITY_SERVICE)
    if am is None:
        return {"total_mb": 0, "avail_mb": 0, "threshold_mb": 0, "low_memory": True}
    info_obj = MemoryInfo()
    am.getMemoryInfo(info_obj)
    unit = 1024 * 1024
    return {
        "total_mb": int(info_obj.totalMem) // unit,
        "avail_mb": int(info_obj.availMem) // unit,
        "threshold_mb": int(info_obj.threshold) // unit,
        "low_memory": bool(info_obj.lowMemory),
    }


def uptime_ms() -> int:
    """Return milliseconds since boot (including deep sleep)."""
    return int(SystemClock.elapsedRealtime())


def info() -> dict:
    return {
        "manufacturer": manufacturer(),
        "brand": brand(),
        "model": model(),
        "device": device(),
        "product": product(),
        "android": android_release(),
        "sdk": sdk_int(),
        "package": package_name(),
        "label": app_label(),
        "screen": screen_size(),
        "density": density(),
        "battery": battery_level(),
        "charging": is_charging(),
        "locale": locale(),
        "screen_on": screen_on(),
        "orientation": orientation(),
        "online": is_online(),
        "network": network_type(),
        "volume": volume(),
    }
