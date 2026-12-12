"""Check the modern auto inspector package import."""

try:
    import wumin_auto_inspector as inspector

    print("inspector package:", inspector.__file__, flush=True)
    print("AUTO_INSPECTOR_PACKAGE_OK", flush=True)
except Exception as exc:
    print("AUTO_INSPECTOR_PACKAGE_FAILED:", repr(exc), flush=True)
