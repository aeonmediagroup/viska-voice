package se.idealvision.viska.voice.scan

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.*
import org.junit.Test

class QrDecoderTest {
    private val link = "viska-voice://pair?url=https%3A%2F%2Fpc.tail1.ts.net&token=abc%2B123"

    /** Renders [text] as a Y plane: dark modules 0, light 255, [scale] px per module, 4-module quiet zone. */
    private fun render(text: String, scale: Int = 6, invert: Boolean = false, pad: Int = 0): Frame {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 4))
        val w = m.width * scale + pad
        val h = m.height * scale
        val y = ByteArray(w * h)
        for (py in 0 until h) for (px in 0 until m.width * scale) {
            val dark = m.get(px / scale, py / scale)
            val v = if (dark != invert) 0 else 255
            y[py * w + px] = v.toByte()
        }
        // Extra stride bytes (pad) stay 0 and must be ignored.
        return Frame(y, m.width * scale, h, w)
    }

    private data class Frame(val y: ByteArray, val w: Int, val h: Int, val stride: Int)

    @Test fun decodesNormalCodeAndParsesLink() {
        val (y, w, h) = render(link)
        val text = QrDecoder.decode(y, w, h)!!
        val r = QrDecoder.classify(text) as QrDecoder.Result.Pairing
        assertEquals("https://pc.tail1.ts.net", r.link.url)
        assertEquals("abc+123", r.link.token)
    }

    @Test fun decodesInvertedColours() {
        val (y, w, h) = render(link, invert = true)
        val text = QrDecoder.decode(y, w, h)
        assertEquals(link, text)
        assertTrue(QrDecoder.classify(text!!) is QrDecoder.Result.Pairing)
    }

    @Test fun honoursRowStride() {
        val f = render(link, pad = 16)
        assertEquals(link, QrDecoder.decode(f.y, f.w, f.h, f.stride))
    }

    @Test fun rejectsNonPairingCode() {
        val (y, w, h) = render("https://example.com/hello")
        val text = QrDecoder.decode(y, w, h)
        assertEquals("https://example.com/hello", text)
        assertEquals(QrDecoder.Result.NotPairing, QrDecoder.classify(text!!))
    }

    @Test fun blankFrameGivesNothing() {
        assertNull(QrDecoder.decode(ByteArray(200 * 200) { 127 }, 200, 200))
    }
}
