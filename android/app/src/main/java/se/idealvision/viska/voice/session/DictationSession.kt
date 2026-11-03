package se.idealvision.viska.voice.session

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import se.idealvision.viska.voice.audio.SilenceDetector
import se.idealvision.viska.voice.net.Connection
import se.idealvision.viska.voice.net.DictationResult
import se.idealvision.viska.voice.net.ProofreadMode
import se.idealvision.viska.voice.net.Protocol
import se.idealvision.viska.voice.net.ServerConfig
import se.idealvision.viska.voice.net.ServerMessage
import se.idealvision.viska.voice.net.Transport
import se.idealvision.viska.voice.net.TransportListener

data class SessionConfig(
    val server: ServerConfig?,
    val lang: String = "sv",
    val proofread: ProofreadMode = ProofreadMode.INTUITIVE,
    /** Custom proofreading instructions; null = the host's own prompt. */
    val proofreadPrompt: String? = null,
    /** 0 disables silence auto-stop. */
    val silenceSeconds: Double = 2.0,
    /** Longest utterance in seconds; capped at 599.5 s (see [DictationLimits]). Reaching it acts like Stop. */
    val maxAudioSeconds: Double = DictationLimits.HOST_LIMIT_SECONDS,
)

sealed interface SessionState {
    data object Idle : SessionState
    data object Recording : SessionState
    data object Transcribing : SessionState
    data class Done(val result: DictationResult) : SessionState
    data class Error(val message: String, val retryable: Boolean) : SessionState
}

sealed interface ConnState {
    data object None : ConnState
    data class Connecting(val server: ServerConfig) : ConnState
    data class Connected(val server: ServerConfig) : ConnState
    data class Failed(val reason: String) : ConnState
}

/**
 * One dictation utterance: buffers audio, streams it to the selected server and retains
 * the buffer until a result arrives so the user can retry explicitly.
 *
 * Audio is pushed in via [onAudio] (any thread). All state changes are serialised by a lock.
 */
