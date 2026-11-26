package se.idealvision.viska.voice.net

import se.idealvision.viska.voice.R
import se.idealvision.viska.voice.ui.UiText
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class DictationClientTest {
    private lateinit var server: MockWebServer
    @Before fun setUp() { server = MockWebServer().apply { start() } }
    @After fun tearDown() { server.shutdown() }

    private class Rec : TransportListener {
        val events = LinkedBlockingQueue<Any>()
        override fun onOpen() { events.add("open") }
        override fun onText(text: String) { events.add("text:$text") }
        override fun onClosed() { events.add("closed") }
        override fun onFailure(reason: UiText) { events.add(reason) }
    }

    @Test fun sendsBearerAndExchangesMessages() {
        val received = LinkedBlockingQueue<String>()
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                received.add(text)
                if (text.contains("end")) {
                    webSocket.send("""{"type":"result","raw":"a","text":"A","proofread_applied":false,"warning":null,"audio_ms":1}""")
                    webSocket.close(1000, null)
                }
            }
            override fun onMessage(webSocket: WebSocket, bytes: okio.ByteString) { received.add("bin:${bytes.size}") }
        }))
        val rec = Rec()
        val conn = DictationClient().open("ws://${server.hostName}:${server.port}/v1/dictate", "secret", "", rec)
        assertEquals("open", rec.events.poll(5, TimeUnit.SECONDS))
        assertTrue(conn.sendText(Protocol.encodeStart("sv", ProofreadMode.OFF)))
        assertTrue(conn.sendBinary(ByteArray(3200)))
        assertTrue(conn.sendText(Protocol.encodeEnd()))
        assertTrue(received.poll(5, TimeUnit.SECONDS)!!.contains("start"))
        assertEquals("bin:3200", received.poll(5, TimeUnit.SECONDS))
        val text = rec.events.poll(5, TimeUnit.SECONDS)!!
        assertTrue(text.toString(), (text as String).startsWith("text:"))
        val msg = Protocol.decode((text as String).removePrefix("text:")) as ServerMessage.Result
        assertEquals("A", msg.result.text)
        val req = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("Bearer secret", req.getHeader("Authorization"))
        assertEquals("/v1/dictate", req.path)
    }

    @Test fun unauthorizedReportsFailure() {
        server.enqueue(MockResponse().setResponseCode(401))
        val rec = Rec()
        DictationClient().open("ws://${server.hostName}:${server.port}/v1/dictate", "bad", "", rec)
        val ev = rec.events.poll(5, TimeUnit.SECONDS)!!
        assertEquals(UiText.Res(R.string.invalid_token_401_capital), ev)
    }

    @Test fun healthParse() {
        val r = HealthChecker.parse("""{"status":"ok","model":"kb-whisper-large","device":"cuda","compute_type":"int8_float16","ready":true,"proofread":true,"version":"0.1.0"}""", 42)
        assertTrue(r.ok && r.ready); assertEquals("cuda", r.device); assertEquals(42L, r.rttMs)
        assertEquals(UiText.Res(R.string.invalid_response), HealthChecker.parse("nope", 1).error)
    }
}
