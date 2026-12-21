package se.idealvision.viska.voice.session

import se.idealvision.viska.voice.R
import se.idealvision.viska.voice.ui.UiText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import se.idealvision.viska.voice.local.LocalSpeech
import se.idealvision.viska.voice.local.LocalProgressiveSegmenter
import se.idealvision.viska.voice.proofread.CloudProofreader
import se.idealvision.viska.voice.proofread.CloudKeyRejected
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import se.idealvision.viska.voice.audio.AudioEncoder
import se.idealvision.viska.voice.audio.AudioEncoders
import se.idealvision.viska.voice.audio.SilenceDetector
import se.idealvision.viska.voice.net.Connection
import se.idealvision.viska.voice.net.DictationResult
import se.idealvision.viska.voice.net.ProofreadMode
import se.idealvision.viska.voice.net.Protocol
import se.idealvision.viska.voice.settings.ViskaPrefs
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
    val progressive: Boolean = false,
    val showPartials: Boolean = false,
    val features: Set<String> = emptySet(),
    val engineMode: String = "server",
    val localModelId: String = "kb-whisper-small-ggml-q5",
    val localProgressive: Boolean = true,
    val deviceFallbackAuto: Boolean = false,
    val cloudProofread: Boolean = true,
    val cloudProofreadModel: String = ViskaPrefs.DEFAULT_CLOUD_PROOFREAD_MODEL,
    val ollamaKey: String? = null,
    /**
     * Servers to try, in this order, when [server] fails (see [DictationSession]). They get the whole
     * utterance as PCM16 and no progressive mode. Empty = no automatic switch.
     */
    val fallbackServers: List<ServerConfig> = emptyList(),
) {
    // Never expose secrets via diagnostic/log output, including accidental data-class printing.
    override fun toString(): String = "SessionConfig(engineMode=$engineMode, lang=$lang, proofread=$proofread)"
}

sealed interface SessionState {
    data object Idle : SessionState
    data object Recording : SessionState
    data object Transcribing : SessionState
    data class Done(val result: DictationResult) : SessionState
    /**
     * [holdsAudio]: the utterance is still here, to resend ([retryable]) or to transcribe on the phone
     * (after a rejected token only the latter).
     */
    data class Error(val message: UiText, val retryable: Boolean, val holdsAudio: Boolean = retryable) : SessionState
}

sealed interface ConnState {
    data object None : ConnState
    data class Connecting(val server: ServerConfig) : ConnState
    data class Connected(val server: ServerConfig) : ConnState
    data class Failed(val reason: UiText) : ConnState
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
    private val queuePollMs: Long = 200,
    private val uploadStallMs: Long = 60_000,
    private val encoderFactory: (Set<String>) -> AudioEncoder = AudioEncoders::create,
    private val localSpeech: LocalSpeech? = null,
    private val localAvailable: (SessionConfig) -> Boolean = { false },
    private val cloudProofreader: CloudProofreader? = null,
    /** The longest prompt a server accepts; only asked for a prompt longer than older servers take. */
    private val promptLimit: suspend (ServerConfig) -> Int = { Protocol.LEGACY_MAX_PROMPT_CHARS },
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
    private val _partialText = MutableStateFlow("")
    val partialText: StateFlow<String> = _partialText
    private val _canTranscribeOnDevice = MutableStateFlow(false)
    val canTranscribeOnDevice: StateFlow<Boolean> = _canTranscribeOnDevice
    val engineMode: String get() = synchronized(lock) { cfg.engineMode }
    private val _progressiveGranted = MutableStateFlow(false)
    val progressiveGranted: StateFlow<Boolean> = _progressiveGranted
    private var lastPartialSeq = Long.MIN_VALUE
    private val _maxMs = MutableStateFlow(0L)
    /** Length limit of the current utterance in ms (for the countdown). */
    val maxMs: StateFlow<Long> = _maxMs