class DictationSession(
    private val transport: Transport,
    private val scope: CoroutineScope,
    private val connectTimeoutMs: Long = 3000,
    private val resultTimeoutMs: Long = 45_000,
    private val maxQueuedBytes: Long = 2_000_000,
    private val autoRecover: Boolean = true,
    private val autoRetryDelayMs: Long = 800,
) {
    private val lock = Any()
    private val _state = MutableStateFlow<SessionState>(SessionState.Idle)
    private val _conn = MutableStateFlow<ConnState>(ConnState.None)
    private val _level = MutableStateFlow(0f)
    private val _audioMs = MutableStateFlow(0L)
    val state: StateFlow<SessionState> = _state
    val connection: StateFlow<ConnState> = _conn
    val level: StateFlow<Float> = _level
    val audioMs: StateFlow<Long> = _audioMs
    private val _maxMs = MutableStateFlow(0L)
    /** Length limit of the current utterance in ms (for the countdown). */
    val maxMs: StateFlow<Long> = _maxMs

    private var cfg = SessionConfig(null)
    /** Language chosen by the user after recording began; sent with `end` only when set. */
    private var langOverride: String? = null
    private val chunks = ArrayList<ByteArray>()
    private var bytes = 0L
    private var sent = 0
    private var conn: Connection? = null
    private var gen = 0
    private var open = false
    private var ended = false
    private var endSent = false
    private var allFailed = false
    private var autoRetried = false
    private var lastError: String? = null
    private var detector = SilenceDetector(0)
    private var maxBytes = DictationLimits.maxBytes(DictationLimits.HOST_LIMIT_SECONDS)
    private var timeoutJob: Job? = null
    private var pumpJob: Job? = null

    /** Total buffered audio (test/diagnostics). */
    val bufferedBytes: Long get() = synchronized(lock) { bytes }

    fun start(config: SessionConfig) = synchronized(lock) {
        teardownLocked()
        cfg = config
        langOverride = null
        chunks.clear(); bytes = 0; sent = 0
        ended = false; endSent = false; allFailed = false; autoRetried = false; lastError = null
        detector = SilenceDetector((config.silenceSeconds * 1000).toLong())
        maxBytes = DictationLimits.maxBytes(config.maxAudioSeconds)
        _maxMs.value = maxBytes / (DictationLimits.BYTES_PER_SECOND / 1000)
        _audioMs.value = 0; _level.value = 0f
        _state.value = SessionState.Recording
        val invalid = when {
            config.server == null || config.server.url.isBlank() -> "Ingen server aktiverad"
            config.server.token.isBlank() -> "Ange token för servern i Viska Voice-inställningarna."
            else -> null
        }
        if (invalid != null) {
            allFailed = true
            _conn.value = ConnState.Failed(invalid)
            lastError = invalid
        } else connectLocked()
    }

    /** Push one PCM16 frame. Safe from the recorder thread. */
    fun onAudio(input: ByteArray): Unit = synchronized(lock) {
        if (_state.value != SessionState.Recording) return
        // Never exceed the byte budget (max length, and always below the host's 600 s limit).
        val room = (maxBytes - bytes).toInt().coerceAtLeast(0) and 1.inv()
        val frame = if (input.size > room) input.copyOf(room) else input
        if (frame.isNotEmpty()) {
            chunks.add(frame)
            bytes += frame.size
            _audioMs.value = bytes / 32
        }
        val silent = frame.isNotEmpty() && detector.onFrame(frame)
        _level.value = SilenceDetector.level(detector.lastRms)
        if (open) pumpLocked()
        if (silent || bytes >= maxBytes - 1) stopLocked() // -1: tolerate one odd byte
    }

    /** Change Rå/Intuitiv for the current utterance; sent with `end` (also on resends). */
    fun setProofread(mode: ProofreadMode): Unit = synchronized(lock) { cfg = cfg.copy(proofread = mode) }

    /** Change the language for the current utterance; sent with `end` (also on resends). */
    fun setLang(lang: String): Unit = synchronized(lock) { langOverride = lang }

    /** User pressed stop (or auto-stop): send end and wait for the result. */
    fun stop() = synchronized(lock) { stopLocked() }

    private fun stopLocked() {
        if (_state.value != SessionState.Recording) return
        ended = true
        _level.value = 0f
        _state.value = SessionState.Transcribing
        when {
            allFailed -> giveUpLocked()
            open -> pumpLocked()
            // else: still connecting; onOpen will flush everything + end.
        }
    }

    /** Discard everything; tells the server to drop the audio. */
    fun cancel() = synchronized(lock) {
        if (open) conn?.sendText(Protocol.encodeCancel())
        teardownLocked(graceful = true)
        chunks.clear(); bytes = 0; sent = 0
        _state.value = SessionState.Idle
        _conn.value = ConnState.None
    }

    /** After an Error: resend the buffered utterance (start + audio + end) to the selected server. */
    fun retry(): Unit = synchronized(lock) {
        val s = _state.value
        if (s !is SessionState.Error || !s.retryable) return
        teardownLocked()
        // A language picked with the chip after the failure must reach the host in `start` (the host
        // may reject the original language already there).
        langOverride?.let { cfg = cfg.copy(lang = it); langOverride = null }
        ended = true; endSent = false; allFailed = false; autoRetried = true; sent = 0
        _state.value = SessionState.Transcribing
        if (cfg.server?.let { it.url.isNotBlank() && it.token.isNotBlank() } != true) finalErrorLocked() else connectLocked()
    }

    /** Fatal local failure (e.g. microphone error): stop and show [message] without retry. */
    fun abort(message: String, retryable: Boolean = false) = synchronized(lock) {
        if (!isActive()) return@synchronized
        teardownLocked()
        _state.value = SessionState.Error(message, retryable && bytes > 0)
        if (retryable && bytes > 0) { ended = true; allFailed = true }
    }

    /** The dictation could not even be started (e.g. the foreground service was refused). */
    fun failToStart(message: String) = synchronized(lock) {
        if (_state.value == SessionState.Idle) _state.value = SessionState.Error(message, false)
    }

    /** Back to Idle after the result has been consumed. */
    fun reset() = synchronized(lock) {
        teardownLocked()
        chunks.clear(); bytes = 0; sent = 0
        _state.value = SessionState.Idle
        _conn.value = ConnState.None
    }

    /** Snapshot of the whole utterance (PCM16 LE), e.g. for tests or the RecognitionService. */
    fun bufferedAudio(): ByteArray = synchronized(lock) {
        val out = ByteArray(bytes.toInt()); var p = 0
        for (c in chunks) { System.arraycopy(c, 0, out, p, c.size); p += c.size }
        out
    }

    // ---- internals (lock held) ----

    private fun teardownLocked(graceful: Boolean = false) {
        gen++
        timeoutJob?.cancel(); timeoutJob = null
        pumpJob?.cancel(); pumpJob = null
        conn?.let { if (graceful) it.close() else it.abort() }
        conn = null
        open = false
    }

    private fun connectLocked() {
        teardownLocked()
        sent = 0; endSent = false
        val server = cfg.server ?: return
        val myGen = gen
        _conn.value = ConnState.Connecting(server)
        val url = Protocol.dictateUrl(server.url)
        if (url == null) { failAttemptLocked("Ogiltig adress för ${server.label}"); return }
        val listener = object : TransportListener {
            override fun onOpen() = synchronized(lock) { if (myGen == gen) onOpenLocked() }
            override fun onText(text: String) = synchronized(lock) { if (myGen == gen) onTextLocked(text) }
            override fun onClosed() = synchronized(lock) {
                if (myGen == gen && isActive()) failAttemptLocked("Anslutningen stängdes")
            }
            override fun onFailure(reason: String) = synchronized(lock) {
                if (myGen == gen && isActive()) failAttemptLocked(reason)
            }
        }
        conn = try {
            transport.open(url, server.token, listener)
        } catch (e: Exception) {
            failAttemptLocked(e.message ?: "Kunde inte ansluta"); return
        }
        timeoutJob = scope.launch {
            delay(connectTimeoutMs)
            synchronized(lock) { if (myGen == gen && !open) failAttemptLocked("Timeout vid anslutning till ${server.label}") }
        }
    }

    private fun isActive() = _state.value.let { it == SessionState.Recording || it == SessionState.Transcribing }

    private fun onOpenLocked() {
        open = true
        timeoutJob?.cancel(); timeoutJob = null
        val c = conn ?: return
        _conn.value = ConnState.Connected(cfg.server!!)
        c.sendText(Protocol.encodeStart(cfg.lang, cfg.proofread, prompt = cfg.proofreadPrompt))
        pumpLocked()
    }

    /** Flush unsent audio (with back-pressure); send end once everything is out and stop was requested. */
    private fun pumpLocked() {
        val c = conn ?: return
        val myGen = gen
        while (sent < chunks.size) {
            if (c.queuedBytes() > maxQueuedBytes) {
                if (pumpJob?.isActive != true) {
                    pumpJob = scope.launch {
                        delay(100)
                        synchronized(lock) {
                            // Clear first: pumpLocked must be able to schedule the next poll when the
                            // socket is still backed up (large buffers, e.g. a 10-minute resend).
                            pumpJob = null
                            if (myGen == gen && open) pumpLocked()
                        }
                    }
                }
                return
            }
            if (!c.sendBinary(chunks[sent])) { failAttemptLocked("Kunde inte skicka ljud"); return }
            sent++
        }
        if (ended && !endSent) {
            endSent = true
            if (!c.sendText(Protocol.encodeEnd(cfg.proofread, langOverride))) { failAttemptLocked("Kunde inte skicka slut"); return }
            timeoutJob?.cancel()
            timeoutJob = scope.launch {
                // Long dictations need longer on the host: allow +25 % of the audio duration.
                delay(resultTimeoutMs + bytes / 32 / 4)
                synchronized(lock) { if (myGen == gen) failAttemptLocked("Timeout: inget svar från servern") }
            }
        }
    }

    private fun onTextLocked(text: String) {
        if (!isActive()) return
        when (val m = Protocol.decode(text)) {
            is ServerMessage.Result -> finishLocked(m.result)
            is ServerMessage.Error -> when (m.code) {
                "empty_audio" -> finishLocked(DictationResult("", "", false, null, 0, null))
                "too_long" -> {
                    teardownLocked(graceful = true)
                    _state.value = SessionState.Error("Inspelningen är för lång (max 10 minuter)", false)
                    chunks.clear(); bytes = 0
                }
                "model_not_installed" -> {
                    // Keep the audio: the user can
                    // switch the language chip and press "Försök igen". Can also arrive while still recording.
                    val lang = if (endSent) langOverride ?: cfg.lang else cfg.lang
                    teardownLocked(graceful = true)
                    _state.value = SessionState.Error("Värden har ingen modell installerad för ${langName(lang)}", true)
                }
                else -> failAttemptLocked("${m.code}: ${m.message}")
            }
            else -> Unit // ready / unknown: informational
        }
    }

    private fun finishLocked(r: DictationResult) {
        teardownLocked(graceful = true)
        chunks.clear(); bytes = 0; sent = 0
        _state.value = SessionState.Done(r)
    }

    private fun failAttemptLocked(reason: String) {
        lastError = reason
        teardownLocked()
        allFailed = true
        _conn.value = ConnState.Failed(reason)
        // Keep recording locally; surface the error only on stop.
        if (ended) giveUpLocked()
    }

    /** The selected server failed after stop: resend the whole utterance ONCE (4G blip), then surface the error. */
    private fun giveUpLocked() {
        if (autoRecover && !autoRetried && cfg.server != null) {
            autoRetried = true
            val myGen = gen
            timeoutJob?.cancel()
            timeoutJob = scope.launch {
                delay(autoRetryDelayMs)
                synchronized(lock) {
                    if (myGen == gen && _state.value == SessionState.Transcribing) {
                        allFailed = false
                        connectLocked()
                    }
                }
            }
        } else finalErrorLocked()
    }

    private fun finalErrorLocked() {
        _state.value = SessionState.Error(
            if (lastError == "Ingen server aktiverad" || lastError == "Ange token för servern i Viska Voice-inställningarna.")
                lastError!! else "Kunde inte nå servern: ${lastError ?: "okänt fel"}",
            cfg.server?.let { it.url.isNotBlank() && it.token.isNotBlank() } == true,
        )
    }
}

private fun langName(code: String) = when (code) {
    "sv" -> "svenska"
    "en" -> "engelska"
    "auto" -> "automatiskt språkval"
    else -> code
}
