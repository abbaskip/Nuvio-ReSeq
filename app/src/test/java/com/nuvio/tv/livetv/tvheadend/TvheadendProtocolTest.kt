package com.nuvio.tv.livetv.tvheadend

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@ConscryptMode(ConscryptMode.Mode.OFF)
class TvheadendProtocolTest {
    @Test
    fun `signed seek values use little endian HTSP fields and invalid lengths are rejected`() {
        val bytes = frame("time" to -1L, "seq" to 1337)
        assertArrayEquals(byteArrayOf(0, 0, 0, 29, 2, 4, 0, 0, 0, 8, 116, 105, 109, 101,
            -1, -1, -1, -1, -1, -1, -1, -1, 2, 3, 0, 0, 0, 2, 115, 101, 113, 57, 5), bytes)
        assertEquals(-1L, HtspWire.read(input(bytes)).number("time"))
        assertTrue(runCatching { HtspWire.read(input(byteArrayOf(0x7f, 0, 0, 0))) }.exceptionOrNull() is IOException)
        assertEquals(0x44332211L, HtspConnection.shortId("112233c4aabbccddeeff001122334455"))
    }

    @Test
    fun `native socket negotiates the documented password challenge and routes async frames`() {
        ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { listener ->
            val challenge = ByteArray(32) { it.toByte() }
            val checked = CompletableFuture.runAsync {
                listener.accept().use { socket ->
                    socket.soTimeout = 4000
                    val input = DataInputStream(socket.getInputStream())
                    val output = socket.getOutputStream()
                    val hello = HtspWire.read(input)
                    assertEquals("hello", hello["method"])
                    output.write(frame("seq" to hello.getValue("seq"), "htspversion" to 42, "challenge" to challenge))
                    val auth = HtspWire.read(input)
                    assertEquals("authenticate", auth["method"])
                    assertEquals("pvr", auth["username"])
                    assertArrayEquals(MessageDigest.getInstance("SHA-1").digest("test password".toByteArray() + challenge), auth["digest"] as ByteArray)
                    output.write(frame("seq" to auth.getValue("seq")))
                    val read = HtspWire.read(input)
                    output.write(frame("method" to "eventUpdate", "eventId" to 42))
                    output.write(frame("seq" to read.getValue("seq")))
                }
            }
            val address = "http://${listener.inetAddress.hostAddress}:9981"
            HtspConnection(server(address, listener.localPort)).use { htsp ->
                htsp.open()
                var event: Long? = null
                htsp.call("getEvent", "eventId" to 42) { event = it.number("eventId") }
                assertEquals(42L, event)
            }
            checked.get(5, TimeUnit.SECONDS)
        }
    }

    @Test
    fun `DVR uses server IDs, handles digest login and rejects unconfirmed mutations`() = runBlocking {
        MockWebServer().use { fixture ->
            val client = TvheadendClient(server(fixture.url("/pvr/").toString()))
            val guide = TvheadendProgramme(323, "Cup + Final", 1_800_000_000, 1_800_003_600, "", true, "", "")
            fixture.enqueue(MockResponse().setResponseCode(401).addHeader("WWW-Authenticate", "Digest realm=\"tvh\", nonce=\"123\", qop=\"auth\""))
            fixture.enqueue(MockResponse().setBody("""{"uuid":["dvr-id"]}"""))
            client.record(guide)
            assertEquals("POST", fixture.takeRequest().method)
            val record = fixture.takeRequest()
            assertEquals("/pvr/api/dvr/entry/create_by_event", record.path)
            assertTrue(record.getHeader("Authorization")!!.startsWith("Digest "))
            assertTrue(record.body.readUtf8().contains("event_id=323"))
            fixture.enqueue(MockResponse().setBody("""{"uuid":["series-id"]}"""))
            val channel = TvheadendChannel("00112233445566778899aabbccddeeff", "Test TV", "5", emptySet())
            client.recordSeries(channel, guide)
            assertEquals("/pvr/api/dvr/autorec/create_by_series", fixture.takeRequest().path)
            fixture.enqueue(MockResponse().setBody("{}"))
            assertTrue(runCatching { client.record(guide) }.exceptionOrNull() is IOException)
            assertEquals("/pvr/api/dvr/entry/create_by_event", fixture.takeRequest().path)
        }
    }

