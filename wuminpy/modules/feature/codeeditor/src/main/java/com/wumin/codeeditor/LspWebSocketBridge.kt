package com.wumin.codeeditor

import com.wumin.logger.AppLog
import org.java_websocket.WebSocket
import org.java_websocket.handshake.ClientHandshake
import org.java_websocket.server.WebSocketServer
import java.io.BufferedInputStream
import java.io.OutputStream
import java.lang.StringBuilder
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets

/**
 * WebSocket → TCP LSP 桥接层。
 * 接受 WebView (WebSocket) 连接，转发到 pylsp (TCP, Content-Length 帧格式)。
 */
class LspWebSocketBridge(
    private val wsPort: Int,
    private val tcpHost: String,
    private val tcpPort: Int,
    private val restartPylsp: (() -> Unit)? = null
) {
    private val tag = "LspWSBridge"
    private var server: BridgeServer? = null

    fun start(): Boolean {
        if (server != null) return true
        return try {
            server = BridgeServer(InetSocketAddress("127.0.0.1", wsPort))
            server!!.setReuseAddr(true)
            server!!.start()
            AppLog.i(tag, "LSP bridge started: ws://127.0.0.1:$wsPort -> tcp://$tcpHost:$tcpPort")
            true
        } catch (e: Exception) {
            AppLog.e(tag, "Failed to start LSP bridge", e)
            false
        }
    }

    fun stop() {
        try {
            server?.stop(500)
        } catch (_: Exception) {}
        server = null
        AppLog.i(tag, "LSP bridge stopped")
    }

    fun isRunning(): Boolean = server != null

    private inner class BridgeServer(address: InetSocketAddress) : WebSocketServer(address) {

        override fun onOpen(conn: WebSocket, handshake: ClientHandshake) {
            AppLog.i(tag, "WS client connected: ${conn.remoteSocketAddress}")
            val bridge = LspClientBridge(conn, tcpHost, tcpPort)
            conn.setAttachment(bridge)
            bridge.start()
        }

        override fun onClose(conn: WebSocket, code: Int, reason: String, remote: Boolean) {
            AppLog.i(tag, "WS client disconnected: code=$code reason=$reason")
            val bridge = conn.getAttachment<LspClientBridge>()
            bridge?.shutdown()
        }

        override fun onMessage(conn: WebSocket, message: String) {
            val bridge = conn.getAttachment<LspClientBridge>()
            bridge?.sendToTcp(message)
        }

        override fun onMessage(conn: WebSocket, message: ByteBuffer) {
            val text = StandardCharsets.UTF_8.decode(message).toString()
            onMessage(conn, text)
        }

        override fun onError(conn: WebSocket?, ex: Exception) {
            AppLog.w(tag, "WebSocket error", ex)
        }

        override fun onStart() {}
    }

    /**
     * 单个 WebSocket 客户端 → TCP 连接的双向桥接。
     * pylsp --tcp 在连接关闭后会退出，因此在连接失败时自动重启 pylsp 并重试。
     */
    private inner class LspClientBridge(
        private val wsConn: WebSocket,
        private val tcpHost: String,
        private val tcpPort: Int
    ) {
        private var tcpSocket: Socket? = null
        private var tcpOutput: OutputStream? = null
        private var tcpInput: BufferedInputStream? = null
        private var readThread: Thread? = null
        @Volatile private var running = false
        private val shutdownLock = Any()

        fun start() {
            if (!connectTcp()) {
                // Defer pylsp restart to a background thread so we don't block
                // the WebSocket server's I/O thread.
                val restartFn = restartPylsp
                if (restartFn != null) {
                    Thread({
                        AppLog.w(tag, "TCP connect failed, restarting pylsp on background thread...")
                        restartFn()
                        Thread.sleep(2000)
                        if (!connectTcp()) {
                            AppLog.e(tag, "TCP connect failed after pylsp restart")
                            safeCloseWs(1011, "TCP connection failed after restart")
                            return@Thread
                        }
                        startReadLoop()
                    }, "LSP-TCP-Retry").apply { isDaemon = true; start() }
                    return
                } else {
                    AppLog.e(tag, "TCP connect failed, no restart callback")
                    safeCloseWs(1011, "TCP connection failed")
                    return
                }
            }
            startReadLoop()
        }

        private fun startReadLoop() {
            running = true
            readThread = Thread(this::readLoop, "LSP-TCP-Reader").apply {
                isDaemon = true
                start()
            }
        }

        private fun safeCloseWs(code: Int, reason: String) {
            try { wsConn.close(code, reason) } catch (_: Exception) {}
        }

        private fun connectTcp(): Boolean {
            return try {
                tcpSocket = Socket().also {
                    it.connect(InetSocketAddress(tcpHost, tcpPort), 5000)
                    tcpOutput = it.getOutputStream()
                    tcpInput = BufferedInputStream(it.getInputStream())
                }
                AppLog.d(tag, "TCP connected to pylsp $tcpHost:$tcpPort")
                true
            } catch (e: Exception) {
                AppLog.w(tag, "Failed to connect TCP to pylsp: ${e.message}")
                false
            }
        }

        fun sendToTcp(json: String) {
            if (!running) return
            val output = tcpOutput
            if (output == null) {
                AppLog.w(tag, "sendToTcp: TCP output is null, dropping ${json.length} bytes")
                return
            }
            try {
                val body = json.toByteArray(StandardCharsets.UTF_8)
                val headerBytes = "Content-Length: ${body.size}\r\n\r\n".toByteArray(StandardCharsets.US_ASCII)
                synchronized(output) {
                    output.write(headerBytes)
                    output.write(body)
                    output.flush()
                }
            } catch (e: Exception) {
                AppLog.w(tag, "Error writing to TCP", e)
                shutdown()
            }
        }

        private fun readLoop() {
            val input = tcpInput ?: return
            try {
                while (running) {
                    val contentLength = readContentLength(input)
                    if (contentLength == null) {
                        // EOF — pylsp exited normally
                        AppLog.d(tag, "TCP EOF (pylsp exited)")
                        break
                    }
                    if (contentLength <= 0) {
                        AppLog.w(tag, "Invalid Content-Length: $contentLength")
                        continue
                    }
                    val body = ByteArray(contentLength)
                    var read = 0
                    while (read < contentLength) {
                        val n = input.read(body, read, contentLength - read)
                        if (n == -1) break
                        read += n
                    }
                    if (read == contentLength) {
                        val json = String(body, StandardCharsets.UTF_8)
                        try { wsConn.send(json) } catch (_: Exception) { break }
                    } else {
                        AppLog.w(tag, "TCP body truncated: $read/$contentLength")
                        break
                    }
                }
            } catch (e: Exception) {
                if (running) AppLog.w(tag, "TCP read error", e)
            }
            shutdown()
        }

        private fun readContentLength(input: BufferedInputStream): Int? {
            val sb = StringBuilder(128)
            var state = 0 // 0=start, 1=saw \r, 2=saw \r\n, 3=saw \r\n\r
            while (true) {
                val b = input.read()
                if (b == -1) return null
                val c = b.toChar()
                sb.append(c)
                when (state) {
                    0 -> if (c == '\r') state = 1
                    1 -> if (c == '\n') state = 2 else if (c != '\r') state = 0
                    2 -> if (c == '\r') state = 3 else state = 0
                    3 -> if (c == '\n') {
                        val header = sb.toString()
                        return header.lineSequence()
                            .firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }
                            ?.substringAfter(":")?.trim()?.toIntOrNull()
                    } else if (c == '\r') state = 1 else state = 0
                }
            }
        }

        fun shutdown() {
            synchronized(shutdownLock) {
                if (!running) return
                running = false
            }
            try { tcpSocket?.close() } catch (_: Exception) {}
            tcpSocket = null
            tcpOutput = null
            tcpInput = null
            // Close WebSocket on a best-effort basis — Java-WebSocket may throw
            // if called from outside its own threads. The server onClose handler
            // already triggers shutdown, so this is mainly for TCP-side errors.
            try { wsConn.close() } catch (_: Exception) {}
        }
    }
}
