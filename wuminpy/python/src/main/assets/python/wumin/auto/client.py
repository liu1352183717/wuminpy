import json
import logging
import socket
import time

from wumin.util.context import show_toast


logging.basicConfig(level=logging.INFO, format="%(asctime)s - [wumin.auto] - %(message)s")


class AccessibilityUnavailable(RuntimeError):
    pass


class IpcClient:
    """Small LocalSocket client for the Java accessibility service.

    The connection is lazy so importing wumin.auto is safe even when the
    accessibility service is disabled. Commands raise AccessibilityUnavailable
    with an actionable message when the service is not ready.
    """

    def __init__(self, socket_name="\0com.wumin.automation.ipc"):
        self.socket_name = socket_name
        self.sock = None

    def connect(self):
        if self.sock is not None:
            return True
        try:
            sock = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
            sock.connect(self.socket_name)
            self.sock = sock
            return True
        except Exception as exc:
            self.sock = None
            raise AccessibilityUnavailable(
                "wumin.auto 无障碍服务未连接。请在系统无障碍设置中启用 WuminPy 服务后重试。"
            ) from exc

    def is_connected(self):
        try:
            self.connect()
            return True
        except AccessibilityUnavailable:
            return False

    def close(self):
        if self.sock is not None:
            try:
                self.sock.close()
            except Exception:
                pass
        self.sock = None

    def send_cmd(self, cmd_dict):
        self.connect()
        msg = json.dumps(cmd_dict, ensure_ascii=False) + "\n"
        try:
            self.sock.sendall(msg.encode("utf-8"))
            response_data = b""
            while True:
                chunk = self.sock.recv(4096)
                if not chunk:
                    break
                response_data += chunk
                if b"\n" in chunk:
                    break
            if not response_data:
                raise ConnectionError("empty response from accessibility service")
            return json.loads(response_data.decode("utf-8").strip())
        except Exception:
            self.close()
            raise

    def delay(self, delay_ms):
        if delay_ms > 0:
            time.sleep(delay_ms / 1000.0)


client = IpcClient()


def is_service_ready():
    return client.is_connected()


def require_service():
    try:
        client.connect()
        return True
    except AccessibilityUnavailable:
        show_toast("请先启用 WuminPy 无障碍服务")
        try:
            from wumin.util.android import open_accessibility_settings
            open_accessibility_settings()
        except Exception:
            pass
        raise
