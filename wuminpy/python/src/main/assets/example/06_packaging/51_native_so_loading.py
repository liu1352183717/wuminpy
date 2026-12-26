"""Native library loading pattern for optional NCNN-style libraries."""

from wumin.util import loader


def main():
    for name in ["ncnn", "opencv_java4"]:
        try:
            loader.load_so_by_name(name)
            print("loaded:", name, flush=True)
        except Exception as exc:
            detail = str(exc).splitlines()[0] if str(exc) else type(exc).__name__
            print("optional library not loaded:", name, detail, flush=True)
    print("TEST_NCNN_PATTERN_OK", flush=True)


main()
