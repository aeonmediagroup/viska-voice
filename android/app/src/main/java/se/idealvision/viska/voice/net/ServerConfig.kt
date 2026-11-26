package se.idealvision.viska.voice.net

/**
 * One Viska host. [pin] is empty for hosts reached over a normally verified certificate
 * (Tailscale, Caddy); otherwise `cert-sha256:<base64url>` of the host's self-signed certificate
 * (see [PinnedTls]). The token is a secret and is masked by [toString].
 */
data class ServerConfig(val label: String, val url: String, val token: String = "", val pin: String = "") {
    override fun toString() = "ServerConfig(label=$label, url=$url, token=***, pin=${if (pin.isEmpty()) "-" else pin})"

    /** The name to show to the user: the label, or the host of the address when the label is empty. */
    val displayName: String
        get() = label.trim().ifEmpty {
            val host = try { java.net.URI(if (url.contains("://")) url.trim() else "https://${url.trim()}").host } catch (_: Exception) { null }
            host ?: url.trim()
        }
}
