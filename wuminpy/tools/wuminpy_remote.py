#!/usr/bin/env python3
"""Small command-line client for the WuminPy debug remote bridge.

The app exposes the existing VSCode debug server on 127.0.0.1:8080 in debug
builds. This client can either connect directly or create an ADB forward first.
"""

from __future__ import annotations

import argparse
import base64
import json
import socket
import subprocess
import sys
import time
import uuid
from typing import Any


DEFAULT_HOST = "127.0.0.1"
DEFAULT_PORT = 8080
DEFAULT_PACKAGE = "com.wumin.wuminpy"
DEFAULT_ACTIVITY = "com.wumin.wuminpy.MainActivity"


def run_adb(args: list[str]) -> None:
    cmd = ["adb"] + args
    completed = subprocess.run(cmd, capture_output=True, text=True)
    if completed.returncode != 0:
        raise RuntimeError(
            "adb command failed: "
            + " ".join(cmd)
            + "\n"
            + completed.stderr.strip()
        )


def ensure_app(serial: str | None) -> None:
    device: list[str] = []
    if serial:
        device = ["-s", serial]
    component = f"{DEFAULT_PACKAGE}/{DEFAULT_ACTIVITY}"
    run_adb(device + ["shell", "am", "start", "-n", component])


def adb_forward(serial: str | None, port: int) -> None:
    device: list[str] = []
    if serial:
        device = ["-s", serial]
    run_adb(device + ["forward", f"tcp:{port}", f"tcp:{port}"])


class RemoteClient:
    def __init__(self, host: str, port: int, token: str | None = None) -> None:
        self.host = host
        self.port = port
        self.token = token
        self.sock: socket.socket | None = None
        self.reader = None

    def connect(self) -> None:
        last_error: Exception | None = None
        for attempt in range(6):
            if attempt:
                time.sleep(1)
            try:
                self.sock = socket.create_connection((self.host, self.port), timeout=8)
                self.sock.settimeout(15)
                self.reader = self.sock.makefile("r", encoding="utf-8", newline="\n")
                if self.token:
                    self._write_line({"token": self.token})
                handshake = self._read_json()
                if handshake.get("type") != "handshake" or handshake.get("status") != "ok":
                    raise RuntimeError(f"bad handshake: {handshake}")
                return
            except Exception as exc:
                last_error = exc
                self.close()
        raise RuntimeError(f"unable to connect after retries: {last_error}")

    def close(self) -> None:
        if self.reader:
            try:
                self.reader.close()
            except Exception:
                pass
        if self.sock:
            try:
                self.sock.close()
            except Exception:
                pass

    def _write_line(self, payload: dict[str, Any]) -> None:
        if not self.sock:
            raise RuntimeError("not connected")
        data = (json.dumps(payload, ensure_ascii=True) + "\n").encode("utf-8")
        self.sock.sendall(data)

    def _read_line(self) -> str:
        if not self.reader:
            raise RuntimeError("not connected")
        line = self.reader.readline()
        if not line:
            raise EOFError("remote closed connection")
        return line.strip()

    def _read_json(self) -> dict[str, Any]:
        line = self._read_line()
        if not line:
            raise RuntimeError("empty remote response")
        return json.loads(line)

    def invoke(self, command: str, params: dict[str, Any] | None = None) -> dict[str, Any]:
        request_id = uuid.uuid4().hex
        payload: dict[str, Any] = {
            "action": "invoke",
            "request_id": request_id,
            "params": {"command": command},
        }
        if params:
            payload["params"].update(params)
        self._write_line(payload)
        while True:
            message = self._read_json()
            if (
                message.get("type") == "invoke_result"
                and message.get("request_id") == request_id
            ):
                return message

    def read_for(self, seconds: float) -> list[dict[str, Any]]:
        if not self.reader or not self.sock:
            raise RuntimeError("not connected")
        self.sock.settimeout(0.4)
        deadline = time.time() + max(0.1, seconds)
        messages: list[dict[str, Any]] = []
        try:
            while time.time() < deadline:
                try:
                    line = self.reader.readline()
                except (socket.timeout, OSError) as exc:
                    text = str(exc).lower()
                    if "timed out" in text:
                        break
                    raise
                if not line:
                    break
                if not line.strip():
                    continue
                messages.append(json.loads(line))
        finally:
            self.sock.settimeout(15)
        return messages


