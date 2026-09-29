package se.idealvision.viska.voice.scan

import com.google.zxing.BarcodeFormat
import com.google.zxing.Binarizer
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import se.idealvision.viska.voice.net.PairingLink

/**
 * Decodes QR codes from an 8-bit luminance (Y) plane. Pure JVM, so it is unit-testable.
 * The decoded text may contain the pairing token: callers must never log it.
 */
object QrDecoder {
    private val hints = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        DecodeHintType.TRY_HARDER to true,
    )

    /**
     * [y] holds [height] rows of [rowStride] bytes, of which the first [width] are pixels.
     * QR detection is rotation invariant, so frames need no rotating. Tries Hybrid and GlobalHistogram
     * binarizers on the normal image, then on the inverted image (light code on dark background).
     */
    fun decode(y: ByteArray, width: Int, height: Int, rowStride: Int = width): String? {
        val source: LuminanceSource = PlanarYUVLuminanceSource(y, rowStride, height, 0, 0, width, height, false)
        return attempt(source) { HybridBinarizer(it) }
            ?: attempt(source) { GlobalHistogramBinarizer(it) }
            ?: attempt(source.invert()) { HybridBinarizer(it) }
            ?: attempt(source.invert()) { GlobalHistogramBinarizer(it) }
    }

    private fun attempt(source: LuminanceSource, binarizer: (LuminanceSource) -> Binarizer): String? {
        val reader = MultiFormatReader()
        return try {
            reader.decode(BinaryBitmap(binarizer(source)), hints).text
        } catch (e: ReaderException) {
            null
        } finally {
            reader.reset()
        }
    }

    sealed interface Result {
        data class Pairing(val link: PairingLink, val raw: String) : Result
        data object NotPairing : Result
    }

    fun classify(text: String): Result {
        val link = PairingLink.parse(text) ?: return Result.NotPairing
        return Result.Pairing(link, text.trim())
    }
}
