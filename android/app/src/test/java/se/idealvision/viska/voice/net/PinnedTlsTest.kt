package se.idealvision.viska.voice.net

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import se.idealvision.viska.voice.R
import se.idealvision.viska.voice.ui.UiText
import java.io.IOException
import java.lang.reflect.Proxy
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSession

class PinnedTlsTest {
    private lateinit var server: MockWebServer
    private lateinit var hostCert: HeldCertificate
    private lateinit var otherCert: HeldCertificate
    private val base = OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS).build()

    private fun selfSigned() = HeldCertificate.Builder().ecdsa256()
        .addSubjectAlternativeName("viska-host.invalid").build()

    private fun pinOf(c: HeldCertificate) = PinnedTls.pinOf(c.certificate)

    @Before fun setUp() {
        hostCert = selfSigned()
        otherCert = selfSigned()
        val serverCerts = HandshakeCertificates.Builder().heldCertificate(hostCert).build()
        server = MockWebServer().apply {
            useHttps(serverCerts.sslSocketFactory(), false)
            start()
        }
    }

    @After fun tearDown() { server.shutdown() }

    private fun healthUrl() = Protocol.healthUrl("https://${server.hostName}:${server.port}")!!

    @Test fun pinFormatIsCertSha256Base64UrlOfFortyThreeCharacters() {
        val pin = pinOf(hostCert)
        assertTrue(pin.startsWith("cert-sha256:"))
        assertEquals(43, pin.length - "cert-sha256:".length)
        assertNotNull(PinnedTls.parsePin(pin))
        assertEquals(32, PinnedTls.parsePin(pin)!!.size)
    }

    @Test fun invalidPinIsRejectedByClient() {
        assertThrows(IllegalArgumentException::class.java) { PinnedTls.client(base, "") }
        assertThrows(IllegalArgumentException::class.java) { PinnedTls.client(base, "cert-sha256:abc") }
    }

    @Test fun rightPinReachesHealth() {
        server.enqueue(MockResponse().setBody("""{"status":"ok"}"""))
        val client = PinnedTls.client(base, pinOf(hostCert))
        client.newCall(Request.Builder().url(healthUrl()).build()).execute().use {
            assertEquals(200, it.code)
            assertEquals("""{"status":"ok"}""", it.body!!.string())
        }
        assertEquals(1, server.requestCount)
    }

    @Test fun rightPinWorksThroughHealthChecker() {
        server.enqueue(MockResponse().setBody("""{"status":"ok","ready":true,"model":"m","device":"cpu"}"""))
        val r = kotlinx.coroutines.runBlocking { HealthChecker(base).check("https://${server.hostName}:${server.port}", pinOf(hostCert)) }
        assertTrue(r.error.toString(), r.ok)
        assertTrue(r.ready)
    }

    @Test fun wrongPinFailsBeforeAnyRequestIsSent() {
        server.enqueue(MockResponse().setBody("""{"status":"ok"}"""))
        val client = PinnedTls.client(base, pinOf(otherCert))
        val e = assertThrows(IOException::class.java) {
            client.newCall(Request.Builder().url(healthUrl()).build()).execute().close()
        }
        assertTrue(e.toString(), PinnedTls.isPinMismatch(e))
        assertEquals(0, server.requestCount)
        assertEquals(UiText.Res(R.string.pin_mismatch), ConnectionErrors.describe(e, "https://192.168.1.20:8766", pinOf(otherCert)))
    }

    @Test fun wrongPinReportedByHealthCheckerAsPinMismatchWithoutRequest() {
        server.enqueue(MockResponse().setBody("""{"status":"ok"}"""))
        val r = kotlinx.coroutines.runBlocking { HealthChecker(base).check("https://${server.hostName}:${server.port}", pinOf(otherCert)) }
        assertFalse(r.ok)
        assertEquals(UiText.Res(R.string.pin_mismatch), r.error)
        assertEquals(0, server.requestCount)
    }

    @Test fun noPinAgainstSelfSignedServerFailsNormalVerification() {
        server.enqueue(MockResponse().setBody("""{"status":"ok"}"""))
        val e = assertThrows(IOException::class.java) {
            base.newCall(Request.Builder().url(healthUrl()).build()).execute().close()
        }
        assertTrue(e.toString(), e is SSLHandshakeException || e is SSLPeerUnverifiedException)
        assertEquals(0, server.requestCount)
        assertFalse(PinnedTls.isPinMismatch(e))
    }

    @Test fun noPinPrivateAddressCertificateErrorNeedsPairing() {
        val e = SSLHandshakeException("unverified")
        assertEquals(UiText.Res(R.string.lan_needs_pairing), ConnectionErrors.describe(e, "https://192.168.1.20:8766", ""))
        assertEquals(UiText.Res(R.string.lan_needs_pairing), ConnectionErrors.describe(SSLPeerUnverifiedException("x"), "https://10.0.0.5", ""))
        assertEquals(UiText.Res(R.string.lan_needs_pairing), ConnectionErrors.describe(IOException("wrapped", e), "https://172.16.4.2:8766", ""))
        // Public names and addresses, and other errors, keep the generic message.
        assertTrue(ConnectionErrors.describe(e, "https://pc.tail1.ts.net", "") is UiText.Res)
        assertEquals(R.string.external_error, (ConnectionErrors.describe(e, "https://pc.tail1.ts.net", "") as UiText.Res).id)
        assertEquals(R.string.external_error, (ConnectionErrors.describe(e, "https://8.8.8.8", "") as UiText.Res).id)
        assertEquals(R.string.external_error, (ConnectionErrors.describe(e, "https://172.32.0.1", "") as UiText.Res).id)
        assertEquals(R.string.external_error, (ConnectionErrors.describe(IOException("x"), "https://192.168.1.20", "") as UiText.Res).id)
    }

    @Test fun privateIpv4Ranges() {
        listOf("10.0.0.1", "10.255.255.255", "172.16.0.1", "172.31.255.255", "192.168.0.1").forEach { assertTrue(it, ConnectionErrors.isPrivateIpv4(it)) }
        listOf("172.15.0.1", "172.32.0.1", "192.169.0.1", "11.0.0.1", "169.254.1.1", "127.0.0.1", "pc.ts.net", "10.0.0", "10.0.0.256", "", null)
            .forEach { assertFalse(it, ConnectionErrors.isPrivateIpv4(it)) }
    }

    @Test fun timeoutWithPinIsLanTimeoutNotPinMismatch() {
        val pin = pinOf(hostCert)
        assertEquals(UiText.Res(R.string.lan_timeout), ConnectionErrors.describe(java.net.SocketTimeoutException("t"), "https://192.168.1.20:8766", pin))
        assertEquals(UiText.Res(R.string.lan_timeout), ConnectionErrors.describe(java.net.ConnectException("refused"), "https://192.168.1.20:8766", pin))
        assertEquals(UiText.Res(R.string.lan_timeout), ConnectionErrors.describe(java.net.NoRouteToHostException(), "https://192.168.1.20:8766", pin))
        // Without a pin a timeout stays the generic error.
        assertEquals(R.string.external_error, (ConnectionErrors.describe(java.net.SocketTimeoutException("t"), "https://192.168.1.20:8766", "") as UiText.Res).id)
    }

    @Test fun hostnameVerifierAcceptsOnlyThePinnedLeaf() {
        fun session(cert: HeldCertificate) = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SSLSession::class.java)) { _, m, _ ->
            when (m.name) {
                "getPeerCertificates" -> arrayOf(cert.certificate)
                else -> error("Unexpected ${m.name}")
            }
        } as SSLSession
        val verifier = PinnedTls.hostnameVerifier(pinOf(hostCert))
        assertTrue(verifier.verify("anything", session(hostCert)))
        assertFalse(verifier.verify("viska-host.invalid", session(otherCert)))
        assertFalse(verifier.verify("x", null))
        val empty = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SSLSession::class.java)) { _, _, _ -> arrayOf<java.security.cert.Certificate>() } as SSLSession
        assertFalse(verifier.verify("x", empty))
    }

    @Test fun webSocketOpensWithRightPinAndSendsBearer() {
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) { webSocket.send("echo:$text") }
        }))
        val events = LinkedBlockingQueue<String>()
        val listener = object : TransportListener {
            override fun onOpen() { events.add("open") }
            override fun onText(text: String) { events.add(text) }
            override fun onClosed() { events.add("closed") }
            override fun onFailure(reason: UiText) { events.add("fail:$reason") }
        }
        val conn = DictationClient().open("wss://${server.hostName}:${server.port}/v1/dictate", "secret", pinOf(hostCert), listener)
        assertEquals("open", events.poll(5, TimeUnit.SECONDS))
        conn.sendText("hi")
        assertEquals("echo:hi", events.poll(5, TimeUnit.SECONDS))
        assertEquals("Bearer secret", server.takeRequest(5, TimeUnit.SECONDS)!!.getHeader("Authorization"))
        conn.abort()
    }

    @Test fun webSocketWithWrongPinFailsAsPinMismatchAndSendsNothing() {
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {}))
        val events = LinkedBlockingQueue<Any>()
        val listener = object : TransportListener {
            override fun onOpen() { events.add("open") }
            override fun onText(text: String) { events.add(text) }
            override fun onClosed() { events.add("closed") }
            override fun onFailure(reason: UiText) { events.add(reason) }
        }
        DictationClient().open("wss://${server.hostName}:${server.port}/v1/dictate", "secret", pinOf(otherCert), listener)
        assertEquals(UiText.Res(R.string.pin_mismatch), events.poll(5, TimeUnit.SECONDS))
        assertEquals(0, server.requestCount)
    }

    @Test fun webSocketWithoutPinToSelfSignedServerFails() {
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {}))
        val events = LinkedBlockingQueue<Any>()
        val listener = object : TransportListener {
            override fun onOpen() { events.add("open") }
            override fun onText(text: String) { events.add(text) }
            override fun onClosed() { events.add("closed") }
            override fun onFailure(reason: UiText) { events.add(reason) }
        }
        DictationClient().open("wss://${server.hostName}:${server.port}/v1/dictate", "secret", "", listener)
        val e = events.poll(5, TimeUnit.SECONDS)
        assertTrue(e.toString(), e is UiText.Res && e.id == R.string.external_error)
        assertEquals(0, server.requestCount)
    }
}