def make_client(args: argparse.Namespace) -> RemoteClient:
    if not args.no_adb_forward:
        adb_forward(args.serial, args.port)
    if args.launch_app:
        ensure_app(args.serial)
    return RemoteClient(args.host, args.port, args.token)


def print_result(message: dict[str, Any]) -> None:
    print(json.dumps(message, ensure_ascii=True, indent=2))


def command_ping(client: RemoteClient, args: argparse.Namespace) -> None:
    print_result(client.invoke("ping"))


def command_list(client: RemoteClient, args: argparse.Namespace) -> None:
    print_result(client.invoke("list_scripts"))


def command_list_examples(client: RemoteClient, args: argparse.Namespace) -> None:
    print_result(client.invoke("list_builtin_examples"))


def command_device(client: RemoteClient, args: argparse.Namespace) -> None:
    print_result(client.invoke("device_info"))


def command_logs(client: RemoteClient, args: argparse.Namespace) -> None:
    print_result(client.invoke("script_logs", {"lines": args.lines}))


def command_search_logs(client: RemoteClient, args: argparse.Namespace) -> None:
    print_result(client.invoke("search_script_logs", {"text": args.text, "lines": args.lines}))


def command_running(client: RemoteClient, args: argparse.Namespace) -> None:
    print_result(client.invoke("list_running_scripts"))


def command_stop(client: RemoteClient, args: argparse.Namespace) -> None:
    print_result(client.invoke("stop_script", {"script_id": args.script_id}))


def command_stop_all(client: RemoteClient, args: argparse.Namespace) -> None:
    print_result(client.invoke("stop_all_scripts"))


def command_run(client: RemoteClient, args: argparse.Namespace) -> None:
    print_result(client.invoke("run_script", {"script": args.script}))
    print_follow_up(client, args.wait)


def command_debug(client: RemoteClient, args: argparse.Namespace) -> None:
    print_result(client.invoke("debug_script", {"script": args.script}))
    print_follow_up(client, args.wait)


def print_follow_up(client: RemoteClient, seconds: float) -> None:
    if seconds <= 0:
        return
    for message in client.read_for(seconds):
        if message.get("type") in {"log", "command", "crash"}:
            print(json.dumps(message, ensure_ascii=True))


def command_push(client: RemoteClient, args: argparse.Namespace) -> None:
    with open(args.local, "rb") as handle:
        content = base64.b64encode(handle.read()).decode("ascii")
    print_result(client.invoke("push_file", {"path": args.remote, "content": content}))


def command_ui_tree(client: RemoteClient, args: argparse.Namespace) -> None:
    message = client.invoke("dump_ui_tree")
    if args.file:
        with open(args.file, "w", encoding="utf-8") as handle:
            json.dump(message, handle, ensure_ascii=False, indent=2)
        print(json.dumps({"ok": message.get("ok"), "file": args.file}, ensure_ascii=True))
    else:
        print_result(message)


def command_click(client: RemoteClient, args: argparse.Namespace) -> None:
    print_result(client.invoke("gesture_click", {"x": args.x, "y": args.y}))


def command_swipe(client: RemoteClient, args: argparse.Namespace) -> None:
    print_result(
        client.invoke(
            "gesture_swipe",
            {
                "startX": args.x1,
                "startY": args.y1,
                "endX": args.x2,
                "endY": args.y2,
                "duration": args.duration,
            },
        )
    )


def command_back(client: RemoteClient, args: argparse.Namespace) -> None:
    print_result(client.invoke("gesture_back"))


def command_screen_request(client: RemoteClient, args: argparse.Namespace) -> None:
    print_result(client.invoke("request_screen"))


