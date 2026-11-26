package se.idealvision.viska.voice.net

import okhttp3.OkHttpClient
import java.net.Proxy
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Base64
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSession
import javax.net.ssl.X509TrustManager

/**
 * TLS for a Viska host on the local network that uses a self-signed certificate, trusted through
 * a pin from the pairing link: `cert-sha256:` + base64url (no padding) of the SHA-256 of the
 * DER-encoded leaf certificate. With a pin, the handshake only succeeds when the server's leaf
 * certificate has exactly that digest; hostname, CA chain and dates are deliberately not checked.
 * The comparison happens during the handshake, before OkHttp writes any request byte.
 *
 * Deliberately avoids OkHttp's `CertificatePinner` (it pins on top of the normal trust check).
 */
object PinnedTls {
    const val PREFIX = "cert-sha256:"
    private const val DIGEST_CHARS = 43
    private const val DIGEST_BYTES = 32

    /** The certificate of the host does not match the pin. */
    class PinMismatchException(message: String) : CertificateException(message)

    /** The 32-byte digest in a valid [pin], or null when [pin] is not exactly `cert-sha256:` + 43 base64url characters. */
    fun parsePin(pin: String): ByteArray? {
        if (!pin.startsWith(PREFIX)) return null
        val b64 = pin.substring(PREFIX.length)
        if (b64.length != DIGEST_CHARS) return null
        if (!b64.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' }) return null
        val bytes = try { Base64.getUrlDecoder().decode(b64) } catch (_: IllegalArgumentException) { return null }
        if (bytes.size != DIGEST_BYTES) return null
        // Reject non-canonical encodings (the last character carries two unused bits).
        if (Base64.getUrlEncoder().withoutPadding().encodeToString(bytes) != b64) return null
        return bytes
    }

    fun isValidPin(pin: String): Boolean = parsePin(pin) != null

    /** The pin of a DER-encoded certificate. */
    fun pinOf(certificate: X509Certificate): String =
        PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(digest(certificate))

    /**
     * [base] configured to accept exactly the host that [pin] identifies, ignoring system trust,
     * and to bypass HTTP proxies. Throws [IllegalArgumentException] for an invalid pin.
     */
    fun client(base: OkHttpClient, pin: String): OkHttpClient {
        val expected = parsePin(pin) ?: throw IllegalArgumentException("Invalid certificate pin")
        val trustManager = PinTrustManager(expected)
        val context = SSLContext.getInstance("TLS")
        context.init(null, arrayOf(trustManager), SecureRandom())
        return base.newBuilder()
            .sslSocketFactory(context.socketFactory, trustManager)
            .hostnameVerifier(PinHostnameVerifier(expected))
            .proxy(Proxy.NO_PROXY)
            .build()
    }

    /** Returns this verifier's decision for [session]; true only for a leaf certificate with the pinned digest. */
    fun hostnameVerifier(pin: String): HostnameVerifier =
        PinHostnameVerifier(parsePin(pin) ?: throw IllegalArgumentException("Invalid certificate pin"))

    /** True when [t] (or any cause) is a pin mismatch. */
    fun isPinMismatch(t: Throwable?): Boolean {
        var e = t
        var depth = 0
        while (e != null && depth++ < 10) {
            if (e is PinMismatchException) return true
            e = e.cause
        }
        return false
    }

    private fun digest(certificate: X509Certificate): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(certificate.encoded)

    private class PinTrustManager(private val expected: ByteArray) : X509TrustManager {
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            if (chain.isNullOrEmpty()) throw CertificateException("Empty certificate chain")
            if (!MessageDigest.isEqual(digest(chain[0]), expected)) throw PinMismatchException("Certificate does not match the pin")
        }

        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            throw CertificateException("Client certificates are not accepted")
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    private class PinHostnameVerifier(private val expected: ByteArray) : HostnameVerifier {
        override fun verify(hostname: String?, session: SSLSession?): Boolean = try {
            val leaf = session?.peerCertificates?.firstOrNull() as? X509Certificate
            leaf != null && MessageDigest.isEqual(digest(leaf), expected)
        } catch (_: Exception) {
            false
        }
    }
}
