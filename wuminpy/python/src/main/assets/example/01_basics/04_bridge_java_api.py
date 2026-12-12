"""Direct Java bridge and dynamic Java import examples."""

from wumin.bridge import JavaClass


def direct_bridge():
    Build = JavaClass("android.os.Build")
    Version = JavaClass("android.os.Build$VERSION")
    Locale = JavaClass("java.util.Locale")
    UUID = JavaClass("java.util.UUID")

    print("manufacturer:", Build.MANUFACTURER, flush=True)
    print("model:", Build.MODEL, flush=True)
    print("sdk:", Version.SDK_INT, flush=True)
    print("locale:", Locale.getDefault().toString(), flush=True)
    print("uuid:", UUID.randomUUID().toString(), flush=True)


def dynamic_import_hook():
    try:
        import wumin.java_imports

        wumin.java_imports.install()
        from java.lang import System
        from android.os import Build

        print("timeMillis:", System.currentTimeMillis(), flush=True)
        print("brand via import hook:", Build.BRAND, flush=True)
    except Exception as exc:
        print("dynamic import hook skipped:", repr(exc), flush=True)


direct_bridge()
dynamic_import_hook()
print("BRIDGE_JAVA_API_OK", flush=True)
