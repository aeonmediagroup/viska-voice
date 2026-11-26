package se.idealvision.viska.voice.net

import org.junit.Assert.*
import org.junit.Test

class PairingLinkTest {
    @Test fun validLink() {
        val l = PairingLink.parse("viska-voice://pair?url=https://pc.tail1.ts.net&token=abc123")!!
        assertEquals("https://pc.tail1.ts.net", l.url)
        assertEquals("abc123", l.token)
        assertEquals("pc.tail1.ts.net", l.host)
        assertEquals("pc", l.defaultLabel)
    }

    @Test fun ipAddressLabelIsTheWholeAddress() {
        val l = PairingLink.parse("viska-voice://pair?url=https://192.168.1.20:8766&token=abc123")!!
        assertEquals("192.168.1.20", l.defaultLabel)
    }

    @Test fun urlEncodedValues() {
        val l = PairingLink.parse("  viska-voice://pair?url=https%3A%2F%2Fpc.tail1.ts.net%3A8443%2F&token=a%2Bb%2Fc%3D%3D+d  ")!!
        assertEquals("https://pc.tail1.ts.net:8443", l.url)
        assertEquals("a+b/c==+d", l.token)
    }

    @Test fun wssIsNormalisedToHttps() {
        assertEquals("https://h.ts.net", PairingLink.parse("viska-voice://pair?url=wss%3A%2F%2Fh.ts.net&token=t")!!.url)
    }

    @Test fun rejectsWrongSchemeAndHost() {
        assertNull(PairingLink.parse("https://pair?url=https://h.ts.net&token=t"))
        assertNull(PairingLink.parse("viska://pair?url=https://h.ts.net&token=t"))
        assertNull(PairingLink.parse("viska-voice://other?url=https://h.ts.net&token=t"))
        assertNull(PairingLink.parse(null))
    }

    @Test fun rejectsMissingOrEmptyToken() {
        assertNull(PairingLink.parse("viska-voice://pair?url=https://h.ts.net"))
        assertNull(PairingLink.parse("viska-voice://pair?url=https://h.ts.net&token="))
    }

    @Test fun rejectsInsecureOrMissingUrl() {
        assertNull(PairingLink.parse("viska-voice://pair?url=http://h.ts.net&token=t"))
        assertNull(PairingLink.parse("viska-voice://pair?url=ws://h.ts.net&token=t"))
        assertNull(PairingLink.parse("viska-voice://pair?token=t"))
        assertNull(PairingLink.parse("viska-voice://pair?url=https://&token=t"))
    }

    @Test fun toStringMasksToken() {
        assertFalse(PairingLink("https://h.ts.net", "secret").toString().contains("secret"))
    }

    @Test fun applyReplacesActiveOrAddsWithOwnToken() {
        val old = listOf(ServerConfig("A", "https://a", "old-a"), ServerConfig("B", "https://b", "old-b"))
        val link = PairingLink("https://pc.ts.net", "paired")
        val replacement = PairingLink.apply(old, 1, link, "pc", replaceActive = true)
        assertEquals(old[0], replacement.first[0])
        assertEquals(ServerConfig("pc", link.url, "paired"), replacement.first[1])
        assertEquals(1, replacement.second)
        val added = PairingLink.apply(old, 1, link, " Ny ", replaceActive = false)
        assertEquals(old + ServerConfig("Ny", link.url, "paired"), added.first)
        assertEquals(2, added.second)
        assertEquals(0, PairingLink.apply(emptyList(), -1, link, "", true).second)
    }

    private val pin = "cert-sha256:" + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32) { it.toByte() })
    private fun enc(v: String) = java.net.URLEncoder.encode(v, "UTF-8")

    @Test fun linkWithoutPinHasEmptyPin() {
        assertEquals("", PairingLink.parse("viska-voice://pair?url=https://pc.ts.net&token=t")!!.pin)
    }

    @Test fun validPinIsParsedAndApplied() {
        val l = PairingLink.parse("viska-voice://pair?url=${enc("https://192.168.1.20:8766")}&token=t&pin=${enc(pin)}")!!
        assertEquals("https://192.168.1.20:8766", l.url)
        assertEquals(pin, l.pin)
        assertFalse(l.toString().contains("token=t,"))
        val (servers, index) = PairingLink.apply(emptyList(), -1, l, "Hem", false)
        assertEquals(ServerConfig("Hem", l.url, "t", pin), servers[index])
    }

    @Test fun invalidPinMakesTheWholeLinkInvalid() {
        val base = "viska-voice://pair?url=https://192.168.1.20:8766&token=t&pin="
        val digest = pin.removePrefix("cert-sha256:")
        assertNull(PairingLink.parse(base + enc("cert-sha256:" + digest.dropLast(1)))) // too short
        assertNull(PairingLink.parse(base + enc("cert-sha256:" + digest + "A"))) // too long
        assertNull(PairingLink.parse(base + enc("sha256:$digest"))) // wrong prefix
        assertNull(PairingLink.parse(base + enc("CERT-SHA256:$digest"))) // prefix is case sensitive
        assertNull(PairingLink.parse(base + enc("cert-sha256:" + digest.dropLast(1) + "+"))) // wrong alphabet
        assertNull(PairingLink.parse(base + enc("cert-sha256:" + digest.dropLast(1) + "="))) // padding char
        assertNull(PairingLink.parse(base + enc("cert-sha256:" + digest.dropLast(1) + "B"))) // non-canonical last char
        assertNull(PairingLink.parse(base + enc(digest))) // no prefix
        assertNull(PairingLink.parse(base)) // present but empty
    }

    @Test fun pinWithHttpUrlIsNotALink() {
        assertNull(PairingLink.parse("viska-voice://pair?url=${enc("http://192.168.1.20:8766")}&token=t&pin=${enc(pin)}"))
        assertNull(PairingLink.parse("viska-voice://pair?url=${enc("ws://192.168.1.20:8766")}&token=t&pin=${enc(pin)}"))
    }
}
