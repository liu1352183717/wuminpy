"""常驻 OCR 工作进程：stdin/stdout JSON 行协议，模型只加载一次。

请求：{"cmd":"ocr","path":"...","args":{"upright":true}}
响应：{"ok":true,"result":{...}} 或 {"ok":false,"error":"..."}
"""
import json
import sys


def main():
    import wumin.ocr
    for line in sys.stdin:
        line = line.strip()
        if not line:
            continue
        try:
            req = json.loads(line)
        except Exception:
            continue
        cmd = req.get("cmd")
        if cmd == "exit":
            break
        try:
            if cmd == "ocr":
                result = wumin.ocr.ocr_image(req["path"], **req.get("args", {}))
                out = {"ok": True, "result": result}
            elif cmd == "ping":
                out = {"ok": True}
            else:
                out = {"ok": False, "error": "unknown cmd: %s" % cmd}
        except Exception as exc:
            out = {"ok": False, "error": "%s: %s" % (type(exc).__name__, exc)}
        sys.stdout.write(json.dumps(out, ensure_ascii=False) + "\n")
        sys.stdout.flush()


if __name__ == "__main__":
    main()
