"""Legacy inspector compatibility check."""

try:
    import wumin_auto.inspector as inspector

    print("unexpected legacy route resolved to:", inspector.__file__, flush=True)
    print("AUTO_LEGACY_INSPECTOR_FAILED", flush=True)
except ImportError as exc:
    print("legacy inspector blocked as expected:", exc, flush=True)
    print("AUTO_LEGACY_INSPECTOR_OK", flush=True)
except Exception as exc:
    print("AUTO_LEGACY_INSPECTOR_FAILED:", repr(exc), flush=True)
