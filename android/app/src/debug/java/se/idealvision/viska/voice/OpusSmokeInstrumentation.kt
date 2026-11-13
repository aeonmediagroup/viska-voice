package se.idealvision.viska.voice

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import se.idealvision.viska.voice.audio.OggOpusEncoder
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.sin

/**
 * Debug-only smoke test for the Opus encoder on a real device or emulator:
 * `adb shell am instrument -w se.idealvision.viska.voice/.OpusSmokeInstrumentation`.
 * Encodes files/opus-in.pcm (PCM16 16 kHz mono) when present, otherwise a 2 s tone,
 * and writes cache/opus-smoke.ogg. Declared in src/debug/AndroidManifest.xml only.
 */
class OpusSmokeInstrumentation : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        super.onStart()
        var encoder: OggOpusEncoder? = null
        try {
            encoder = OggOpusEncoder()
            val output = ByteArrayOutputStream()
            val input = targetContext.filesDir.resolve("opus-in.pcm")
            val source = if (input.exists()) input.readBytes() else ByteArray(64000).also { pcm ->
                repeat(32000) { index ->
                    val sample = (sin(2 * PI * 440 * index / 16000) * 12000).toInt()
                    pcm[index * 2] = sample.toByte()
                    pcm[index * 2 + 1] = (sample ushr 8).toByte()
                }
            }
            // Same 100 ms frames as the recorder delivers.
            var offset = 0
            while (offset < source.size) {
                val end = minOf(source.size, offset + 3200) and 1.inv()
                if (end <= offset) break
                output.write(encoder.encode(source.copyOfRange(offset, end)))
                offset = end
            }
            output.write(encoder.finish())
            val audio = output.toByteArray()
            targetContext.cacheDir.resolve("opus-smoke.ogg").writeBytes(audio)
            finish(Activity.RESULT_OK, Bundle().apply { putInt("bytes", audio.size); putInt("pcm_bytes", source.size); putString("codec", encoder.codec) })
        } catch (e: Exception) {
            finish(Activity.RESULT_CANCELED, Bundle().apply { putString("error", e.javaClass.simpleName) })
        } finally { encoder?.release() }
    }
}
