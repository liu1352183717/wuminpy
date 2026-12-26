package com.wumin.codeeditor.debug

import com.wumin.core.debug.DapWire

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException

class DapWireTest {
    @Test fun adjacentUnicodeFrames() {
        val stream = ByteArrayOutputStream()
        val first = """{"name":"变量🌙"}"""
        val second = """{"path":"编辑器/测试.py"}"""
        DapWire.write(stream, first)
        DapWire.write(stream, second)
        val input = DataInputStream(stream.toByteArray().inputStream())
        assertEquals(first, DapWire.read(input))
        assertEquals(second, DapWire.read(input))
        assertNull(DapWire.read(input))
    }

    @Test(expected = EOFException::class) fun truncatedBody() {
        DapWire.read(DataInputStream("Content-Length: 5\r\n\r\nabc".byteInputStream()))
    }

    @Test(expected = IllegalArgumentException::class) fun oversizedBody() {
        DapWire.read(DataInputStream("Content-Length: 2147483647\r\n\r\n".byteInputStream()))
    }
}
