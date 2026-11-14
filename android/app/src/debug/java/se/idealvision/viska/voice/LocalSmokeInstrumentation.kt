package se.idealvision.viska.voice

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import kotlinx.coroutines.runBlocking
import se.idealvision.viska.voice.local.LocalTranscriber
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Debug-only: files/local-in.pcm -> cache/local-smoke.txt; model id from -e model. */
class LocalSmokeInstrumentation : Instrumentation() {
    private var model = "kb-whisper-small-ggml-q5"
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        model = arguments?.getString("model") ?: model
        start()
    }

    override fun onStart() {
        super.onStart()
        Thread({ smoke() }, "local-smoke").start()
    }

    private fun smoke() {
        try {
            val bytes = targetContext.filesDir.resolve("local-in.pcm").readBytes()
            require(bytes.size % 2 == 0) { "Expected 16 kHz mono s16le PCM" }
            val input = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            val pcm = ShortArray(input.remaining()); input.get(pcm)
            val start = System.nanoTime()
            val result = LocalTranscriber(targetContext, model).use { transcriber ->
                runBlocking { transcriber.transcribe(pcm, "sv") }
            }
            val seconds = (System.nanoTime() - start) / 1e9
            val duration = pcm.size / 16000.0
            val report = "model=$model\naudio_s=$duration\ntime_s=$seconds\nrtf=${seconds / duration}\ntext=${result.text}\n"
            targetContext.cacheDir.resolve("local-smoke.txt").writeText(report)
            finish(Activity.RESULT_OK, Bundle().apply { putString("report", report) })
        } catch (error: Throwable) {
            targetContext.cacheDir.resolve("local-smoke.txt").writeText("error=${error.stackTraceToString()}")
            finish(Activity.RESULT_CANCELED, Bundle().apply { putString("error", error.stackTraceToString()) })
        }
    }
}