def command_screen_stop(client: RemoteClient, args: argparse.Namespace) -> None:
    print_result(client.invoke("stop_screen"))


def command_terminal_start(client: RemoteClient, args: argparse.Namespace) -> None:
    print_result(client.invoke("start_terminal"))


def command_terminal_stop(client: RemoteClient, args: argparse.Namespace) -> None:
    print_result(client.invoke("stop_terminal"))


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description="WuminPy remote test client")
    parser.add_argument("--host", default=DEFAULT_HOST)
    parser.add_argument("--port", type=int, default=DEFAULT_PORT)
    parser.add_argument("--serial", help="ADB serial for multi-device hosts")
    parser.add_argument("--token", help="LAN mode token")
    parser.add_argument("--no-adb-forward", action="store_true", help="do not run adb forward")
    parser.add_argument("--launch-app", action="store_true", help="launch WuminPy before connecting")

    sub = parser.add_subparsers(dest="command", required=True)

    sub.add_parser("ping", help="check remote bridge")
    sub.add_parser("list", help="list .py scripts")
    sub.add_parser("list-examples", help="list built-in app examples")
    sub.add_parser("device", help="show device info")

    logs = sub.add_parser("logs", help="show script log tail")
    logs.add_argument("--lines", type=int, default=200)

    search_logs = sub.add_parser("search-logs", help="search script logs")
    search_logs.add_argument("--text", required=True)
    search_logs.add_argument("--lines", type=int, default=1000)

    sub.add_parser("running", help="list running scripts")

    stop = sub.add_parser("stop", help="stop one running script")
    stop.add_argument("script_id")

    sub.add_parser("stop-all", help="stop all running scripts")

    run = sub.add_parser("run", help="run a script by remote path")
    run.add_argument("script")
    run.add_argument("--wait", type=float, default=3.0, help="seconds to capture remote logs")

    debug = sub.add_parser("debug", help="debug a script by remote path")
    debug.add_argument("script")
    debug.add_argument("--wait", type=float, default=3.0, help="seconds to capture remote logs")

    push = sub.add_parser("push", help="push a local Python file")
    push.add_argument("local")
    push.add_argument("remote")

    tree = sub.add_parser("ui-tree", help="dump current UI accessibility tree")
    tree.add_argument("--file", help="optional output file for raw JSON")

    click = sub.add_parser("click", help="accessibility click")
    click.add_argument("x", type=int)
    click.add_argument("y", type=int)

    swipe = sub.add_parser("swipe", help="accessibility swipe")
    swipe.add_argument("x1", type=int)
    swipe.add_argument("y1", type=int)
    swipe.add_argument("x2", type=int)
    swipe.add_argument("y2", type=int)
    swipe.add_argument("duration", nargs="?", type=int, default=300)

    sub.add_parser("back", help="accessibility back")
    sub.add_parser("screen-request", help="request screen capture")
    sub.add_parser("screen-stop", help="stop screen capture")
    sub.add_parser("terminal-start", help="start remote terminal")
    sub.add_parser("terminal-stop", help="stop remote terminal")
    return parser


def main() -> int:
    parser = build_parser()
    args = parser.parse_args()
    commands = {
        "ping": command_ping,
        "list": command_list,
        "list-examples": command_list_examples,
        "device": command_device,
        "logs": command_logs,
        "search-logs": command_search_logs,
        "running": command_running,
        "stop": command_stop,
        "stop-all": command_stop_all,
        "run": command_run,
        "debug": command_debug,
        "push": command_push,
        "ui-tree": command_ui_tree,
        "click": command_click,
        "swipe": command_swipe,
        "back": command_back,
        "screen-request": command_screen_request,
        "screen-stop": command_screen_stop,
        "terminal-start": command_terminal_start,
        "terminal-stop": command_terminal_stop,
    }
    client = make_client(args)
    try:
        client.connect()
        commands[args.command](client, args)
        return 0
    except Exception as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 1
    finally:
        client.close()


if __name__ == "__main__":
    raise SystemExit(main())