    private var cfg = SessionConfig(null)
    /** Language chosen by the user after recording began; sent with `end` only when set. */
    private var langOverride: String? = null
    private val chunks = ArrayList<ByteArray>()
    // Separate original PCM for fallback: wire chunks can contain Ogg Opus.
    private val pcmChunks = ArrayList<ByteArray>()
    private var localSegmenter: LocalProgressiveSegmenter? = null
    private var localQueue: Channel<LocalProgressiveSegmenter.Cut>? = null
    private var localJob: Job? = null
    private var authenticationFailed = false
    private var bytes = 0L // Original PCM bytes, never compressed payload length.
    private var encoder: AudioEncoder? = null
    val lastCodec: String get() = synchronized(lock) { wireCodecLocked() }
    private var codec = "pcm16"
    // Server chain: the selected server first, then cfg.fallbackServers. A server is tried once per utterance.
    private var chain: List<ServerConfig> = emptyList()
    private var chainIndex = 0
    /** All servers were tried; the automatic resend must not start another round. */
    private var chainDone = false
    private val authFailedIndexes = HashSet<Int>()
    private var resultServerValue: ServerConfig? = null
    /** The server that delivered the last result (null for a result made on the phone). Valid until [reset]/[start]. */
    val resultServer: ServerConfig? get() = synchronized(lock) { resultServerValue }
    private var sent = 0
    private var conn: Connection? = null
    private var gen = 0
    private var open = false
    private var ended = false
    private var endSent = false
    private var allFailed = false
    private var autoRetried = false
    private var tooLongRetried = false
    private var hostLimitSeconds: Double? = null
    private var notice: UiText? = null
    private var lastError: UiText? = null
    private var detector = SilenceDetector(0)
    private var maxBytes = DictationLimits.maxBytes(DictationLimits.HOST_LIMIT_SECONDS)
    private var timeoutJob: Job? = null
    private var limitJob: Job? = null
    private var serverPromptLimit = Protocol.LEGACY_MAX_PROMPT_CHARS
    private var startAckJob: Job? = null
    private var pumpJob: Job? = null
    private var lastQueued = Long.MAX_VALUE
    private var stalledSince = 0L

    /** Total buffered audio (test/diagnostics). */
    val bufferedBytes: Long get() = synchronized(lock) { bytes }

    fun start(config: SessionConfig) = synchronized(lock) {
        releaseEncoderLocked()
        teardownLocked()
        cfg = config
        langOverride = null
        chunks.clear(); pcmChunks.clear(); bytes = 0; sent = 0
        ended = false; endSent = false; allFailed = false; autoRetried = false; tooLongRetried = false
        hostLimitSeconds = null; notice = null; lastError = null; authenticationFailed = false
        resetChainLocked(config)
        resultServerValue = null
        _canTranscribeOnDevice.value = false
        localJob?.cancel(); localJob = null; localQueue?.close(); localQueue = null; localSegmenter = null
        detector = SilenceDetector((config.silenceSeconds * 1000).toLong())
        maxBytes = DictationLimits.maxBytes(config.maxAudioSeconds)
        _maxMs.value = maxBytes / (DictationLimits.BYTES_PER_SECOND / 1000)
        _audioMs.value = 0; _level.value = 0f
        val invalid = invalidConfig(config)
        if (invalid != null) {
            _conn.value = ConnState.Failed(invalid)
            _state.value = SessionState.Error(invalid, false)
        } else {
            if (config.engineMode == "device") {
                codec = "pcm16"
                localSegmenter = if (config.localProgressive) LocalProgressiveSegmenter() else null
                localQueue = Channel(Channel.UNLIMITED)
                launchLocalWorker(config, localQueue!!)
                _conn.value = ConnState.None
                _progressiveGranted.value = config.localProgressive
                _state.value = SessionState.Recording
                return@synchronized
            }
            try {
                encoder = encoderFactory(config.features)
                codec = encoder!!.codec
            } catch (e: Exception) {
                releaseEncoderLocked()
                _state.value = SessionState.Error(UiText.Res(R.string.cannot_start_microphone), false)
                return@synchronized
            }
            _state.value = SessionState.Recording
            connectLocked()
        }
    }

    /** Push one PCM16 frame. Safe from the recorder thread. */
    fun onAudio(input: ByteArray): Unit = synchronized(lock) {
        if (_state.value != SessionState.Recording) return
        // Never exceed the byte budget (max length, and always below the host's 600 s limit).
        val room = (maxBytes - bytes).toInt().coerceAtLeast(0) and 1.inv()
        val frame = if (input.size > room) input.copyOf(room) else input
        if (frame.isNotEmpty()) {
            if (cfg.engineMode == "device") {
                if (localSegmenter == null) pcmChunks.add(frame.copyOf())
                else localSegmenter!!.feed(toShorts(frame)).forEach { localQueue?.trySend(it) }
            } else {
                pcmChunks.add(frame.copyOf())
                try {
                    val output = encoder!!.encode(frame)
                    if (output.isNotEmpty()) chunks.add(output)
                } catch (e: Exception) {
                    abort(UiText.Res(R.string.cannot_send_audio)); return
                }
            }
            bytes += frame.size
            _audioMs.value = bytes / 32
        }
        val silent = frame.isNotEmpty() && detector.onFrame(frame)
        _level.value = SilenceDetector.level(detector.lastRms)
        if (open) pumpLocked()
        if (silent || bytes >= maxBytes - 1) stopLocked() // -1: tolerate one odd byte
    }

