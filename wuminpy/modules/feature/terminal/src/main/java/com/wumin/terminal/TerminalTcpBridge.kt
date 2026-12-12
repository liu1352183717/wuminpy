package com.wumin.terminal

import com.wumin.terminal.TerminalByteSink
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.concurrent.thread

object TerminalTcpBridge {
    private var serverSocket: ServerSocket? = null
    private val clients = CopyOnWriteArrayList<Socket>()

    // 动态绑定当前的 TerminalSession
    var terminalSession: TerminalByteSink? = null

    // 专属单线程池，防止 NetworkOnMainThreadException 并保证终端字符顺序输出
    private val broadcastExecutor = Executors.newSingleThreadExecutor()

    /**
     * 启动 TCP 桥接。
     * @param loopbackOnly true 时只监听 127.0.0.1（ADB 模式，配合 adb forward），
     *                     避免同一 Wi-Fi 下任何人都能拿到 shell。
     */
    fun startServer(port: Int = 8083, loopbackOnly: Boolean = true) {
        if (serverSocket != null) return
        thread {
            try {
                val bindAddr = if (loopbackOnly) java.net.InetAddress.getByName("127.0.0.1") else null
                serverSocket = if (bindAddr != null) ServerSocket(port, 50, bindAddr) else ServerSocket(port)
                while (true) {
                    val client = serverSocket!!.accept()
                    clients.add(client)

                    // 为每个 VS Code 终端开辟接收线程
                    thread {
                        val input = client.getInputStream()
                        val buffer = ByteArray(1024)
                        var len: Int
                        try {
                            while (input.read(buffer).also { len = it } != -1) {
                                // 🌟 核心：将 VS Code 敲击的键盘原始字节，直接灌入手机 Shell
                                terminalSession?.write(buffer, 0, len)
                            }
                        } catch (e: Exception) {
                            clients.remove(client)
                        }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    // 🌟 核心镜像器：将手机 Shell 吐出的画面字节，异步广播给所有连入的 VS Code
    fun broadcastToVSCode(buffer: ByteArray, offset: Int, length: Int) {
        if (clients.isEmpty()) return

        // 必须深拷贝数据，防止主线程的缓冲区复用导致数据被覆盖
        val dataCopy = buffer.copyOfRange(offset, offset + length)

        broadcastExecutor.execute {
            for (client in clients) {
                try {
                    val out = client.getOutputStream()
                    out.write(dataCopy)
                    out.flush()
                } catch (e: Exception) {
                    clients.remove(client)
                }
            }
        }
    }

    // 🌟 新增：安全停止 8083 端口监听并释放连接
    fun stopServer() {
        try {
            serverSocket?.close()
            serverSocket = null

            for (client in clients) {
                try { client.close() } catch (e: Exception) {}
            }
            clients.clear()
            terminalSession = null
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}
