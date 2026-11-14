package se.idealvision.viska.voice.local

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.Closeable
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.min

fun interface SpeechDetector { fun segments(pcm: FloatArray): FloatArray }

data class TrimmedAudio(val pcm: FloatArray, val offsetMs: Long)

/** Keep all speech including internal pauses; trim only the outer edges with 300 ms padding. */
object SpeechTrimmer {
    fun trim(pcm: FloatArray, detector: SpeechDetector): TrimmedAudio? {
        if (pcm.isEmpty()) return null
        val edges = detector.segments(pcm)
        require(edges.size % 2 == 0) { "VAD returned unpaired boundaries" }
        if (edges.isEmpty()) return null
        val first = (edges.first() * 16000).toInt()
        val last = (edges.last() * 16000).toInt()
        val from = max(0, min(pcm.size, first - 4800))
        val to = max(from, min(pcm.size, last + 4800))
        return TrimmedAudio(pcm.copyOfRange(from, to), from * 1000L / 16000)
    }
}

/** 16 kHz mono PCM; caller selects an installed model, and separately installs the VAD model. */
class LocalTranscriber(
    private val store: ModelStore,
    private val modelId: String = "kb-whisper-small-ggml-q5",
    private val vadId: String = "silero-vad-v6.2.0",
    private val cleanup: TextCleanup,
) : Closeable {
    constructor(context: Context, modelId: String = "kb-whisper-small-ggml-q5") : this(
        ModelStore(context), modelId, "silero-vad-v6.2.0",
        context.assets.open("hallucinations.json").use(TextCleanup::parse))

    private val dispatcher = Dispatchers.Default.limitedParallelism(1)
    private var engine = 0L
    private var vad = 0L
    private var closed = false
    private val threads = min(4, max(1, Runtime.getRuntime().availableProcessors() - 1))
    suspend fun transcribe(pcm16: ShortArray, language: String, prompt: String? = null): LocalResult =
        transcribe(FloatArray(pcm16.size) { pcm16[it] / 32768f }, language, prompt)

    @OptIn(kotlinx.coroutines.InternalCoroutinesApi::class)
    suspend fun transcribe(pcm: FloatArray, language: String, prompt: String? = null): LocalResult = withContext(dispatcher) {
        check(!closed)
        coroutineContext.ensureActive()
        if (vad == 0L) vad = WhisperNative.nativeVadInit(requireNotNull(store.pathFor(vadId)) { "Install VAD model first" }.absolutePath)
        val trimmed = SpeechTrimmer.trim(pcm) { WhisperNative.nativeVadSpeech(vad, it) } ?: return@withContext LocalResult("", emptyList())
        coroutineContext.ensureActive()
        if (engine == 0L) engine = WhisperNative.nativeInit(requireNotNull(store.pathFor(modelId)) { "Install model first" }.absolutePath, threads)
        val handle = engine
        val cancellation = coroutineContext[Job]?.invokeOnCompletion(onCancelling = true, invokeImmediately = true) {
            if (it != null) WhisperNative.nativeAbort(handle)
        }
        try {
            coroutineContext.ensureActive()
            val segments = WhisperNative.nativeTranscribe(handle, trimmed.pcm, language, prompt)
                .map { it.copy(t0Ms = it.t0Ms + trimmed.offsetMs, t1Ms = it.t1Ms + trimmed.offsetMs) }
            coroutineContext.ensureActive()
            cleanup.clean(segments)
        } finally { cancellation?.dispose() }
    }
    suspend fun unload() = withContext(dispatcher) {
        if (engine != 0L) { WhisperNative.nativeFree(engine); engine = 0L }
        if (vad != 0L) { WhisperNative.nativeVadFree(vad); vad = 0L }
    }
    override fun close() {
        // Blocking close is only for teardown, never call from the dispatcher itself.
        kotlinx.coroutines.runBlocking { withContext(dispatcher) { unload(); closed = true } }
    }
}