    /** Change Raw/Intuitive for the current utterance; sent with `end` (also on resends). */
    fun setProofread(mode: ProofreadMode): Unit = synchronized(lock) { cfg = cfg.copy(proofread = mode) }

    /** Change the language for the current utterance; sent with `end` (also on resends). */
    fun setLang(lang: String): Unit = synchronized(lock) { langOverride = lang }

    /** User pressed stop (or auto-stop): send end and wait for the result. */
    fun stop() = synchronized(lock) { stopLocked() }

    private fun stopLocked() {
        if (_state.value != SessionState.Recording) return
        if (cfg.engineMode == "device") {
            ended = true
            _level.value = 0f
            _state.value = SessionState.Transcribing
            val tail = localSegmenter?.tail() ?: toShorts(concatPcmLocked())
            if (tail.isNotEmpty()) localQueue?.trySend(LocalProgressiveSegmenter.Cut(tail))
            localQueue?.close()
            pcmChunks.clear()
            return
        }
        try {
            encoder?.finish()?.takeIf { it.isNotEmpty() }?.let { chunks.add(it) }
        } catch (e: Exception) {
            abort(UiText.Res(R.string.cannot_send_audio)); return
        } finally { releaseEncoderLocked() }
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
        releaseEncoderLocked()
        teardownLocked(graceful = true)
        localJob?.cancel(); localJob = null
        dropAudioLocked()
        _canTranscribeOnDevice.value = false
        _state.value = SessionState.Idle
        _conn.value = ConnState.None
    }

    /** After an Error: resend the buffered utterance (start + audio + end) to the selected server. */
    fun retry(): Unit = synchronized(lock) {
        if (cfg.engineMode == "device") return@synchronized
        val s = _state.value
        if (s !is SessionState.Error || !s.retryable) return
        teardownLocked()
        // A language picked with the chip after the failure must reach the host in `start` (the host
        // may reject the original language already there).
        langOverride?.let { cfg = cfg.copy(lang = it); langOverride = null }
        ended = true; endSent = false; allFailed = false; autoRetried = true; sent = 0
        // Start over from the selected server with the whole chain.
        resetChainLocked(cfg); authenticationFailed = false
        _state.value = SessionState.Transcribing
        if (invalidConfig(cfg) != null) finalErrorLocked() else connectLocked()
    }

    /** Fatal local failure (e.g. microphone error): stop and show [message] without retry. */
    fun abort(message: UiText, retryable: Boolean = false) = synchronized(lock) {
        if (!isActive()) return@synchronized
        if (_state.value == SessionState.Recording) {
            try { encoder?.finish()?.takeIf { it.isNotEmpty() }?.let { chunks.add(it) } } catch (_: Exception) {}
        }
        releaseEncoderLocked()
        teardownLocked()
        localJob?.cancel(); localQueue?.close()
        val canRetry = retryable && bytes > 0 && cfg.engineMode == "server"
        _state.value = SessionState.Error(message, canRetry)
        if (canRetry) { ended = true; allFailed = true } else dropAudioLocked()
    }

    /**
     * Audio is held only while a server or the phone can still turn it into text; every other end of an
     * utterance goes through here.
     */
    private fun dropAudioLocked() {
        chunks.clear(); pcmChunks.clear(); bytes = 0; sent = 0
        localSegmenter = null
        localQueue?.close(); localQueue = null
    }

    /** The dictation could not even be started (e.g. the foreground service was refused). */
    fun failToStart(message: UiText) = synchronized(lock) {
        if (_state.value == SessionState.Idle) _state.value = SessionState.Error(message, false)
    }

    /** Back to Idle after the result has been consumed. */
    fun reset() = synchronized(lock) {
        releaseEncoderLocked()
        teardownLocked()
        localJob?.cancel(); localJob = null
        dropAudioLocked()
        _canTranscribeOnDevice.value = false
        _state.value = SessionState.Idle
        _conn.value = ConnState.None
    }

    /** Snapshot of buffered wire audio (PCM16 LE or Ogg Opus). */
    fun bufferedAudio(): ByteArray = synchronized(lock) {
        val out = ByteArray(chunks.sumOf { it.size }); var p = 0
        for (c in chunks) { System.arraycopy(c, 0, out, p, c.size); p += c.size }
        out
    }

