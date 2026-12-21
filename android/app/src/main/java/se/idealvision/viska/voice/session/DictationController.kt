package se.idealvision.viska.voice.session

import se.idealvision.viska.voice.R
import se.idealvision.viska.voice.ui.UiText
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import se.idealvision.viska.voice.audio.Recorder
import se.idealvision.viska.voice.lang.LanguageResolver
import se.idealvision.viska.voice.net.DictationClient
import se.idealvision.viska.voice.net.HealthChecker
import se.idealvision.viska.voice.net.ProofreadMode
import se.idealvision.viska.voice.net.Transport
import se.idealvision.viska.voice.settings.ViskaPrefs
import se.idealvision.viska.voice.local.ModelStore
import se.idealvision.viska.voice.local.LocalServices
import se.idealvision.viska.voice.proofread.OllamaCloud

data class HealthStatus(val label: String?, val rttMs: Long?, val online: Boolean, val checked: Boolean, val features: Set<String> = emptySet())

/** Shared recording/session glue for the IME, speech activity and recognition service. */
class DictationController(
    context: Context,
    private val scope: CoroutineScope,
    transport: Transport = Shared.transport,
) {
    private val app = context.applicationContext
    val prefs = ViskaPrefs(app)

    init { RecentSegments.deleteUnwantedFile(app, prefs) }

    val modelStore = se.idealvision.viska.voice.local.ModelDownloads.store(app)
    val session = DictationSession(transport, scope,
        localSpeech = se.idealvision.viska.voice.local.LocalSpeech { pcm, lang, prompt ->
            LocalServices.get(app, prefs.localModelFor(lang)).transcribe(pcm, lang, prompt)
        },
        localAvailable = { cfg ->
            modelStore.pathFor(cfg.localModelId) != null && modelStore.pathFor("silero-vad-v6.2.0") != null
        },
        cloudProofreader = OllamaCloud(app),
        promptLimit = { server -> HealthChecker().check(server.url, server.pin).maxPromptChars })
    private var recorder: Recorder? = null
    private var recordingOwner: Any? = null
    private var lastRecorder: Recorder? = null
    private var lastOwner: Any? = null
    private var pendingStart: Job? = null
    private var pendingOwner: Any? = null
    private var watcher: Job? = null
    private var healthJob: Job? = null
    private var knownServerUrl: String? = null
    private var knownFeatures: Set<String> = emptySet()

    private val _health = MutableStateFlow(HealthStatus(null, null, false, false))
    val health: StateFlow<HealthStatus> = _health

    private val _lang = MutableStateFlow(prefs.defaultLanguage())
    val lang: StateFlow<String> = _lang
    val supportedLangs: List<String> get() = LanguageResolver.parseSupported(prefs.followLanguages)

    fun toggleLang() {
        val next = LanguageResolver.toggle(_lang.value, supportedLangs)
        if (next == _lang.value) return
        _lang.value = next
        prefs.rememberLanguage(next)
        session.setLang(next)
    }

    fun hasMicPermission() =
        ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** Starts only with a configured server and exclusive microphone ownership. */
    fun begin(configure: (SessionConfig) -> SessionConfig = { it }) {
        val deadline = System.nanoTime() + 2_000_000_000L
        if (isBusy()) session.cancel()
        val previous = recorder ?: lastRecorder
        val previousOwner = recordingOwner ?: lastOwner
        end()
        session.reset()
        val configured = configure(prefs.sessionConfig())
        val cfg = configured.copy(
            localModelId = prefs.localModelFor(configured.lang),
            features = if (configured.engineMode == "server" && configured.server?.url == knownServerUrl)
                knownFeatures else emptySet(),
        )
        val invalid = DictationSession.invalidConfig(cfg)
        if (invalid != null) { session.failToStart(invalid); return }
        if (cfg.engineMode == "device" &&
            (modelStore.pathFor(cfg.localModelId) == null || modelStore.pathFor("silero-vad-v6.2.0") == null)) {
            session.failToStart(UiText.Res(R.string.local_model_missing)); return
        }
        // Only our own previous reader may be waited for; another controller must fail immediately.
        if (previousOwner != null && !RecordingGate.isOwnedBy(previousOwner) && previous?.isFinished == false) {
            session.failToStart(UiText.Res(R.string.microphone_busy)); return
        }
        val waitingForPrevious = previousOwner != null && previous?.isFinished == false
        val owner = Any()
        if (!waitingForPrevious) {
            if (!RecordingGate.tryAcquire(owner)) {
                session.failToStart(UiText.Res(R.string.dictation_busy)); return
            }
        }
        _lang.value = cfg.lang
        session.start(cfg)
        healthJob?.cancel()
        healthJob = scope.launch {
            val s = if (cfg.engineMode == "server") cfg.server else null
            val r = s?.let { HealthChecker().check(it.url, it.pin) }
            if (s?.url == prefs.activeServer?.url) {
                knownServerUrl = s?.url
                knownFeatures = if (r?.ok == true) r.features else emptySet()
                _health.value = if (r?.ok == true) HealthStatus(s.label, r.rttMs, true, true, r.features)
                    else HealthStatus(null, null, false, true)
            }
        }
        pendingOwner = owner
        pendingStart = scope.launch {
            var started = false
            try {
                if (waitingForPrevious) {
                    val remaining = ((deadline - System.nanoTime()) / 1_000_000).coerceAtLeast(0)
                    val finished = remaining > 0 && withContext(Dispatchers.IO) { previous!!.awaitFinished(remaining) }
                    if (!finished) {
                        session.reset(); session.failToStart(UiText.Res(R.string.microphone_busy))
                        return@launch
                    }
                    if (!RecordingGate.tryAcquire(owner)) {
                        session.reset(); session.failToStart(UiText.Res(R.string.dictation_busy))
                        return@launch
                    }
                }
                if (!RecordingGate.isOwnedBy(owner) || pendingOwner !== owner) return@launch
                val rec = Recorder(
                    onFrame = { session.onAudio(it) },
                    onError = { msg -> session.abort(msg, retryable = true) },
                    onFinished = { RecordingGate.release(owner) },
                )
                if (pendingOwner !== owner || session.state.value != SessionState.Recording) return@launch
                recordingOwner = owner
                recorder = rec
                lastRecorder = rec
                lastOwner = owner
                pendingOwner = null
                rec.start()
                started = true
                watcher = scope.launch {
                    session.state.collect { if (it != SessionState.Recording) recorder?.stop() }
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (started) recorder?.stop() else RecordingGate.release(owner)
                session.abort(UiText.Res(R.string.cannot_start_microphone), retryable = false)
            } finally {
                if (!started) {
                    if (recordingOwner === owner) { recordingOwner = null; recorder = null }
                    if (pendingOwner === owner) pendingOwner = null
                    RecordingGate.release(owner)
                }
            }
        }
    }

    fun stop() = session.stop()
    fun retry() { session.retry() }
    fun transcribeOnDevice() { session.transcribeOnDevice() }
    fun setProofread(mode: ProofreadMode) { prefs.proofread = mode; session.setProofread(mode) }

    fun cancel() {
        session.cancel()
        end()
    }

    /** Release recorder/watchers; the gate remains held until the audio thread exits. */
    fun end() {
        pendingStart?.cancel(); pendingStart = null
        pendingOwner?.let { RecordingGate.release(it) }; pendingOwner = null
        watcher?.cancel(); watcher = null
        // Let the bounded health probe finish even after a short recording.
        recorder?.stop(); recorder = null
        recordingOwner = null
        if (lastRecorder?.isFinished == true) { lastRecorder = null; lastOwner = null }
    }

    fun isBusy() = session.state.value.let { it == SessionState.Recording || it == SessionState.Transcribing }

    object Shared {
        val transport: Transport by lazy { DictationClient() }
    }
}
