package com.wumin.core.debug

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

class DebugTransportTest {
    @Test
    fun aliasesAndClearPublishOneRemovalPerSource() {
        val updates = mutableListOf<Pair<String, List<Int>>>()
        val store = BreakpointStore { path, lines -> updates.add(path to lines) }
        val first = File("one.py").canonicalPath
        val second = File("two.py").canonicalPath
        store.edit("./one.py") { listOf(3, 1, 3, -1) }
        assertEquals(setOf(1, 3), store.lines(first))
        store.edit(first) { it - 1 }
        store.edit(second) { listOf(2) }
        store.clear()
        assertTrue(store.snapshot().isEmpty())
        assertEquals(
            listOf(first to listOf(1, 3), first to listOf(3), second to listOf(2),
                first to emptyList<Int>(), second to emptyList<Int>()),
            updates,
        )
    }

    @Test
    fun rejectedStepAndLateSuccessCannotResumeANewerStop() = withPeer { client, peer ->
        val input = DataInputStream(peer.getInputStream())
        val output = peer.getOutputStream()
        val stopped = CountDownLatch(1)
        client.onStopped = { _, _, _ -> stopped.countDown() }
        val event = """{"type":"event","event":"stopped","body":{"threadId":1}}"""
        DapWire.write(output, event)
        assertTrue(stopped.await(2, TimeUnit.SECONDS))
        val failed = client.next(999)
        val seq = JSONObject(DapWire.read(input).orEmpty()).getInt("seq")
        DapWire.write(output, """{"type":"response","request_seq":$seq,"success":false,"message":"bad id"}""")
        assertThrows(ExecutionException::class.java) { failed.get(2, TimeUnit.SECONDS) }
        assertEquals(DapClient.State.STOPPED, client.state)

        val next = client.next(1)
        val step = JSONObject(DapWire.read(input).orEmpty()).getInt("seq")
        DapWire.write(output, event)
        DapWire.write(output, """{"type":"response","request_seq":$step,"success":true}""")
        next.get(2, TimeUnit.SECONDS)
        assertEquals(DapClient.State.STOPPED, client.state)

        val resumed = client.resume(1)
        val resume = JSONObject(DapWire.read(input).orEmpty()).getInt("seq")
        DapWire.write(output, """{"type":"response","request_seq":$resume,"success":true}""")
        resumed.get(2, TimeUnit.SECONDS)
        assertEquals(DapClient.State.RUNNING, client.state)
    }

    @Test
    fun normalTaskFinishDrainsRealRepliesAndRejectsNewCommands() = withPeer { client, peer ->
        val input = DataInputStream(peer.getInputStream())
        val output = peer.getOutputStream()
        val terminated = CountDownLatch(1)
        client.onStateChanged = { if (it == DapClient.State.TERMINATED) terminated.countDown() }
        val rejected = client.next(999)
        val step = JSONObject(DapWire.read(input).orEmpty()).getInt("seq")
        val resume = client.resume(1)
        val seq = JSONObject(DapWire.read(input).orEmpty()).getInt("seq")
        lateinit var timeout: Runnable
        client.releaseAfterReplies { timeout = it }
        assertThrows(ExecutionException::class.java) { client.threads().get(2, TimeUnit.SECONDS) }
        DapWire.write(output, """{"type":"response","request_seq":$step,"success":false,"message":"bad id"}""")
        val error = assertThrows(ExecutionException::class.java) { rejected.get(2, TimeUnit.SECONDS) }
        assertEquals("bad id", error.cause?.message)
        DapWire.write(output, """{"type":"response","request_seq":$seq,"success":true}""")
        assertEquals(seq, resume.get(2, TimeUnit.SECONDS).getInt("request_seq"))
        assertTrue(terminated.await(2, TimeUnit.SECONDS))
        timeout.run()
    }

    @Test
    fun missingReplyStillFailsOnTimeoutOrDisconnect() {
        for (disconnect in listOf(false, true)) {
            withPeer { client, peer ->
                val resume = client.resume(1)
                DapWire.read(DataInputStream(peer.getInputStream()))
                lateinit var timeout: Runnable
                client.releaseAfterReplies { timeout = it }
                if (disconnect) peer.close() else timeout.run()
                assertThrows(ExecutionException::class.java) { resume.get(2, TimeUnit.SECONDS) }
            }
        }
    }

    @Test
    fun writerKeepsOrderAndReleaseCompletesPendingRequests() = withPeer { client, peer ->
        val input = DataInputStream(peer.getInputStream())
        val pending = List(40) { client.setBreakpoints("a.py", listOf(it + 1)) }
        for (i in 1..10) {
            val req = JSONObject(DapWire.read(input).orEmpty())
            assertEquals(i, req.getInt("seq"))
            assertEquals(i, req.getJSONObject("arguments").getJSONArray("breakpoints").getJSONObject(0).getInt("line"))
        }
        client.release()
        for (request in pending + client.threads()) {
            assertThrows(ExecutionException::class.java) { request.get(2, TimeUnit.SECONDS) }
        }
        assertEquals(DapClient.State.TERMINATED, client.state)
    }

    private fun withPeer(test: (DapClient, Socket) -> Unit) {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            val client = DapClient()
            try {
                client.connect(server.localPort)
                server.accept().use {
                    it.soTimeout = 3000
                    test(client, it)
                }
            } finally {
                client.release()
            }
        }
    }
}
