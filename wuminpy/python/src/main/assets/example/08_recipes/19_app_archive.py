# -*- coding: utf-8 -*-
"""配方：批量拉起应用并截图归档（做界面素材/巡检）。"""
import os
import shutil
import time
from datetime import datetime

import wumin.util.adapt as adapt
from wumin.util.intent import launch_package

PACKAGES = {
    "com.wumin.wuminpy": "WuminPy",
    "com.tencent.mm": "微信",
}
OUT_DIR = "/sdcard/PYScripts/app_shots"


def main():
    os.makedirs(OUT_DIR, exist_ok=True)
    for pkg, name in PACKAGES.items():
        launch_package(pkg)
        time.sleep(3)
        shot = adapt.screenshot()
        dest = os.path.join(
            OUT_DIR, "%s_%s.png" % (name, datetime.now().strftime("%H%M%S")))
        try:
            shutil.copyfile(shot, dest)
        except Exception:
            dest = shot
        print(name, "->", dest)
    print("归档完成:", OUT_DIR)


if __name__ == "__main__":
    main()
