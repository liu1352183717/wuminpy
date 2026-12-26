"""APK loading pattern for wumin.util.loader.

Place an APK next to this script as `demo.apk`, then run this example. The script
prints metadata and shows how to load a class. It exits cleanly when the APK is
not present.
"""

from pathlib import Path

from wumin.util import loader


def main():
    loader.set_script_dir(__file__)
    apk = Path(__file__).with_name("demo.apk")
    if not apk.exists():
        print("demo.apk not found. Put an APK beside this script to test loading.", flush=True)
        return

    info = loader.get_apk_info(str(apk))
    print("apk info:", info, flush=True)
    cl = loader.load_apk(str(apk))
    print("class loader:", cl, flush=True)
    print("first classes:", cl.list_classes()[:20], flush=True)
    print("CALL_APK_DEMO_OK", flush=True)


main()
