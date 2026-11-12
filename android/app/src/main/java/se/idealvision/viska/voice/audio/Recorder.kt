package se.idealvision.viska.voice.audio

import se.idealvision.viska.voice.R
import se.idealvision.viska.voice.ui.UiText
import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.concurrent.thread

/** Records 16 kHz mono PCM16 and delivers exact 100 ms frames (3200 bytes) on a worker thread. */
class Recorder(
    private val onFrame: (ByteArray) -> Unit,
    private val onError: (UiText) -> Unit,
    private val onFinished: () -> Unit = {},
) {
    @Volatile private var running = false
    private var worker: Thread? = null

    @SuppressLint("MissingPermission") // caller checks RECORD_AUDIO
    fun start() {
        if (running) return
        running = true
        worker = thread(name = "viska-recorder", isDaemon = true) {
            try { loop() } finally { onFinished() }
        }
    }

    @SuppressLint("MissingPermission")
    private fun loop() {
        val minBuf = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, FRAME_BYTES * 4),
            )
        } catch (e: Exception) {
            running = false
            onError(UiText.Res(R.string.cannot_start_microphone)); return
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release(); running = false
            onError(UiText.Res(R.string.microphone_not_initialized)); return
        }
        try {
            rec.startRecording()
            var buf = ByteArray(FRAME_BYTES)
            var filled = 0
            while (running) {
                val n = rec.read(buf, filled, FRAME_BYTES - filled)
                if (n < 0) { onError(UiText.Res(R.string.microphone_error_code, listOf(n))); break }
                filled += n
                if (filled == FRAME_BYTES) {
                    onFrame(buf)
                    buf = ByteArray(FRAME_BYTES)
                    filled = 0
                }
            }
        } catch (t: Throwable) {
            onError(UiText.Res(R.string.microphone_error_detail, listOf(UiText.Raw(t.message ?: t.javaClass.simpleName))))
        } finally {
            try { rec.stop() } catch (_: Exception) {}
            rec.release()
            running = false
        }
    }

    fun stop() {
        running = false
        awaitFinished(500)
    }

    /** Waits for the audio thread to release AudioRecord; never call with a long timeout on the UI thread. */
    fun awaitFinished(timeoutMs: Long): Boolean {
        val w = worker ?: return true
        if (w === Thread.currentThread()) return false
        try { w.join(timeoutMs) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
        return !w.isAlive
    }

    val isFinished: Boolean get() = worker?.isAlive != true

    companion object {
        const val RATE = 16000
        const val FRAME_BYTES = 3200
    }
}
