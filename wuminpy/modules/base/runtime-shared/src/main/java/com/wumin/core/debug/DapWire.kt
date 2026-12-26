package com.wumin.core.debug

import java.io.DataInputStream
import java.io.EOFException
import java.io.OutputStream

/** DAP Content-Length counts UTF-8 bytes, including multi-byte source and variable names. */
object DapWire {
    private const val MAX_BODY = 16 * 1024 * 1024
    private const val MAX_HEADERS = 8192

    fun write(output: OutputStream, json: String) {
        val bytes = json.toByteArray(Charsets.UTF_8)
        require(bytes.size in 1..MAX_BODY)
        output.write("Content-Length: ${bytes.size}\r\n\r\n".toByteArray(Charsets.US_ASCII))
        output.write(bytes)
        output.flush()
    }

    private fun headers(input: DataInputStream): String? {
        val buffer = StringBuilder()
        while (buffer.length < MAX_HEADERS) {
            val b = input.read()
            if (b == -1) {
                if (buffer.isEmpty()) return null
                throw EOFException("incomplete DAP headers")
            }
            buffer.append(b.toChar())
            if (b == '\n'.code && buffer.endsWith("\r\n\r\n")) return buffer.toString()
        }
        throw IllegalArgumentException("oversized DAP headers")
    }

    fun read(input: DataInputStream): String? {
        var length: Int? = null
        val headers = headers(input) ?: return null
        for (header in headers.split("\r\n")) {
            if (header.substringBefore(':').trim().equals("Content-Length", ignoreCase = true)) {
                require(length == null) { "duplicate Content-Length" }
                length = header.substringAfter(':').trim().toInt()
            }
        }
        val size = requireNotNull(length) { "missing Content-Length" }
        require(size in 1..MAX_BODY) { "invalid DAP body length" }
        val bytes = ByteArray(size)
        input.readFully(bytes)
        return String(bytes, Charsets.UTF_8)
    }
}
