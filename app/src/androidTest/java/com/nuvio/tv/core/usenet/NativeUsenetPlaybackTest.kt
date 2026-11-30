package com.nuvio.tv.core.usenet

import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.UsenetSource
import fi.iki.elonen.NanoHTTPD
import java.io.Closeable
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.CRC32
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class NativeUsenetPlaybackTest {
    private val data = ByteArray(4096) { 24 }
    private val name = "Fixture.S01E02.mkv"

    private inner class News : Closeable {
        private val listener = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        private val clients = ConcurrentHashMap.newKeySet<Socket>()
        val url = "nntp://127.0.0.1:${listener.localPort}/2"

        init {
            thread(isDaemon = true) {
                while (!listener.isClosed) {
                    val socket = runCatching { listener.accept() }.getOrNull() ?: break
                    clients.add(socket)
                    thread(isDaemon = true) {
                        try { socket.use { serve(it) } } catch (_: java.io.IOException) {
                            // A cancelled range or closed session can disconnect its fixture.
                        } finally { clients.remove(socket) }
                    }
                }
            }
        }

        private fun serve(socket: Socket) {
            val output = socket.getOutputStream().buffered()
            fun line(value: String) { output.write((value + "\r\n").toByteArray(Charsets.US_ASCII)) }
            line("200 fixture ready"); output.flush()
            val input = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
            val crc = CRC32().apply { update(data) }.value.toString(16)
            while (true) {
                val command = input.readLine() ?: return
                when {
                    command == "QUIT" -> return
                    command == "DATE" -> line("111 20261201000000")
                    command == "CAPABILITIES" -> { line("101 capabilities"); line("VERSION 2"); line("READER"); line(".") }
                    command == "MODE READER" -> line("200 reader")
                    command.startsWith("BODY <fixture@local>") -> {
                        line("222 0 <fixture@local> article")
                        line("=ybegin line=128 size=${data.size} name=$name")
                        repeat(data.size / 128) { line("B".repeat(128)) }
                        line("=yend size=${data.size} crc32=$crc")
                        line(".")
                    }
                    else -> line("500 unsupported command")
                }
                output.flush()
            }
        }

        override fun close() { listener.close(); clients.forEach { it.close() } }
    }

    private fun range(url: String): ByteArray {
        val conn = URL(url).openConnection() as HttpURLConnection
        return try {
            conn.connectTimeout = 3000; conn.readTimeout = 8000
            conn.setRequestProperty("Range", "bytes=64-95")
            assertEquals(206, conn.responseCode)
            conn.inputStream.use { it.readBytes() }
        } finally { conn.disconnect() }
    }

    @Test fun installedEngineResolvesFilteredEpisodeAndPreservesReaders() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val nzb = """<?xml version="1.0"?><nzb xmlns="http://www.newzbin.com/DTD/2003/nzb"><file poster="fixture" date="1" subject="&quot;$name&quot; yEnc"><groups><group>alt.test</group></groups><segments><segment bytes="4096" number="1">fixture@local</segment></segments></file></nzb>"""
        val indexer = object : NanoHTTPD("127.0.0.1", 0) {
            override fun serve(session: IHTTPSession): Response =
                newFixedLengthResponse(Response.Status.OK, "application/x-nzb", nzb)
        }
        indexer.start()
        try {
            News().use { news ->
                val source = UsenetSource("http://127.0.0.1:${indexer.listeningPort}/fixture.nzb", listOf(news.url),
                    listOf("fIxTuRe"), allowPrivateNetwork = true)
                val stream = Stream("fixture", null, null, null, null, null, null, null, null, "fixture", null, usenet = source)
                suspend fun open() = requireNotNull(UsenetPlayback.resolve(stream, "tt1:1:2", 2, 1, ctx).url)
                val first = open()
                try {
                    assertTrue(UsenetEngineUrls.isSession(first))
                    requireNotNull(UsenetPlayback.retain(first)).use {
                        UsenetPlayback.release(first)
                        val second = open()
                        try {
                            requireNotNull(UsenetPlayback.retain(second)).use {
                                val refused = runCatching { open() }.exceptionOrNull()
                                assertTrue(refused is UsenetFailure)
                                assertArrayEquals(data.copyOfRange(64, 96), range(first))
                                assertArrayEquals(data.copyOfRange(64, 96), range(second))
                                val stats = requireNotNull(UsenetPlayback.transferStats(first))
                                assertTrue(stats.decodedBytes >= data.size)
                                assertNotNull(stats.providers.single().firstReplyMs)
                            }
                        } finally { UsenetPlayback.release(second) }
                        val next = open()
                        try {
                            assertArrayEquals(data.copyOfRange(64, 96), range(next))
                            assertArrayEquals(data.copyOfRange(64, 96), range(first))
                        } finally { UsenetPlayback.release(next) }
                    }
                } finally { UsenetPlayback.release(first) }
            }
        } finally { indexer.stop() }
    }
}
