"""MCP Stdio Transport

通过子进程 stdin/stdout 与 MCP Server 通信。
每行一个 JSON-RPC 消息（换行符分隔的 JSON）。
"""

import subprocess
import threading
import queue
import time
import sys
from typing import Optional, List
from .client import MCPTransport
from wumin.util import resources as _resources


class StdioTransport(MCPTransport):
    """stdio 传输层

    Args:
        command: 启动 MCP Server 的命令行，如 ["python", "-m", "mcp_server"]
        env: 可选的环境变量 dict
        cwd: 可选的工作目录
    """

    def __init__(self, command: List[str], env: dict = None, cwd: str = None):
        self.command = command
        self.env = env
        self.cwd = cwd
        self._process: Optional[subprocess.Popen] = None
        self._connected = False
        self._receive_queue = queue.Queue()
        self._reader_thread: Optional[threading.Thread] = None
        self._stderr_thread: Optional[threading.Thread] = None
        self._running = False
        self._exit_unregister = None

    def connect(self) -> bool:
        """启动子进程并建立 stdin/stdout 通信"""
        if self._connected:
            return True

        _resources._check_open()
        try:
            self._process = subprocess.Popen(
                self.command,
                stdin=subprocess.PIPE,
                stdout=subprocess.PIPE,
                stderr=subprocess.PIPE,
                text=False,   # 必须用 bytes 模式，避免 Android 系统编码（非 UTF-8）导致中文乱码
                env=self.env,
                cwd=self.cwd,
            )

            self._connected = True
            self._running = True

            # 启动读取线程
            self._reader_thread = threading.Thread(
                target=self._read_loop, daemon=True, name="mcp-stdio-reader"
            )
            self._reader_thread.start()

            # 启动 stderr 读取线程（用于日志）
            self._stderr_thread = threading.Thread(
                target=self._read_stderr, daemon=True, name="mcp-stdio-stderr"
            )
            self._stderr_thread.start()
            if self._exit_unregister is None:
                self._exit_unregister = _resources._auto_kind("transport", self.disconnect)

            return True

        except BaseException as e:
            self.disconnect()
            if not isinstance(e, Exception):
                raise
            print(f"[MCP Stdio] 启动失败: {e}", flush=True)
            return False

    def disconnect(self):
        """终止子进程"""
        self._running = False
        self._connected = False
        unregister = self._exit_unregister
        self._exit_unregister = None
        if unregister is not None:
            try:
                unregister()
            except Exception:
                pass

        process = self._process
        self._process = None
        if process:
            try:
                process.stdin.close()
            except Exception:
                pass
            try:
                process.terminate()
            except Exception:
                pass
            try:
                process.wait(timeout=5)
            except subprocess.TimeoutExpired:
                try:
                    process.kill()
                    process.wait(timeout=1)
                except Exception:
                    pass

        for thread in (self._reader_thread, self._stderr_thread):
            if (
                thread
                and thread.is_alive()
                and thread is not threading.current_thread()
            ):
                thread.join(timeout=2)

    def send(self, message: str):
        """向子进程 stdin 写入消息"""
        if not self._process or self._process.stdin.closed:
            raise RuntimeError("MCP stdio 连接未建立或已断开")

        try:
            self._process.stdin.write((message + "\n").encode("utf-8"))
            self._process.stdin.flush()
        except (BrokenPipeError, OSError) as e:
            self._connected = False
            raise RuntimeError(f"MCP stdio 写入失败: {e}")

    def receive(self, timeout_ms: int = 30000) -> Optional[str]:
        """从接收队列中获取一条消息"""
        try:
            return self._receive_queue.get(timeout=timeout_ms / 1000.0)
        except queue.Empty:
            return None

    @property
    def is_connected(self) -> bool:
        return self._connected and self._process is not None and self._process.poll() is None

    # ── 内部 ──────────────────────────────────────────────────

    def _read_loop(self):
        """从子进程 stdout 持续读取消息"""
        while self._running and self._process and self._process.stdout:
            try:
                line_bytes = self._process.stdout.readline()
                if not line_bytes:
                    # EOF — 进程已退出
                    break
                line = line_bytes.decode("utf-8", errors="replace").strip()
                if line:
                    self._receive_queue.put(line)
            except (ValueError, OSError):
                break
            except Exception as e:
                print(f"[MCP Stdio] 读取异常: {e}", flush=True)
                break

        self._connected = False

    def _read_stderr(self):
        """读取 stderr 输出（用于调试日志）"""
        while self._running and self._process and self._process.stderr:
            try:
                line_bytes = self._process.stderr.readline()
                if not line_bytes:
                    break
                line = line_bytes.decode("utf-8", errors="replace").rstrip()
                print(f"[MCP Server stderr] {line}", flush=True)
            except Exception:
                break