    // Ogg packets cannot be truncated independently. Late host limits preserve the
    // complete stream; a too_long response becomes a retryable error for Opus.
    private fun trimLocked(limit: Long) {
        val target = limit.coerceAtLeast(0) and 1L.inv()
        if (bytes <= target) return
        if (codec != "pcm16") {
            // The recorded stream is Ogg Opus. Only a fallback server (PCM16 from pcmChunks) can have it cut.
            if (chainIndex == 0) return
            trimPcmLocked(target)
            bytes = target
            sent = minOf(sent, pcmChunks.size)
            _audioMs.value = bytes / 32
            return
        }
        var remaining = target
        val kept = ArrayList<ByteArray>()
        for (chunk in chunks) {
            if (remaining <= 0) break
            val count = minOf(chunk.size.toLong(), remaining).toInt() and 1.inv()
            if (count > 0) kept.add(if (count == chunk.size) chunk else chunk.copyOf(count))
            remaining -= count
        }
        chunks.clear(); chunks.addAll(kept)
        trimPcmLocked(target)
        bytes = target - remaining
        sent = minOf(sent, wireChunksLocked().size)
        _audioMs.value = bytes / 32
    }

    private fun releaseEncoderLocked() {
        val current = encoder ?: return
        encoder = null
        current.release()
    }

    private fun setHostLimitLocked(limit: Double) {
        hostLimitSeconds = limit
        val allowed = DictationLimits.maxBytes(minOf(cfg.maxAudioSeconds, limit - 0.5))
        if (allowed < maxBytes) {
            maxBytes = allowed
            _maxMs.value = maxBytes / (DictationLimits.BYTES_PER_SECOND / 1000)
        }
    }

    // ---- internals (lock held) ----

    private fun teardownLocked(graceful: Boolean = false) {
        gen++
        timeoutJob?.cancel(); timeoutJob = null
        startAckJob?.cancel(); startAckJob = null
        pumpJob?.cancel(); pumpJob = null
        limitJob?.cancel(); limitJob = null
        conn?.let { if (graceful) it.close() else it.abort() }
        conn = null
        open = false
        _partialText.value = ""
        _progressiveGranted.value = false
        lastPartialSeq = Long.MIN_VALUE
        lastQueued = Long.MAX_VALUE
        stalledSince = 0L
    }

