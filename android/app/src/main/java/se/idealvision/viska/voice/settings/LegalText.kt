package se.idealvision.viska.voice.settings

import android.content.Context
import se.idealvision.viska.voice.R

/** Dependencies and licenses use the same proper names in every locale. */
object LegalText {
    val THIRD_PARTY = listOf(
        R.string.third_party_androidx,
        R.string.third_party_camerax,
        R.string.third_party_zxing,
        R.string.third_party_okhttp,
        R.string.third_party_whisper,
        R.string.third_party_kotlin,
    )

    /** MIT license text of whisper.cpp and ggml, bundled in the APK. */
    const val WHISPER_LICENSE_ASSET = "licenses/whisper.cpp.txt"

    /** The bundled license text, or an empty string if the asset cannot be read. */
    fun readLicense(context: Context, asset: String): String =
        try {
            context.assets.open(asset).bufferedReader().use { it.readText() }.trim()
        } catch (e: java.io.IOException) {
            ""
        }
}
