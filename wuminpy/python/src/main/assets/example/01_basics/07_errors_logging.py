"""Structured logging and safe exception reporting."""

import json
import sys
import time


def log(level, message, **extra):
    payload = {"level": level, "message": message, "ts": int(time.time()), **extra}
    print(json.dumps(payload, ensure_ascii=False), flush=True)


def risky_divide(a, b):
    return a / b


def main():
    log("info", "starting example", argv=sys.argv)
    for pair in [(10, 2), (3, 0), (9, 3)]:
        try:
            log("info", "divide", pair=pair, result=risky_divide(*pair))
        except Exception as exc:
            log(
                "error",
                "operation skipped",
                pair=pair,
                error_type=type(exc).__name__,
                error=str(exc),
            )
    log("info", "finished")
    print("ERRORS_LOGGING_OK", flush=True)


main()