    @Test
    fun `timeshift negotiates a buffer and sends native pause and absolute skip`(): Unit = runBlocking {
        ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { listener ->
            val response = CompletableFuture.runAsync {
                listener.accept().use { socket ->
                    socket.soTimeout = 6000
                    val input = DataInputStream(socket.getInputStream())
                    val output = socket.getOutputStream()
                    val hello = HtspWire.read(input)
                    output.write(extraFields(frame("seq" to hello.getValue("seq"), "htspversion" to 42, "challenge" to ByteArray(32)),
                        field(5, "servercapability", field(3, "", "timeshift".toByteArray()))))
                    output.write(frame("seq" to HtspWire.read(input).getValue("seq")))
                    val subscribe = HtspWire.read(input)
                    assertEquals("subscribe", subscribe["method"])
                    assertEquals(7200L, subscribe.number("timeshiftPeriod"))
                    output.write(frame("seq" to subscribe.getValue("seq"), "timeshiftPeriod" to 120))
                    val audio = frame("index" to 1, "type" to "MPEG2AUDIO").let { it.copyOfRange(4, it.size) }
                    output.write(extraFields(frame("method" to "subscriptionStart", "subscriptionId" to 1), field(5, "streams", field(1, "", audio))))
                    output.write(frame("method" to "timeshiftStatus", "subscriptionId" to 1,
                        "start" to 1_000_000L, "end" to 61_000_000L, "shift" to 10_000_000L))
                    val speed = HtspWire.read(input)
                    assertEquals("subscriptionSpeed", speed["method"])
                    assertEquals(0L, speed.number("speed"))
                    output.write(frame("seq" to speed.getValue("seq")))
                    val seek = HtspWire.read(input)
                    assertEquals("subscriptionSkip", seek["method"])
                    assertEquals(1L, seek.number("absolute"))
                    assertEquals(46_000_000L, seek.number("time"))
                    output.write(frame("seq" to seek.getValue("seq")))
                    output.write(frame("method" to "subscriptionSkip", "subscriptionId" to 1, "time" to 46_000_000L))
                    output.write(frame("method" to "muxpkt", "subscriptionId" to 1, "stream" to 1, "pts" to 46_000_000L,
                        "payload" to byteArrayOf(1, 2, 3)))
                    assertEquals(-1, input.read())
                }
            }
            val source = server("http://127.0.0.1:9981", listener.localPort)
            val channel = TvheadendChannel("00112233445566778899aabbccddeeff", "Radio", "5", emptySet())
            val session = HtspLiveSession(source, channel)
            val worker = Thread(session::run).apply { isDaemon = true; start() }
            session.use { live ->
                withTimeout(5000) { live.state.first { it.canSeek } }
                live.speed(paused = true)
                assertTrue(live.skip(-5_000_000))
                val packet = CompletableFuture.supplyAsync(live::readPacket).get(5, TimeUnit.SECONDS)
                assertEquals(0x47.toByte(), packet[0])
            }
            worker.join(5000)
            response.get(5, TimeUnit.SECONDS)
        }
    }

    @Test
    fun `MPEG transport starts at a keyframe with PAT PMT and bounded TS packets`() {
        val stream = HtspTransportStream(listOf(mapOf("index" to 1L, "type" to "H264"), mapOf("index" to 2L, "type" to "AAC")))
        fun video(frameType: Char, timestamp: Long) = mapOf("stream" to 1L, "frametype" to frameType.code.toLong(),
            "pts" to timestamp, "dts" to timestamp, "payload" to (byteArrayOf(0, 0, 0, 1, 0x65) + ByteArray(500)))
        assertEquals(null, stream.packet(video('P', 500_000)))
        val packets = stream.packet(video('I', 1_000_000))!!
        assertEquals(0, packets.size % 188)
        for (offset in packets.indices step 188) assertEquals(0x47.toByte(), packets[offset])
        assertEquals(0, pid(packets, 0))
        assertEquals(0x100, pid(packets, 188))
        assertEquals(0x101, pid(packets, 376))
        assertNotNull(stream.packet(video('P', 1_040_000)))
        assertFalse(HtspLiveState(timeshift = true).canSeek)
        assertTrue(HtspLiveState(timeshift = true, earliest = 1000, latest = 2000).canSeek)
    }

    @Test
    fun `server configuration keeps an explicit HTTP port and rejects embedded credentials`() {
        assertEquals(9981, TvheadendServer.address("localhost")!!.port)
        assertEquals(9981, TvheadendServer.address("http://[::1]")!!.port)
        assertEquals(80, TvheadendServer.decode(server("http://localhost:80").encode())!!.address.port)
        assertEquals(null, TvheadendServer.address("http://someone:password@localhost:9981"))
    }

    private fun pid(bytes: ByteArray, offset: Int): Int = ((bytes[offset + 1].toInt() and 0x1f) shl 8) or (bytes[offset + 2].toInt() and 255)

    private fun server(address: String, htspPort: Int = 9982) =
        TvheadendServer("Fixture", TvheadendServer.address(address)!!, "pvr", "test password", htspPort, "", "")

    private fun input(bytes: ByteArray) = DataInputStream(ByteArrayInputStream(bytes))

    private fun frame(vararg fields: Pair<String, Any>): ByteArray = ByteArrayOutputStream().also {
        HtspWire.write(DataOutputStream(it), mapOf(*fields))
    }.toByteArray()

    private fun extraFields(root: ByteArray, other: ByteArray): ByteArray = ByteArrayOutputStream().also {
        DataOutputStream(it).writeInt(root.size - 4 + other.size)
        it.write(root, 4, root.size - 4)
        it.write(other)
    }.toByteArray()

    private fun field(type: Int, name: String, data: ByteArray): ByteArray = ByteArrayOutputStream().also { bytes ->
        val encodedName = name.toByteArray()
        DataOutputStream(bytes).apply {
            writeByte(type)
            writeByte(encodedName.size)
            writeInt(data.size)
            write(encodedName)
            write(data)
        }
    }.toByteArray()
}
