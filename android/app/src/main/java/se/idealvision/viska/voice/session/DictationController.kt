package se.idealvision.viska.voice.session

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import se.idealvision.viska.voice.audio.Recorder
import se.idealvision.viska.voice.lang.LanguageResolver
import se.idealvision.viska.voice.net.DictationClient
import se.idealvision.viska.voice.net.HealthChecker
import se.idealvision.viska.voice.net.ProofreadMode
import se.idealvision.viska.voice.net.Transport
import se.idealvision.viska.voice.settings.ViskaPrefs

data class HealthStatus(val label: String?, val rttMs: Long?, val online: Boolean, val checked: Boolean)

/**
 * Glue shared by the IME's foreground service, the RECOGNIZE_SPEECH activity and the RecognitionService:
 * recorder + session + health. The IME path keeps one instance alive in [DictationRuntime].
 */
class DictationController(
    context: Context,
    private val scope: CoroutineScope,
    transport: Transport = Shared.transport,
) {
    private val app = context.applicationContext
    val prefs = ViskaPrefs(app)
    val session = DictationSession(transport, scope)
    private var recorder: Recorder? = null
    private var watcher: Job? = null
    private var healthJob: Job? = null

    private val _health = MutableStateFlow(HealthStatus(null, null, false, false))
    val health: StateFlow<HealthStatus> = _health

    private val _lang = MutableStateFlow(prefs.defaultLanguage())
    /** Language of the current utterance (shown as a chip). Toggling it is remembered as "last used". */
    val lang: StateFlow<String> = _lang

    /** Languages the chip may toggle between. */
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

    /** Starts recording + connecting. Caller must have checked [hasMicPermission]. */
    fun begin(configure: (SessionConfig) -> SessionConfig = { it }) {
        if (isBusy()) session.cancel() // tell the server to drop a previous utterance
        end()
        val cfg = configure(prefs.sessionConfig())
        _lang.value = cfg.lang
        session.start(cfg)
        val rec = Recorder(
            onFrame = { session.onAudio(it) },
            onError = { msg -> session.abort(msg, retryable = true) },
        )
        recorder = rec
        rec.start()
        watcher = scope.launch {
            session.state.collect { if (it != SessionState.Recording) recorder?.stop() }
        }
        healthJob = scope.launch {
            _health.value = HealthStatus(null, null, false, false)
            val s = cfg.server
            val r = s?.takeIf { it.url.isNotBlank() && it.token.isNotBlank() }?.let { HealthChecker().check(it.url) }
            _health.value = if (r?.ok == true) HealthStatus(s.label, r.rttMs, true, true)
                else HealthStatus(null, null, false, true)
        }
    }

    fun stop() = session.stop()
    fun retry() { session.retry() }
    fun setProofread(mode: ProofreadMode) { prefs.proofread = mode; session.setProofread(mode) }

    fun cancel() {
        session.cancel()
        end()
    }

    /** Release recorder/watchers (does not touch session result state). */
    fun end() {
        watcher?.cancel(); watcher = null
        healthJob?.cancel(); healthJob = null
        recorder?.stop(); recorder = null
    }

    fun isBusy() = session.state.value.let { it == SessionState.Recording || it == SessionState.Transcribing }

    object Shared {
        val transport: Transport by lazy { DictationClient() }
    }
}
