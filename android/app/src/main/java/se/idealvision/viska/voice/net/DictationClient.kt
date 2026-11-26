package se.idealvision.viska.voice.net

import se.idealvision.viska.voice.R
import se.idealvision.viska.voice.ui.UiText
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** OkHttp WebSocket transport. Bearer token is sent as Authorization header on the upgrade. */
class DictationClient(
    private val client: OkHttpClient = defaultClient(),
) : Transport {

    private val pinnedClients = ConcurrentHashMap<String, OkHttpClient>()

    /** Without a pin the plain client is used unchanged. */
    private fun clientFor(pin: String): OkHttpClient =
        if (pin.isEmpty()) client else pinnedClients.getOrPut(pin) { PinnedTls.client(client, pin) }

    override fun open(url: String, token: String, pin: String, listener: TransportListener): Connection {
        val http = clientFor(pin)
        val req = Request.Builder()
            .url(toHttpUrl(url))
            .apply { if (token.isNotBlank()) header("Authorization", "Bearer ${token.trim()}") }
            .build()
        val ws = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) = listener.onOpen()
            override fun onMessage(webSocket: WebSocket, text: String) = listener.onText(text)
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                listener.onClosed()
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = listener.onClosed()
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val msg = when (response?.code) {
                    401 -> UiText.Res(R.string.invalid_token_401_capital)
                    null -> ConnectionErrors.describe(t, url, pin)
                    else -> UiText.Res(R.string.http_error, listOf(response.code))
                }
                listener.onFailure(msg)
            }
        })
        return object : Connection {
            override fun sendText(text: String) = ws.send(text)
            override fun sendBinary(data: ByteArray) = ws.send(data.toByteString())
            override fun queuedBytes() = ws.queueSize()
            override fun close() { ws.close(1000, null) }
            override fun abort() { ws.cancel() }
        }
    }

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()

        /** OkHttp's Request.url accepts ws/wss since 4.x, but mapping to http(s) is the safe form. */
        internal fun toHttpUrl(url: String): String = when {
            url.startsWith("wss://") -> "https://" + url.removePrefix("wss://")
            url.startsWith("ws://") -> "http://" + url.removePrefix("ws://")
            else -> url
        }
    }
}
