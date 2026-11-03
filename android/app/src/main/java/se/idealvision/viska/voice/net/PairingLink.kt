package se.idealvision.viska.voice.net

import java.net.URI
import java.net.URLDecoder

/**
 * Pairing link shown as a QR code by Viska Desktop in host mode:
 * `viska-voice://pair?url=<https url>&token=<token>` (both values URL-encoded).
 *
 * [url] is always normalised to https:// (wss:// is accepted and rewritten) without trailing slash.
 * The token is a secret: [toString] masks it, and nothing may log it.
 */
data class PairingLink(val url: String, val token: String) {
    /** Host name of [url], e.g. `pc.tail1234.ts.net`. */
    val host: String get() = hostOf(url) ?: url

    /** Suggested server label: the host name up to the first dot. */
    val defaultLabel: String get() = host.substringBefore('.').ifBlank { host }

    override fun toString() = "PairingLink(url=$url, token=***)"

    companion object {
        const val SCHEME = "viska-voice"
        const val HOST = "pair"

        /** Returns null when [text] is not a valid pairing link. */
        fun parse(text: String?): PairingLink? {
            val s = text?.trim().orEmpty()
            val prefix = "$SCHEME://$HOST"
            if (!s.regionMatches(0, prefix, 0, prefix.length, ignoreCase = true)) return null
            val rest = s.substring(prefix.length)
            if (rest.isNotEmpty() && rest[0] != '?' && rest[0] != '/') return null
            val query = rest.substringAfter('?', "").substringBefore('#')
            val params = HashMap<String, String>()
            for (part in query.split('&')) {
                if (part.isEmpty()) continue
                val k = decode(part.substringBefore('=')) ?: return null
                val v = decode(part.substringAfter('=', "")) ?: return null
                if (k !in params) params[k] = v
            }
            val url = normaliseUrl(params["url"]) ?: return null
            val token = params["token"]?.trim().orEmpty()
            if (token.isEmpty()) return null
            return PairingLink(url, token)
        }

        /** Accepts https:// and wss:// only (wss is rewritten to https). */
        fun normaliseUrl(raw: String?): String? {
            var u = raw?.trim().orEmpty().trimEnd('/')
            if (u.startsWith("wss://", ignoreCase = true)) u = "https://" + u.substring(6)
            if (!u.startsWith("https://", ignoreCase = true)) return null
            u = "https://" + u.substring(8)
            return if (hostOf(u).isNullOrEmpty()) null else u
        }

        private fun hostOf(url: String): String? = try {
            URI(url).host
        } catch (e: Exception) {
            null
        }

        // '+' is kept literal so tokens containing it survive; spaces are encoded as %20.
        private fun decode(s: String): String? = try {
            URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")
        } catch (e: Exception) {
            null
        }

        /**
         * Applies a confirmed pairing to the selected server (or appends a new one).
         * Returns the updated list and the index of the paired, now active server.
         */
        fun apply(servers: List<ServerConfig>, activeIndex: Int, link: PairingLink, label: String, replaceActive: Boolean): Pair<List<ServerConfig>, Int> {
            val server = ServerConfig(label.trim().ifBlank { link.defaultLabel }, link.url, link.token)
            return if (replaceActive && activeIndex in servers.indices) {
                servers.toMutableList().apply { this[activeIndex] = server } to activeIndex
            } else {
                (servers + server) to servers.size
            }
        }
    }
}
