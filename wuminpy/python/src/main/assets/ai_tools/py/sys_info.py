# -*- coding: utf-8 -*-
from wumin.bridge import JavaClass as _JC
import os
import datetime


def run(**kwargs):
    """获取设备完整系统信息"""
    info = {}

    # 设备基本信息
    try:
        Build = _JC("android.os.Build")
        BuildVersion = _JC("android.os.Build$VERSION")
        info["型号"] = str(Build.MODEL or "?")
        info["制造商"] = str(Build.MANUFACTURER or "?")
        info["Android"] = str(BuildVersion.RELEASE or "?")
        info["SDK"] = str(BuildVersion.SDK_INT) if BuildVersion.SDK_INT else "?"
        info["代号"] = str(Build.DEVICE or "?")
    except Exception:
        pass

    # 电量
    try:
        ctx = _JC("android.app.ActivityThread").currentApplication()
        f = _JC("android.content.IntentFilter")("android.intent.action.BATTERY_CHANGED")
        i = ctx.registerReceiver(None, f)
        if i:
            lv = i.getIntExtra("level", -1)
            sc = i.getIntExtra("scale", 100)
            pct = int(lv * 100 / sc) if sc > 0 else -1
            info["电量"] = f"{pct}%" if pct >= 0 else "?"
            sm = {2: "充电中", 3: "未充电", 5: "已充满"}
            info["充电"] = sm.get(i.getIntExtra("status", -1), "?")
    except Exception:
        pass

    # 内存
    try:
        with open("/proc/meminfo") as f:
            for line in f:
                if "MemTotal" in line:
                    info["总内存"] = f"{int(line.split()[1]) // 1024} MB"
                elif "MemAvailable" in line:
                    info["可用内存"] = f"{int(line.split()[1]) // 1024} MB"
                    break
    except Exception:
        pass

    # 存储
    try:
        s = os.statvfs("/sdcard")
        info["存储总量"] = f"{s.f_frsize * s.f_blocks // 1048576} MB"
        info["存储可用"] = f"{s.f_frsize * s.f_bavail // 1048576} MB"
    except Exception:
        pass

    # 时间
    try:
        info["当前时间"] = datetime.datetime.now().strftime("%Y-%m-%d %H:%M:%S")
    except Exception:
        pass

    return "\n".join(f"  {k}: {v}" for k, v in info.items())