    private fun connectLocked() {
        teardownLocked()
        sent = 0; endSent = false
        val server = chain.getOrNull(chainIndex) ?: return
        val myGen = gen
        _conn.value = ConnState.Connecting(server)
        val url = Protocol.dictateUrl(server.url)
        if (url == null) { failAttemptLocked(UiText.Res(R.string.invalid_host_address, listOf(server.label))); return }
        if (server.token.isBlank()) {
            failAttemptLocked(UiText.Res(R.string.server_missing_token), auth = true)
            return
        }
        serverPromptLimit = Protocol.LEGACY_MAX_PROMPT_CHARS
        val prompt = cfg.proofreadPrompt?.trim()
        if (prompt == null || Protocol.promptLength(prompt) <= Protocol.LEGACY_MAX_PROMPT_CHARS) {
            openLocked(server, url)
            return
        }
        // A long prompt: learn what this server takes before `start`. Audio is buffered meanwhile.
        limitJob = scope.launch {
            val limit = try { promptLimit(server) }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) { Protocol.LEGACY_MAX_PROMPT_CHARS }
            synchronized(lock) {
                if (myGen == gen) { serverPromptLimit = limit; openLocked(server, url) }
            }
        }
    }

    private fun openLocked(server: ServerConfig, url: String) {
        val myGen = gen
        val listener = object : TransportListener {
            override fun onOpen() = synchronized(lock) { if (myGen == gen) onOpenLocked() }
            override fun onText(text: String) = synchronized(lock) { if (myGen == gen) onTextLocked(text) }
            override fun onClosed() = synchronized(lock) {
                if (myGen == gen && isActive()) failAttemptLocked(UiText.Res(R.string.connection_closed))
            }
            override fun onFailure(reason: UiText) = synchronized(lock) {
                if (myGen == gen && isActive()) failAttemptLocked(reason)
            }
        }
        conn = try {
            transport.open(url, server.token, server.pin, listener)
        } catch (e: Exception) {
            failAttemptLocked(e.message?.let { UiText.Res(R.string.external_error, listOf(UiText.Raw(it))) } ?: UiText.Res(R.string.cannot_connect)); return
        }
        timeoutJob = scope.launch {
            delay(connectTimeoutMs)
            synchronized(lock) { if (myGen == gen && !open) failAttemptLocked(if (server.pin.isNotEmpty()) UiText.Res(R.string.lan_timeout) else UiText.Res(R.string.connection_timeout, listOf(server.label))) }
        }
    }

    private fun isActive() = _state.value.let { it == SessionState.Recording || it == SessionState.Transcribing }

    private fun onOpenLocked() {
        open = true
        timeoutJob?.cancel(); timeoutJob = null
        val c = conn ?: return
        _conn.value = ConnState.Connected(chain[chainIndex])
        // A fallback server's features are unknown: plain PCM16, no progressive mode.
        val start = Protocol.encodeStart(cfg.lang, cfg.proofread, prompt = cfg.proofreadPrompt,
            progressive = cfg.progressive && chainIndex == 0, codec = wireCodecLocked(),
            maxPromptChars = serverPromptLimit)
        if (!c.sendText(start)) {
            failAttemptLocked(UiText.Res(R.string.cannot_send_audio))
            return
        }
        // Continue streaming while waiting for ready. Keep this deadline even if Stop queues end first.
        if (hasNextServerLocked()) {
            val myGen = gen
            startAckJob = scope.launch {
                delay(connectTimeoutMs)
                synchronized(lock) {
                    if (myGen == gen && startAckJob != null) failAttemptLocked(UiText.Res(R.string.result_timeout))
                }
            }
        }
        pumpLocked()
    }

    /** Flush unsent audio (with back-pressure); send end once everything is out and stop was requested. */
    private fun pumpLocked() {
        val c = conn ?: return
        val myGen = gen
        val wire = wireChunksLocked()
        while (sent < wire.size) {
            val queued = c.queuedBytes()
            if (queued > maxQueuedBytes) {
                if (_state.value == SessionState.Transcribing) {
                    val now = System.nanoTime()
                    if (queued < lastQueued || stalledSince == 0L) stalledSince = now
                    lastQueued = queued
                    if ((now - stalledSince) / 1_000_000 >= uploadStallMs) {
                        failAttemptLocked(UiText.Res(R.string.upload_stalled)); return
                    }
                } else {
                    lastQueued = Long.MAX_VALUE
                    stalledSince = 0L
                }
                if (pumpJob?.isActive != true) {
                    pumpJob = scope.launch {
                        delay(minOf(100L, queuePollMs))
                        synchronized(lock) {
                            if (myGen != gen || !open) return@launch
                            // Clear first: another poll must be scheduled while the socket is still backed up.
                            pumpJob = null
                            pumpLocked()
                        }
                    }
                }
                return
            }
            lastQueued = Long.MAX_VALUE
            stalledSince = 0L
            if (!c.sendBinary(wire[sent])) { failAttemptLocked(UiText.Res(R.string.cannot_send_audio)); return }
            sent++
        }
        if (ended && !endSent) {
            endSent = true
            if (!c.sendText(Protocol.encodeEnd(cfg.proofread, langOverride))) { failAttemptLocked(UiText.Res(R.string.cannot_send_end)); return }
            timeoutJob?.cancel()
            timeoutJob = scope.launch {
                var previous = Long.MAX_VALUE
                var stalledSince = System.nanoTime()
                while (true) {
                    val queued = synchronized(lock) { if (myGen == gen) c.queuedBytes() else return@launch }
                    if (queued == 0L) break
                    val now = System.nanoTime()
                    if (queued < previous) stalledSince = now
                    previous = queued
                    if ((now - stalledSince) / 1_000_000 >= uploadStallMs) {
                        synchronized(lock) { if (myGen == gen) failAttemptLocked(UiText.Res(R.string.upload_stalled)) }
                        return@launch
                    }
                    delay(queuePollMs)
                }
                // Long dictations need longer on the host: allow +25 % of the audio duration.
                delay(resultTimeoutMs + bytes / 32 / 4)
                synchronized(lock) { if (myGen == gen) failAttemptLocked(UiText.Res(R.string.result_timeout)) }
            }
        }
    }

    private fun onTextLocked(text: String) {
        if (!isActive()) return
        when (val m = Protocol.decode(text)) {
            is ServerMessage.Result -> finishOrSwitchLocked(m.result)
            is ServerMessage.Partial -> if (m.seq > lastPartialSeq) {
                lastPartialSeq = m.seq
                _partialText.value = m.text
            }
            is ServerMessage.Error -> {
                _partialText.value = ""
                when (m.code) {
                "empty_audio" -> finishOrSwitchLocked(DictationResult("", "", false, null, 0, null))
                "too_long" -> {
                    if (switchToNextServerLocked()) return
                    val limit = m.maxAudioSeconds ?: hostLimitSeconds
                    if (!tooLongRetried && limit != null && limit > 0.5) {
                        tooLongRetried = true
                        setHostLimitLocked(limit)
                        val before = bytes
                        if (wireCodecLocked() == "opus" && bytes > DictationLimits.maxBytes(limit - 0.5)) {
                            releaseEncoderLocked()
                            teardownLocked()
                            _state.value = SessionState.Error(UiText.Res(R.string.host_audio_too_long), true)
                            offerFallbackLocked()
                            return
                        }
                        trimLocked(DictationLimits.maxBytes(limit - 0.5))
                        teardownLocked()
                        ended = true
                        _level.value = 0f
                        _state.value = SessionState.Transcribing
                        // Only say so when audio was actually cut; a resend of everything needs no note.
                        if (bytes < before) {
                            val seconds = limit.roundToInt()
                            val duration = if (seconds % 60 == 0) UiText.Res(R.string.duration_minutes, listOf(seconds / 60))
                                else UiText.Res(R.string.duration_minutes_seconds, listOf(seconds / 60, seconds % 60))
                            notice = UiText.Res(R.string.audio_trimmed, listOf(duration))
                        }
                        connectLocked()
                    } else {
                        releaseEncoderLocked()
                        teardownLocked()
                        ended = true
                        _level.value = 0f
                        _state.value = SessionState.Error(UiText.Res(R.string.host_audio_too_long), bytes > 0)
                        offerFallbackLocked()
                    }
                }
                "model_not_installed" -> {
                    if (switchToNextServerLocked()) return
                    // Keep the audio: the user can
                    // switch the language chip and press "Try again". Can also arrive while still recording.
                    val lang = if (endSent) langOverride ?: cfg.lang else cfg.lang
                    if (_state.value == SessionState.Recording) {
                        try { encoder?.finish()?.takeIf { it.isNotEmpty() }?.let { chunks.add(it) } } catch (_: Exception) {}
                    }
                    releaseEncoderLocked()
                    teardownLocked(graceful = true)
                    _state.value = SessionState.Error(UiText.Res(R.string.host_model_missing, listOf(langName(lang))), true)
                    offerFallbackLocked()
                }
                else -> {
                    val auth = m.code in setOf("unauthorized", "invalid_token", "authentication_failed", "auth_failed")
                    failAttemptLocked(UiText.Res(R.string.server_error, listOf(UiText.Raw(m.code), UiText.Raw(m.message))),
                        auth = auth)
                }
                }
            }
            is ServerMessage.Ready -> {
                startAckJob?.cancel(); startAckJob = null
                _progressiveGranted.value = m.progressive
                if (_state.value == SessionState.Recording) {
                    m.maxAudioSeconds?.let { if (it > 0.5) setHostLimitLocked(it) }
                    if (bytes >= maxBytes) {
                        if (bytes > maxBytes && switchToNextServerLocked()) return
                        if (wireCodecLocked() == "opus") {
                            // The already encoded stream must remain complete.
                            stopLocked()
                        } else {
                            trimLocked(maxBytes)
                            stopLocked()
                        }
                    }
                }
            }
            else -> Unit // unknown
        }
    }

    /** An empty transcript is only a server failure when the phone heard speech; silence is a normal empty result. */
    private fun finishOrSwitchLocked(result: DictationResult) {
        if (result.text.isBlank() && bytes > 0 && detector.speechDetected && switchToNextServerLocked()) return
        finishLocked(result)
    }

    private fun finishLocked(r: DictationResult) {
        releaseEncoderLocked()
        teardownLocked(graceful = true)
        dropAudioLocked()
        _canTranscribeOnDevice.value = false
        resultServerValue = chain.getOrNull(chainIndex)
        // The fallback notice goes first; an existing one (e.g. audio_trimmed) follows after it.
        val fallbackNotice = if (chainIndex > 0) UiText.Res(R.string.server_fallback_used,
            listOf(UiText.Raw(chain[0].displayName), UiText.Raw(chain[chainIndex].displayName))) else null
        val combined = when {
            fallbackNotice != null && notice != null -> UiText.Res(R.string.notices_joined, listOf(fallbackNotice, notice!!))
            else -> fallbackNotice ?: notice
        }
        _state.value = SessionState.Done(r.copy(notice = combined))
    }

    private fun resetChainLocked(config: SessionConfig) {
        chain = listOfNotNull(config.server) +
            config.fallbackServers.filter { it.url.isNotBlank() && it.token.isNotBlank() }
        chainIndex = 0; chainDone = false
        authFailedIndexes.clear()
    }

    /** Fallback servers get plain PCM16 from [pcmChunks]; the selected server gets what the encoder made. */
    private fun wireCodecLocked() = if (chainIndex > 0) "pcm16" else codec
    private fun wireChunksLocked(): List<ByteArray> = if (chainIndex > 0) pcmChunks else chunks

    private fun hasNextServerLocked() = !chainDone && chainIndex + 1 < chain.size && cfg.engineMode == "server"

    /**
     * The current server failed: go on with the next one in the chain from the start of the utterance
     * (also while still recording; the audio keeps streaming to it). False when there is none left.
     */
    private fun switchToNextServerLocked(auth: Boolean = false): Boolean {
        if (auth) authFailedIndexes.add(chainIndex)
        if (!hasNextServerLocked()) return false
        chainIndex++
        // Limits learned from the previous server do not apply to the next one.
        hostLimitSeconds = null; tooLongRetried = false
        maxBytes = DictationLimits.maxBytes(cfg.maxAudioSeconds)
        _maxMs.value = maxBytes / (DictationLimits.BYTES_PER_SECOND / 1000)
        connectLocked()
        return true
    }

    private fun failAttemptLocked(reason: UiText, auth: Boolean = false) {
        lastError = reason
        val isAuth = auth || (reason is UiText.Res && reason.id == R.string.invalid_token_401_capital)
        if (switchToNextServerLocked(isAuth)) return
        teardownLocked()
        chainDone = true
        // A bad token is only final when every server in the chain rejected it.
        if (chain.isNotEmpty() && authFailedIndexes.size >= chain.size) authenticationFailed = true
        allFailed = true
        _conn.value = ConnState.Failed(reason)
        // Keep recording locally; surface the error only on stop. A rejected token is final at once
        // unless the phone can turn the rest of the utterance into text.
        if (authenticationFailed && !phoneCanTranscribeLocked()) finalErrorLocked()
        else if (ended) giveUpLocked()
    }

    /** The selected server failed after stop: resend the whole utterance ONCE (4G blip), then surface the error. */
    private fun giveUpLocked() {
        if (autoRecover && !autoRetried && !authenticationFailed && cfg.server != null) {
            autoRetried = true
            val myGen = gen
            timeoutJob?.cancel()
            timeoutJob = scope.launch {
                delay(autoRetryDelayMs)
                synchronized(lock) {
                    if (myGen == gen && _state.value == SessionState.Transcribing) {
                        allFailed = false
                        chainIndex = 0 // one more try at the selected server; chainDone stays set
                        connectLocked()
                    }
                }
            }
        } else finalErrorLocked()
    }

    private fun finalErrorLocked() {
        if (_state.value == SessionState.Recording) {
            try { encoder?.finish()?.takeIf { it.isNotEmpty() }?.let { chunks.add(it) } } catch (_: Exception) {}
        }
        releaseEncoderLocked()
        val retryable = !authenticationFailed && invalidConfig(cfg) == null
        val onPhone = bytes > 0 && phoneCanTranscribeLocked()
        _state.value = SessionState.Error(
            if (authenticationFailed) lastError ?: UiText.Res(R.string.invalid_token_401_capital)
                else UiText.Res(R.string.cannot_reach_server, listOf(lastError ?: UiText.Res(R.string.unknown_error))),
            retryable, retryable || onPhone,
        )
        offerFallbackLocked()
        if (!retryable && !onPhone) dropAudioLocked()
    }

    private fun phoneCanTranscribeLocked() = localSpeech != null && localAvailable(cfg)

    private fun offerFallbackLocked() {
        _canTranscribeOnDevice.value = bytes > 0 && phoneCanTranscribeLocked()
        if (_canTranscribeOnDevice.value && cfg.deviceFallbackAuto) transcribeOnDevice()
    }

    /** Called only after the server has finally failed (not answering, or rejecting the token). */
    fun transcribeOnDevice(): Unit = synchronized(lock) {
        if (!_canTranscribeOnDevice.value || _state.value !is SessionState.Error) return
        _canTranscribeOnDevice.value = false
        val audio = toShorts(concatPcmLocked())
        val fallbackConfig = cfg
        val tokenRejected = authenticationFailed
        _state.value = SessionState.Transcribing
        val generation = gen
        localJob = scope.launch {
            try {
                val text = withContext(Dispatchers.Default) {
                    localSpeech!!.transcribe(audio, langOverride ?: fallbackConfig.lang, null)
                }
                val result = proofreadLocal(text, fallbackConfig)
                synchronized(lock) {
                    if (gen == generation && _state.value == SessionState.Transcribing)
                        completeLocalLocked(result.copy(notice = result.notice ?: UiText.Res(
                            if (tokenRejected) R.string.device_fallback_token else R.string.device_fallback_used)))
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { synchronized(lock) {
                // The phone could not transcribe: keep the audio so a server can still be tried, or, after
                // a rejected token (resending would not help), the phone once more.
                if (gen == generation) {
                    _canTranscribeOnDevice.value = tokenRejected
                    _state.value = SessionState.Error(UiText.Res(R.string.local_model_missing), !tokenRejected, true)
                }
            } }
        }
    }

    private fun launchLocalWorker(config: SessionConfig, queue: Channel<LocalProgressiveSegmenter.Cut>) {
        val generation = gen
        localJob = scope.launch {
            try {
                val pieces = ArrayList<String>()
                for (cut in queue) {
                    val previous = pieces.joinToString(" ")
                    val text = withContext(Dispatchers.Default) {
                        localSpeech!!.transcribe(cut.pcm, langOverride ?: config.lang,
                            if (cut.resetPrompt) null else previous.takeLast(200).ifEmpty { null })
                    }.trim()
                    if (text.isNotEmpty()) pieces.add(text)
                    synchronized(lock) {
                        if (generation == gen && config.showPartials) _partialText.value = pieces.joinToString(" ")
                    }
                }
                val result = proofreadLocal(pieces.joinToString(" "), config)
                synchronized(lock) {
                    if (generation == gen && _state.value == SessionState.Transcribing) completeLocalLocked(result)
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { synchronized(lock) {
                if (generation == gen) {
                    _state.value = SessionState.Error(UiText.Res(R.string.local_model_missing), false)
                    dropAudioLocked()
                }
            } }
        }
    }

    private suspend fun proofreadLocal(raw: String, config: SessionConfig): DictationResult {
        val duration = synchronized(lock) { _audioMs.value }
        if (raw.isBlank() || config.proofread == ProofreadMode.OFF || !config.cloudProofread ||
            config.ollamaKey.isNullOrBlank() || cloudProofreader == null)
            return DictationResult(raw, raw, false, null, duration, null)
        return try {
            val corrected = cloudProofreader.proofread(raw, langOverride ?: config.lang,
                config.proofreadPrompt, config.cloudProofreadModel, config.ollamaKey)
            DictationResult(raw, corrected, true, null, duration, null)
        } catch (_: CloudKeyRejected) {
            DictationResult(raw, raw, false, null, duration, null, UiText.Res(R.string.cloud_proofread_key_rejected))
        } catch (_: Exception) {
            DictationResult(raw, raw, false, null, duration, null, UiText.Res(R.string.cloud_proofread_failed))
        }
    }

    private fun completeLocalLocked(result: DictationResult) {
        _partialText.value = ""
        dropAudioLocked()
        _state.value = SessionState.Done(result)
    }

    private fun concatPcmLocked(): ByteArray {
        val result = ByteArray(pcmChunks.sumOf { it.size })
        var offset = 0
        for (chunk in pcmChunks) { chunk.copyInto(result, offset); offset += chunk.size }
        return result
    }
    private fun trimPcmLocked(limit: Long) {
        var remaining = limit
        val kept = ArrayList<ByteArray>()
        for (chunk in pcmChunks) {
            if (remaining <= 0) break
            val n = minOf(chunk.size.toLong(), remaining).toInt() and 1.inv()
            if (n > 0) kept.add(if (n == chunk.size) chunk else chunk.copyOf(n))
            remaining -= n
        }
        pcmChunks.clear(); pcmChunks.addAll(kept)
    }
    private fun toShorts(input: ByteArray): ShortArray = ShortArray(input.size / 2) { i ->
        ((input[2 * i].toInt() and 255) or (input[2 * i + 1].toInt() shl 8)).toShort()
    }

    companion object {
        fun invalidConfig(config: SessionConfig): UiText? = when {
            config.engineMode == "device" -> null
            config.server == null -> UiText.Res(R.string.no_server_selected)
            config.fallbackServers.any { it.url.isNotBlank() && it.token.isNotBlank() } -> null
            config.server.url.isBlank() ->
                UiText.Res(R.string.no_server_selected)
            config.server.token.isBlank() ->
                UiText.Res(R.string.server_missing_token)
            else -> null
        }
    }
}

private fun langName(code: String) = when (code) {
    "sv" -> UiText.Res(R.string.language_swedish_lower)
    "en" -> UiText.Res(R.string.language_english_lower)
    "auto" -> UiText.Res(R.string.language_auto_lower)
    else -> UiText.Raw(code)
}
