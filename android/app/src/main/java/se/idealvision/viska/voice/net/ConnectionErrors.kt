package se.idealvision.viska.voice.net

import se.idealvision.viska.voice.R
import se.idealvision.viska.voice.ui.UiText
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.URI
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

/** Turns a connection failure into the message to show, with the local-network cases told apart. */
object ConnectionErrors {
    /**
     * [url] is the host address (https/wss), [pin] the server's pin or empty.
     * - pin set and the certificate does not match: `pin_mismatch`
     * - pin set and the host cannot be reached in time: `lan_timeout`
     * - no pin, a private IPv4 address and a certificate error: `lan_needs_pairing`
     * - anything else: the generic external error, as before.
     */
    fun describe(t: Throwable, url: String, pin: String): UiText {
        if (pin.isNotEmpty()) {
            if (PinnedTls.isPinMismatch(t) || causes(t).any { it is SSLPeerUnverifiedException }) {
                return UiText.Res(R.string.pin_mismatch)
            }
            if (causes(t).any { it is InterruptedIOException || it is ConnectException || it is NoRouteToHostException }) {
                return UiText.Res(R.string.lan_timeout)
            }
        } else if (isPrivateIpv4(hostOf(url)) && causes(t).any { it is SSLHandshakeException || it is SSLPeerUnverifiedException }) {
            return UiText.Res(R.string.lan_needs_pairing)
        }
        return UiText.Res(R.string.external_error, listOf(UiText.Raw(t.message ?: t.javaClass.simpleName)))
    }

    private fun causes(t: Throwable): Sequence<Throwable> = generateSequence(t) { it.cause }.take(10)

    private fun hostOf(url: String): String? = try {
        URI(url.trim()).host
    } catch (_: Exception) {
        null
    }

    /** 10/8, 172.16/12 and 192.168/16 written as a dotted quad. */
    fun isPrivateIpv4(host: String?): Boolean {
        val parts = host?.split('.') ?: return false
        if (parts.size != 4) return false
        val n = parts.map { p -> p.takeIf { it.length in 1..3 && it.all(Char::isDigit) }?.toInt()?.takeIf { it in 0..255 } ?: return false }
        return n[0] == 10 || (n[0] == 172 && n[1] in 16..31) || (n[0] == 192 && n[1] == 168)
    }
}
