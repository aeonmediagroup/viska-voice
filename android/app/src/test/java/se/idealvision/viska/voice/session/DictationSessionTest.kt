package se.idealvision.viska.voice.session

import se.idealvision.viska.voice.R
import se.idealvision.viska.voice.ui.UiText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import se.idealvision.viska.voice.audio.AudioEncoder
import se.idealvision.viska.voice.local.LocalSpeech
import se.idealvision.viska.voice.net.*

class FakeTransport : Transport {
    class Conn(val url: String, val token: String, val listener: TransportListener, val pin: String = "") : Connection {
        val texts = ArrayList<String>()
        val binaries = ArrayList<ByteArray>()
        var closed = false
        var aborted = false
        @Volatile var queued = 0L
        var onBinary: ((ByteArray) -> Unit)? = null
        var rejectText = false
        override fun sendText(text: String): Boolean {
            if (rejectText) return false
            texts += text
            return true
        }
        override fun sendBinary(data: ByteArray): Boolean { binaries += data; onBinary?.invoke(data); return true }
        override fun queuedBytes() = queued
        override fun close() { closed = true }
        override fun abort() { aborted = true }
        val audioBytes get() = binaries.sumOf { it.size }
    }
    val conns = ArrayList<Conn>()
    override fun open(url: String, token: String, pin: String, listener: TransportListener): Connection =
        Conn(url, token, listener, pin).also { conns += it }
}

class DictationSessionTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val ft = FakeTransport()
    private val selected = ServerConfig("B", "wss://b.example", "tok-b")
    private val cfg = SessionConfig(selected, "sv", ProofreadMode.INTUITIVE, silenceSeconds = 0.0)
    private fun session(timeout: Long = 3000, recover: Boolean = false) =
        DictationSession(ft, scope, connectTimeoutMs = timeout, resultTimeoutMs = 3000,
            autoRecover = recover, autoRetryDelayMs = 0)
    private fun frame(n: Int = 3200) = ByteArray(n) { 1 }

    /** Three quiet calibration frames, then a loud one, so the silence detector registers speech. */
    private fun speech(): List<ByteArray> = List(3) { frame() } + listOf(ByteArray(3200) { if (it % 2 == 1) 0x40 else 0 })

    @Test fun emptyResultForSilenceDoesNotSwitchServer() {
        val transport = FakeTransport()
        val s = DictationSession(transport, scope, autoRecover = false)
        s.start(chainCfg)
        transport.conns.single().listener.onOpen()
        repeat(5) { s.onAudio(frame()) }
        s.stop()
        transport.conns.single().listener.onText("""{"type":"result","raw":"","text":""}""")
        assertEquals(1, transport.conns.size)
    }

    @After fun tearDown() = scope.cancel()

    private val okResult = """{"type":"result","raw":"hej","text":"Hej.","proofread_applied":true,"warning":null,"audio_ms":300,"timings":{"asr_ms":1,"proof_ms":2,"total_ms":3}}"""

    @Test fun framesRecordedBeforeOpenAreFlushedInOrderAfterStart() {
        val s = session()
        s.start(cfg)
        assertEquals("wss://b.example/v1/dictate", ft.conns[0].url)
        repeat(3) { s.onAudio(frame()) }
        assertEquals(0, ft.conns[0].binaries.size)
        ft.conns[0].listener.onOpen()
        val c = ft.conns[0]
        assertEquals("""{"type":"start","lang":"sv","proofread":"intuitive","sample_rate":16000}""", c.texts[0])
        assertEquals(3, c.binaries.size)
        s.onAudio(frame())
        assertEquals(4, c.binaries.size)
        s.stop()
        assertEquals(SessionState.Transcribing, s.state.value)
        assertEquals("""{"type":"end","proofread":"intuitive"}""", c.texts.last())
    }

    @Test fun pinOfTheServerIsPassedToTheTransport() {
        val s = session()
        s.start(cfg.copy(server = selected.copy(pin = "cert-sha256:" + "A".repeat(43))))
        assertEquals("cert-sha256:" + "A".repeat(43), ft.conns.single().pin)
        val t = session()
        t.start(cfg)
        assertEquals("", ft.conns.last().pin)
    }

    @Test fun progressivePartialsRespectSequenceAndState() {
        val s = session()
        s.start(cfg.copy(progressive = true, showPartials = true))
        val c = ft.conns.single()
        c.listener.onOpen()
        assertTrue(c.texts.first().contains("\"progressive\":true"))
        c.listener.onText("""{"type":"ready","progressive":true}""")
        assertTrue(s.progressiveGranted.value)
        c.listener.onText("""{"type":"partial","seq":2,"text":"Andra"}""")
        assertEquals("Andra", s.partialText.value)
        c.listener.onText("""{"type":"partial","seq":1,"text":"Första"}""")
        c.listener.onText("""{"type":"partial","seq":2,"text":"Dubblett"}""")
        assertEquals("Andra", s.partialText.value)
        assertEquals(SessionState.Recording, s.state.value)
        s.stop()
        c.listener.onText("""{"type":"partial","seq":3,"text":"Tredje"}""")
        assertEquals("Tredje", s.partialText.value)
        assertEquals(SessionState.Transcribing, s.state.value)
        c.listener.onText(okResult)
        assertEquals("", s.partialText.value)
        assertFalse(s.progressiveGranted.value)
    }

    @Test fun partialsClearOnCancelResetAndReconnect() {
        val s = session()
        s.start(cfg.copy(progressive = true))
        val first = ft.conns.single()
        first.listener.onOpen()
        first.listener.onText("""{"type":"partial","seq":4,"text":"Före"}""")
        s.cancel()
        assertEquals("", s.partialText.value)
        s.start(cfg.copy(progressive = true))
        val second = ft.conns.last()
        second.listener.onOpen()
        second.listener.onText("""{"type":"partial","seq":5,"text":"Före fel"}""")
        second.listener.onText("""{"type":"error","code":"too_long","max_audio_seconds":120}""")
        assertEquals("", s.partialText.value)
        assertEquals(3, ft.conns.size)
        val third = ft.conns.last()
        third.listener.onOpen()
        assertTrue(third.texts.first().contains("\"progressive\":true"))
        third.listener.onText("""{"type":"partial","seq":1,"text":"Efter"}""")
        assertEquals("Efter", s.partialText.value)
        s.reset()
        assertEquals("", s.partialText.value)
    }

    @Test fun resultFinishesAndClearsBuffer() {
        val s = session()
        s.start(cfg); s.onAudio(frame()); ft.conns[0].listener.onOpen(); s.stop()
        ft.conns[0].listener.onText("""{"type":"ready"}""")
        assertEquals(SessionState.Transcribing, s.state.value)
        ft.conns[0].listener.onText(okResult)
        val st = s.state.value as SessionState.Done
        assertEquals("Hej.", st.result.text)
        assertEquals(0L, s.bufferedBytes)
        assertTrue(ft.conns[0].closed)
    }

    @Test fun stopBeforeOpenSendsEverythingAtOnce() {
        val s = session()
        s.start(cfg); repeat(2) { s.onAudio(frame()) }; s.stop()
        assertTrue(ft.conns[0].texts.isEmpty())
        ft.conns[0].listener.onOpen()
        val c = ft.conns[0]
        assertEquals(listOf("start", "end").map { it }, c.texts.map { if (it.contains("start")) "start" else "end" })
        assertEquals(2, c.binaries.size)
    }

    @Test fun onlySelectedServerAndItsTokenAreUsed() {
        val s = session()
        s.start(cfg)
        assertEquals("wss://b.example/v1/dictate", ft.conns.single().url)
        assertEquals("tok-b", ft.conns.single().token)
        ft.conns.single().listener.onFailure(UiText.Res(R.string.external_error, listOf(UiText.Raw("offline"))))
        s.onAudio(frame()); s.stop()
        assertEquals(1, ft.conns.size)
        assertEquals(UiText.Res(R.string.cannot_reach_server, listOf(UiText.Res(R.string.external_error, listOf(UiText.Raw("offline"))))), (s.state.value as SessionState.Error).message)
        s.retry()
        assertEquals(2, ft.conns.size)
        assertEquals("tok-b", ft.conns.last().token)
    }

    @Test fun autoRecoversOnceToTheSelectedServer() {
        val s = session(recover = true)
        s.start(cfg); s.onAudio(frame())
        ft.conns[0].listener.onFailure(UiText.Res(R.string.external_error, listOf(UiText.Raw("blip"))))
        assertEquals(SessionState.Recording, s.state.value)
        s.stop()
        assertEquals(SessionState.Transcribing, s.state.value)
        waitFor { ft.conns.size == 2 }
        assertEquals("wss://b.example/v1/dictate", ft.conns[1].url)
        assertEquals("tok-b", ft.conns[1].token)
        ft.conns[1].listener.onFailure(UiText.Res(R.string.external_error, listOf(UiText.Raw("still down"))))
        assertTrue(s.state.value is SessionState.Error) // only one automatic resend
        assertEquals(2, ft.conns.size)
    }

    @Test fun autoRecoverSucceedsOnSecondAttempt() {
        val s = session(recover = true)
        s.start(cfg); s.onAudio(frame()); ft.conns[0].listener.onOpen(); s.stop()
        ft.conns[0].listener.onFailure(UiText.Res(R.string.external_error, listOf(UiText.Raw("x"))))
        waitFor { ft.conns.size == 2 }
        ft.conns[1].listener.onOpen()
        assertEquals(1, ft.conns[1].binaries.size)
        ft.conns[1].listener.onText(okResult)
        assertTrue(s.state.value is SessionState.Done)
    }

    @Test fun serverErrorDoesNotTryAnotherServer() {
        val s = session()
        s.start(cfg); s.onAudio(frame()); ft.conns[0].listener.onOpen(); s.stop()
        ft.conns[0].listener.onText("""{"type":"error","code":"not_ready","message":"loading"}""")
        assertEquals(1, ft.conns.size)
        assertTrue(s.state.value is SessionState.Error)
    }

    @Test fun connectTimeoutDoesNotTryAnotherServer() {
        val s = session(timeout = 60)
        s.start(cfg)
        waitFor { s.connection.value is ConnState.Failed }
        assertEquals(1, ft.conns.size)
    }

    @Test fun failureWhileRecordingKeepsBufferUntilStop() {
        val s = session()
        s.start(cfg); s.onAudio(frame())
        ft.conns[0].listener.onFailure(UiText.Res(R.string.external_error, listOf(UiText.Raw("offline"))))
        assertEquals(SessionState.Recording, s.state.value)
        s.onAudio(frame()); s.stop()
        assertEquals(6400L, s.bufferedBytes)
        assertEquals(1, ft.conns.size)
        assertTrue(s.state.value is SessionState.Error)
    }

    @Test fun cancelSendsCancelDiscardsAndGoesIdle() {
        val s = session()
        s.start(cfg); s.onAudio(frame()); ft.conns[0].listener.onOpen()
        s.cancel()
        assertEquals("""{"type":"cancel"}""", ft.conns[0].texts.last())
        assertTrue(ft.conns[0].closed)
        assertEquals(SessionState.Idle, s.state.value)
        assertEquals(0L, s.bufferedBytes)
    }

    @Test fun emptyAudioErrorIsEmptyResult() {
        val s = session()
        s.start(cfg); ft.conns[0].listener.onOpen(); s.stop()
        ft.conns[0].listener.onText("""{"type":"error","code":"empty_audio","message":"x"}""")
        assertEquals("", (s.state.value as SessionState.Done).result.text)
    }

    @Test fun tooLongIsFatal() {
        val s = session()
        s.start(cfg); s.onAudio(frame()); ft.conns[0].listener.onOpen(); s.stop()
        ft.conns[0].listener.onText("""{"type":"error","code":"too_long","message":"x"}""")
        val error = s.state.value as SessionState.Error
        assertEquals(tooLongMessage, error.message)
        assertTrue(error.retryable)
        assertEquals(3200L, s.bufferedBytes)
        assertEquals(1, ft.conns.size)
    }

    private val tooLongMessage = UiText.Res(R.string.host_audio_too_long)

    @Test fun readyLimitAutoStopsAt119PointFiveSeconds() {
        val s = session()
        s.start(cfg.copy(maxAudioSeconds = 600.0))
        val c = ft.conns.single(); c.listener.onOpen()
        c.listener.onText("""{"type":"ready","max_audio_seconds":120}""")
        assertEquals(119_500L, s.maxMs.value)
        repeat(1194) { s.onAudio(frame()) }
        assertEquals(SessionState.Recording, s.state.value)
        s.onAudio(frame())
        assertEquals(3_824_000L, s.bufferedBytes)
        assertEquals(SessionState.Transcribing, s.state.value)
        assertTrue(c.texts.last().contains("\"end\""))
    }

    @Test fun readyAfterBufferFillsTrimsAndStops() {
        val s = session()
        s.start(cfg.copy(maxAudioSeconds = 600.0))
        val c = ft.conns.single()
        repeat(1210) { s.onAudio(frame()) }
        c.listener.onOpen()
        c.listener.onText("""{"type":"ready","max_audio_seconds":120}""")
        assertEquals(3_824_000L, s.bufferedBytes)
        assertEquals(SessionState.Transcribing, s.state.value)
        assertTrue(c.texts.last().contains("\"end\""))
    }

    @Test fun tooLongResendsOnlyTrimmedPrefixAndNotifies() {
        val s = session()
        s.start(cfg.copy(maxAudioSeconds = 600.0))
        repeat(1210) { s.onAudio(frame()) }
        val first = ft.conns.single(); first.listener.onOpen()
        first.listener.onText("""{"type":"error","code":"too_long","max_audio_seconds":120}""")
        assertEquals(SessionState.Transcribing, s.state.value)
        assertEquals(2, ft.conns.size)
        assertTrue(first.aborted)
        assertEquals(first.url, ft.conns[1].url)
        assertEquals(first.token, ft.conns[1].token)
        assertEquals(3_824_000L, s.bufferedBytes)
        ft.conns[1].listener.onOpen()
        assertEquals(3_824_000, ft.conns[1].audioBytes)
        assertTrue(ft.conns[1].texts.last().contains("\"end\""))
        ft.conns[1].listener.onText(okResult)
        assertEquals(UiText.Res(R.string.audio_trimmed, listOf(UiText.Res(R.string.duration_minutes, listOf(2)))),
            (s.state.value as SessionState.Done).result.notice)
    }

    @Test fun tooLongWithinHostLimitResendsEverythingWithoutNotice() {
        val s = session()
        s.start(cfg.copy(maxAudioSeconds = 600.0))
        repeat(1500) { s.onAudio(frame()) } // 150 s, well below the host's 600 s
        val first = ft.conns.single(); first.listener.onOpen()
        first.listener.onText("""{"type":"error","code":"too_long","max_audio_seconds":600}""")
        assertEquals(SessionState.Transcribing, s.state.value)
        assertEquals(4_800_000L, s.bufferedBytes)
        ft.conns[1].listener.onOpen()
        assertEquals(4_800_000, ft.conns[1].audioBytes)
        ft.conns[1].listener.onText(okResult)
        assertNull((s.state.value as SessionState.Done).result.notice)
    }

    @Test fun tooLongUsesLimitFromEarlierReady() {
        val s = session()
        s.start(cfg.copy(maxAudioSeconds = 600.0))
        s.onAudio(frame())
        ft.conns[0].listener.onOpen()
        ft.conns[0].listener.onText("""{"type":"ready","max_audio_seconds":125}""")
        s.stop()
        ft.conns[0].listener.onText("""{"type":"error","code":"too_long"}""")
        assertEquals(2, ft.conns.size)
        ft.conns[1].listener.onOpen()
        ft.conns[1].listener.onText(okResult)
        assertNull((s.state.value as SessionState.Done).result.notice) // nothing was cut
    }

    @Test fun secondTooLongDoesNotOpenThirdConnection() {
        val s = session()
        s.start(cfg); s.onAudio(frame()); ft.conns[0].listener.onOpen(); s.stop()
        ft.conns[0].listener.onText("""{"type":"error","code":"too_long","max_audio_seconds":120}""")
        ft.conns[1].listener.onOpen()
        ft.conns[1].listener.onText("""{"type":"error","code":"too_long","max_audio_seconds":120}""")
        assertEquals(2, ft.conns.size)
        assertEquals(tooLongMessage, (s.state.value as SessionState.Error).message)
        assertEquals(3200L, s.bufferedBytes)
    }

    @Test fun resultTimeoutWaitsUntilUploadQueueDrains() {
        val s = DictationSession(ft, scope, resultTimeoutMs = 80, queuePollMs = 10,
            uploadStallMs = 2000, autoRecover = false)
        s.start(cfg); s.onAudio(frame()); val c = ft.conns.single(); c.listener.onOpen()
        c.queued = 100; s.stop()
        Thread.sleep(200)
        assertEquals(SessionState.Transcribing, s.state.value)
        c.queued = 0
        waitFor { s.state.value is SessionState.Error }
        assertEquals(UiText.Res(R.string.cannot_reach_server, listOf(UiText.Res(R.string.result_timeout))),
            (s.state.value as SessionState.Error).message)
    }

    @Test fun stalledUploadFailsAttempt() {
        val s = DictationSession(ft, scope, resultTimeoutMs = 80, queuePollMs = 10,
            uploadStallMs = 80, autoRecover = false)
        s.start(cfg); s.onAudio(frame()); val c = ft.conns.single(); c.listener.onOpen()
        c.queued = 100; s.stop()
        waitFor { s.state.value is SessionState.Error }
        assertEquals(UiText.Res(R.string.cannot_reach_server, listOf(UiText.Res(R.string.upload_stalled))),
            (s.state.value as SessionState.Error).message)
    }

    @Test fun modelNotInstalledIsFinalKeepsBufferAndRetryUsesSwitchedLanguage() {
        val s = session()
        s.start(cfg); s.onAudio(frame()); ft.conns[0].listener.onOpen(); s.stop()
        ft.conns[0].listener.onText("""{"type":"error","code":"model_not_installed","message":"x"}""")
        val e = s.state.value as SessionState.Error
        assertEquals(UiText.Res(R.string.host_model_missing, listOf(UiText.Res(R.string.language_swedish_lower))), e.message)
        assertTrue(e.retryable)
        assertEquals(1, ft.conns.size) // no fall-through to the next server
        assertEquals(3200L, s.bufferedBytes)
        s.setLang("en")
        s.retry()
        assertEquals(2, ft.conns.size)
        assertEquals("wss://b.example/v1/dictate", ft.conns[1].url)
        ft.conns[1].listener.onOpen()
        assertTrue(ft.conns[1].texts[0].contains(""""lang":"en""""))
        assertEquals(3200, ft.conns[1].audioBytes)
        assertTrue(ft.conns[1].texts.last().contains(""""type":"end""""))
        ft.conns[1].listener.onText(okResult)
        assertTrue(s.state.value is SessionState.Done)
    }

    @Test fun modelNotInstalledInReplyToEndWithLangOverrideNamesThatLanguage() {
        val s = session()
        s.start(cfg); s.onAudio(frame()); ft.conns[0].listener.onOpen(); s.setLang("en"); s.stop()
        ft.conns[0].listener.onText("""{"type":"error","code":"model_not_installed","message":"x"}""")
        assertEquals(UiText.Res(R.string.host_model_missing, listOf(UiText.Res(R.string.language_english_lower))), (s.state.value as SessionState.Error).message)
    }

    @Test fun missingServerAndTokenFailBeforeRecording() {
        val s = session()
        s.start(cfg.copy(server = null))
        assertEquals(UiText.Res(R.string.no_server_selected), (s.state.value as SessionState.Error).message)
        s.onAudio(frame()); assertEquals(0L, s.bufferedBytes)
        s.start(cfg.copy(server = selected.copy(url = "")))
        assertEquals(UiText.Res(R.string.no_server_selected), (s.state.value as SessionState.Error).message)
        s.start(cfg.copy(server = selected.copy(token = "")))
        assertEquals(UiText.Res(R.string.server_missing_token), (s.state.value as SessionState.Error).message)
        assertTrue(ft.conns.isEmpty())
    }

    @Test fun backPressureStallAfterStopFailsBeforeEndIsSent() {
        val s = DictationSession(ft, scope, maxQueuedBytes = 100, queuePollMs = 10,
            uploadStallMs = 80, autoRecover = false)
        s.start(cfg); repeat(3) { s.onAudio(frame()) }
        val c = ft.conns.single(); c.queued = 1000; c.listener.onOpen()
        s.stop()
        waitFor { s.state.value is SessionState.Error }
        assertEquals(UiText.Res(R.string.cannot_reach_server, listOf(UiText.Res(R.string.upload_stalled))),
            (s.state.value as SessionState.Error).message)
        assertFalse(c.texts.any { it.contains("\"type\":\"end\"") })
    }

    @Test fun recordingIsNotAbortedByBackPressureStall() {
        val s = DictationSession(ft, scope, maxQueuedBytes = 100, queuePollMs = 10,
            uploadStallMs = 80, autoRecover = false)
        s.start(cfg); s.onAudio(frame())
        val c = ft.conns.single(); c.queued = 1000; c.listener.onOpen()
        Thread.sleep(180)
        assertEquals(SessionState.Recording, s.state.value)
        c.queued = 0; s.stop()
        waitFor { c.texts.any { it.contains("\"type\":\"end\"") } }
        assertTrue(c.texts.any { it.contains("\"type\":\"end\"") })
    }

    @Test fun backPressureDefersFlush() {
        val s = DictationSession(ft, scope, maxQueuedBytes = 100)
        s.start(cfg); repeat(3) { s.onAudio(frame()) }
        ft.conns[0].queued = 1000
        ft.conns[0].listener.onOpen()
        assertEquals(0, ft.conns[0].binaries.size)
        ft.conns[0].queued = 0
        val deadline = System.currentTimeMillis() + 2000
        while (ft.conns[0].binaries.size < 3 && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertEquals(3, ft.conns[0].binaries.size)
    }

    private fun waitFor(cond: () -> Boolean) {
        val d = System.currentTimeMillis() + 3000
        while (!cond() && System.currentTimeMillis() < d) Thread.sleep(10)
    }

    @Test fun setProofreadIsSentWithEndAndOnManualRetry() {
        val s = session()
        s.start(cfg); s.onAudio(frame()); ft.conns[0].listener.onOpen()
        s.setProofread(ProofreadMode.OFF); s.stop()
        assertEquals("""{"type":"end","proofread":"off"}""", ft.conns[0].texts.last())
        ft.conns[0].listener.onClosed()
        assertEquals(1, ft.conns.size)
        s.retry(); ft.conns[1].listener.onOpen()
        assertEquals("""{"type":"end","proofread":"off"}""", ft.conns[1].texts.last())
    }

    @Test fun silenceAutoStops() {
        val s = session()
        s.start(cfg.copy(silenceSeconds = 1.0))
        ft.conns[0].listener.onOpen()
        fun tone(a: Int) = ByteArray(3200).also { b -> for (i in 0 until 1600) { val v = if (i % 2 == 0) a else -a; b[2*i] = (v and 0xFF).toByte(); b[2*i+1] = (v shr 8).toByte() } }
        repeat(4) { s.onAudio(tone(30)) }
        repeat(5) { s.onAudio(tone(8000)) }
        repeat(10) { s.onAudio(tone(30)) }
        assertEquals(SessionState.Transcribing, s.state.value)
        assertTrue(ft.conns[0].texts.last().contains("end"))
    }

    // ---- max length / 10-minute dictation ----

    private val hostLimitBytes = 600 * 32_000L

    @Test fun tenMinutesStopsBelowHostLimitAndSendsEverythingWithBackPressure() {
        val s = DictationSession(ft, scope, resultTimeoutMs = 60_000)
        s.start(cfg.copy(maxAudioSeconds = 600.0))
        assertEquals(599_500L, s.maxMs.value)
        val c = ft.conns[0]
        // Slow socket: every send adds to the queue, a "network" thread drains 4 MB per 10 ms.
        var maxQueued = 0L
        c.onBinary = { c.queued += it.size; if (c.queued > maxQueued) maxQueued = c.queued }
        val drain = Thread {
            while (!Thread.currentThread().isInterrupted) {
                c.queued = maxOf(0L, c.queued - 4_000_000)
                try { Thread.sleep(10) } catch (_: InterruptedException) { return@Thread }
            }
        }.apply { isDaemon = true; start() }
        try {
            // The connection is not open yet (host slow): record the whole 10 minutes in 100 frames of ~192 kB.
            val frame = ByteArray(191_840)
            repeat(100) { s.onAudio(frame) }
            // Max length reached: behaves like Stop, never like a discard.
            assertEquals(SessionState.Transcribing, s.state.value)
            assertEquals(19_184_000L, s.bufferedBytes)
            assertTrue("must stay below the host limit", s.bufferedBytes < hostLimitBytes)
            c.listener.onOpen()
            waitFor { c.texts.lastOrNull()?.contains("\"end\"") == true }
            assertEquals(19_184_000, c.audioBytes)
            assertTrue("start + end sent", c.texts.first().contains("start") && c.texts.last().contains("end"))
            // Back-pressure held the queue near the 2 MB threshold (plus at most one frame).
            assertTrue("queue peaked at $maxQueued", maxQueued <= 2_000_000 + frame.size)
        } finally { drain.interrupt() }
    }

    @Test fun lastFrameIsTrimmedSoTheLimitIsNeverExceeded() {
        val s = session()
        s.start(cfg.copy(maxAudioSeconds = 1.0)) // 32 000 bytes
        ft.conns[0].listener.onOpen()
        s.onAudio(ByteArray(20_000))
        assertEquals(SessionState.Recording, s.state.value)
        s.onAudio(ByteArray(20_000)) // only 12 000 bytes of budget left: trimmed
        assertEquals(32_000L, s.bufferedBytes)
        assertEquals(SessionState.Transcribing, s.state.value)
        s.onAudio(ByteArray(3200)) // ignored after the stop
        assertEquals(32_000L, s.bufferedBytes)
        assertTrue(ft.conns[0].texts.last().contains("end"))
    }

    @Test fun userMaxBelowHostLimitStopsAtThatLength() {
        val s = session()
        s.start(cfg.copy(maxAudioSeconds = 60.0))
        assertEquals(60_000L, s.maxMs.value)
        repeat(599) { s.onAudio(frame()) }
        assertEquals(SessionState.Recording, s.state.value)
        s.onAudio(frame())
        assertEquals(SessionState.Transcribing, s.state.value)
        assertEquals(1_920_000L, s.bufferedBytes)
    }

    @Test fun silenceOffNeverStopsOnSilence() {
        val s = session()
        s.start(cfg.copy(silenceSeconds = 0.0))
        fun tone(a: Int) = ByteArray(3200).also { b -> for (i in 0 until 1600) { val v = if (i % 2 == 0) a else -a; b[2*i] = (v and 0xFF).toByte(); b[2*i+1] = (v shr 8).toByte() } }
        repeat(4) { s.onAudio(tone(30)) }
        repeat(5) { s.onAudio(tone(8000)) }
        repeat(400) { s.onAudio(tone(30)) } // 40 s of silence after speech
        assertEquals(SessionState.Recording, s.state.value)
    }

    @Test fun chipLanguageChosenMidRecordingIsSentWithEnd() {
        val s = session()
        s.start(cfg); s.onAudio(frame()); ft.conns[0].listener.onOpen()
        s.setLang("en")
        s.stop()
        assertEquals("""{"type":"end","proofread":"intuitive","lang":"en"}""", ft.conns[0].texts.last())
    }

    // ---- server chain (fallback between servers) ----

    private val srvA = ServerConfig("A", "wss://a.example", "tok-a")
    private val srvB = ServerConfig("B", "wss://b.example", "tok-b")
    private val srvC = ServerConfig("", "https://c.example:8766", "tok-c")
    private val chainCfg = SessionConfig(srvA, "sv", ProofreadMode.INTUITIVE, silenceSeconds = 0.0,
        fallbackServers = listOf(srvB, srvC))
    private val offline = UiText.Res(R.string.external_error, listOf(UiText.Raw("offline")))
    private val unauthorized = UiText.Res(R.string.invalid_token_401_capital)

    @Test fun activeServerDoesNotAnswerSoTheNextOneGetsTheWholeUtteranceWhileRecording() {
        val s = session()
        s.start(chainCfg.copy(progressive = true))
        assertEquals(ConnState.Connecting(srvA), s.connection.value)
        s.onAudio(frame()); s.onAudio(frame())
        ft.conns[0].listener.onOpen()
        ft.conns[0].listener.onText("""{"type":"partial","seq":1,"text":"halv"}""")
        ft.conns[0].listener.onFailure(offline)
        assertEquals(SessionState.Recording, s.state.value) // recording goes on
        assertEquals(2, ft.conns.size)
        assertEquals("wss://b.example/v1/dictate", ft.conns[1].url)
        assertEquals("tok-b", ft.conns[1].token)
        assertEquals(ConnState.Connecting(srvB), s.connection.value)
        assertEquals("", s.partialText.value) // the earlier server's partials are dropped
        ft.conns[1].listener.onOpen()
        assertEquals(ConnState.Connected(srvB), s.connection.value)
        assertEquals(2, ft.conns[1].binaries.size) // everything recorded so far, from the start
        s.onAudio(frame())
        assertEquals(3, ft.conns[1].binaries.size) // and the audio keeps streaming
        s.stop()
        assertTrue(ft.conns[1].texts.last().contains("\"end\""))
        ft.conns[1].listener.onText(okResult)
        val done = s.state.value as SessionState.Done
        assertEquals(UiText.Res(R.string.server_fallback_used, listOf(UiText.Raw("A"), UiText.Raw("B"))), done.result.notice)
        assertEquals(srvB, s.resultServer)
    }

    @Test fun anActiveServerResultHasNoFallbackNotice() {
        val s = session()
        s.start(chainCfg); s.onAudio(frame()); ft.conns[0].listener.onOpen(); s.stop()
        ft.conns[0].listener.onText(okResult)
        assertNull((s.state.value as SessionState.Done).result.notice)
        assertEquals(srvA, s.resultServer)
    }

    @Test fun connectTimeoutMovesOnToTheNextServer() {
        val s = session(timeout = 60)
        s.start(chainCfg)
        waitFor { ft.conns.size >= 2 }
        assertEquals("wss://b.example/v1/dictate", ft.conns[1].url)
        assertEquals(ConnState.Connecting(srvB), s.connection.value)
    }

    @Test fun socketThatOpensButNeverAcknowledgesStartMovesOnAfterStop() {
        val s = session(timeout = 150)
        s.start(chainCfg)
        val first = ft.conns.single()
        first.listener.onOpen()
        val audio = frame()
        s.onAudio(audio)
        s.stop()
        waitFor { ft.conns.size >= 2 }
        val second = ft.conns[1]
        assertTrue(first.aborted)
        second.listener.onOpen()
        second.listener.onText("""{"type":"ready"}""")
        assertArrayEquals(audio, second.binaries.single())
        assertTrue(second.texts.last().contains(""""type":"end""""))
        second.listener.onText(okResult)
        assertEquals(srvB, s.resultServer)
    }

    @Test fun rejectedStartMovesOnBeforeAnyAudioIsSent() {
        val s = session()
        s.start(chainCfg)
        val first = ft.conns.single()
        first.rejectText = true
        s.onAudio(frame())
        first.listener.onOpen()
        assertTrue(first.binaries.isEmpty())
        assertEquals(ConnState.Connecting(srvB), s.connection.value)
    }

    @Test fun readyCancelsTheStartDeadlineWhileRecording() {
        val s = session(timeout = 150)
        s.start(chainCfg)
        val first = ft.conns.single()
        first.listener.onOpen()
        first.listener.onText("""{"type":"ready"}""")
        Thread.sleep(350)
        assertEquals(ConnState.Connected(srvA), s.connection.value)
        assertFalse(first.aborted)
    }

    @Test fun badRequestFromServerMovesOnAndReplaysAudio() {
        val s = session()
        s.start(chainCfg)
        val first = ft.conns.single()
        first.listener.onOpen()
        val audio = frame()
        s.onAudio(audio)
        s.stop()
        first.listener.onText("""{"type":"error","code":"bad_request","message":"unsupported codec"}""")
        val second = ft.conns[1]
        second.listener.onOpen()
        assertArrayEquals(audio, second.binaries.single())
        second.listener.onText(okResult)
        assertEquals(srvB, s.resultServer)
    }

    @Test fun emptyResponseWithRecordedAudioMovesOn() {
        val responses = listOf(
            """{"type":"result","raw":"","text":" "}""",
            """{"type":"error","code":"empty_audio"}""",
        )
        for (response in responses) {
            val transport = FakeTransport()
            val s = DictationSession(transport, scope, autoRecover = false)
            s.start(chainCfg)
            val first = transport.conns.single()
            first.listener.onOpen()
            val audio = speech()
            for (chunk in audio) s.onAudio(chunk)
            s.stop()
            first.listener.onText(response)
            val second = transport.conns[1]
            second.listener.onOpen()
            assertArrayEquals(audio.reduce { a, b -> a + b }, second.binaries.reduce { a, b -> a + b })
            second.listener.onText(okResult)
            assertEquals(srvB, s.resultServer)
        }
    }

    @Test fun lastServerCanReturnAnEmptyResultForSilence() {
        val s = session()
        s.start(chainCfg.copy(fallbackServers = listOf(srvB)))
        ft.conns.single().listener.onFailure(offline)
        s.onAudio(frame())
        s.stop()
        ft.conns[1].listener.onOpen()
        ft.conns[1].listener.onText("""{"type":"result","raw":"","text":""}""")
        assertEquals("", (s.state.value as SessionState.Done).result.text)
        assertEquals(srvB, s.resultServer)
    }

    @Test fun tooLongTriesTheNextServerWithUntrimmedAudio() {
        val s = session()
        s.start(chainCfg)
        val first = ft.conns.single()
        first.listener.onOpen()
        val audio = frame(32_000)
        s.onAudio(audio)
        s.stop()
        first.listener.onText("""{"type":"error","code":"too_long","max_audio_seconds":1}""")
        assertEquals(ConnState.Connecting(srvB), s.connection.value)
        val second = ft.conns[1]
        second.listener.onOpen()
        assertArrayEquals(audio, second.binaries.single())
        second.listener.onText(okResult)
        assertEquals(srvB, s.resultServer)
    }

    @Test fun lateHostLimitTriesTheNextServerBeforeCuttingRecordedAudio() {
        val s = session()
        s.start(chainCfg)
        val first = ft.conns.single()
        val audio = frame(32_000)
        s.onAudio(audio)
        first.listener.onOpen()
        first.listener.onText("""{"type":"ready","max_audio_seconds":1}""")
        assertEquals(SessionState.Recording, s.state.value)
        assertEquals(ConnState.Connecting(srvB), s.connection.value)
        ft.conns[1].listener.onOpen()
        assertArrayEquals(audio, ft.conns[1].binaries.single())
    }

    @Test fun missingActiveServerCredentialsStillAllowAConfiguredBackup() {
        for (primary in listOf(srvA.copy(token = ""), srvA.copy(url = ""))) {
            val transport = FakeTransport()
            val s = DictationSession(transport, scope, autoRecover = false)
            val backup = srvB.copy(pin = "backup-pin")
            s.start(chainCfg.copy(server = primary, fallbackServers = listOf(backup)))
            assertEquals(SessionState.Recording, s.state.value)
            assertEquals(ConnState.Connecting(backup), s.connection.value)
            val conn = transport.conns.single()
            assertEquals(Protocol.dictateUrl(backup.url), conn.url)
            assertEquals(backup.token, conn.token)
            assertEquals(backup.pin, conn.pin)
        }
    }

    @Test fun callbacksFromCancelledAttemptsDoNotAffectTheNextRecording() {
        val s = session()
        s.start(chainCfg)
        val first = ft.conns[0]
        first.listener.onFailure(offline)
        val backup = ft.conns[1]
        backup.listener.onOpen()
        s.onAudio(frame())
        s.cancel()

        s.start(chainCfg)
        val next = ft.conns[2]
        backup.listener.onFailure(offline)
        first.listener.onClosed()
        backup.listener.onText(okResult)
        assertEquals(3, ft.conns.size)
        assertEquals(ConnState.Connecting(srvA), s.connection.value)
        assertEquals(0L, s.bufferedBytes)

        next.listener.onFailure(offline)
        assertEquals(ConnState.Connecting(srvB), s.connection.value)
    }

    @Test fun closedBeforeResultAndServerErrorsMoveOn() {
        for (error in listOf("not_ready", "internal", "model_not_installed")) {
            val local = FakeTransport()
            val s = DictationSession(local, scope, connectTimeoutMs = 3000, autoRecover = false)
            s.start(chainCfg); s.onAudio(frame()); local.conns[0].listener.onOpen(); s.stop()
            local.conns[0].listener.onText("""{"type":"error","code":"$error","message":"x"}""")
            assertEquals(error, 2, local.conns.size)
            assertEquals(error, SessionState.Transcribing, s.state.value)
        }
        val s = session()
        s.start(chainCfg); s.onAudio(frame()); ft.conns[0].listener.onOpen(); s.stop()
        ft.conns[0].listener.onClosed()
        assertEquals(2, ft.conns.size)
    }

    @Test fun aLongPromptIsOnlySentToAServerThatTakesIt() {
        val s = DictationSession(ft, scope, autoRecover = false,
            promptLimit = { if (it.url == srvA.url) 16_000 else 4_000 })
        val long = "x".repeat(10_000)
        s.start(chainCfg.copy(server = srvA, fallbackServers = listOf(srvB), proofreadPrompt = long))
        waitFor { ft.conns.size == 1 }
        ft.conns[0].listener.onOpen()
        assertTrue(ft.conns[0].texts.single().contains(long))
        ft.conns[0].listener.onFailure(offline)
        waitFor { ft.conns.size == 2 }
        ft.conns[1].listener.onOpen()
        assertFalse(ft.conns[1].texts.first().contains("prompt"))
    }

    @Test fun cancelWhileAskingForThePromptLimitOpensNothing() {
        val gate = kotlinx.coroutines.CompletableDeferred<Int>()
        val s = DictationSession(ft, scope, promptLimit = { gate.await() })
        s.start(cfg.copy(proofreadPrompt = "x".repeat(10_000)))
        s.cancel()
        gate.complete(16_000)
        Thread.sleep(100)
        assertTrue(ft.conns.isEmpty())
    }

    @Test fun unauthorizedActiveServerDoesNotStopTheChain() {
        val s = session()
        s.start(chainCfg); s.onAudio(frame())
        ft.conns[0].listener.onFailure(unauthorized)
        assertEquals(2, ft.conns.size)
        assertEquals(SessionState.Recording, s.state.value)
        ft.conns[1].listener.onOpen(); s.stop()
        ft.conns[1].listener.onText(okResult)
        assertTrue(s.state.value is SessionState.Done)
    }

    @Test fun serverErrorCodeForABadTokenAlsoMovesOn() {
        val s = session()
        s.start(chainCfg); s.onAudio(frame()); ft.conns[0].listener.onOpen(); s.stop()
        ft.conns[0].listener.onText("""{"type":"error","code":"unauthorized","message":"no"}""")
        assertEquals(2, ft.conns.size)
    }

    @Test fun whenEveryServerAnswers401TheTokenErrorIsShownWithThePhoneAsFallback() {
        val s = DictationSession(ft, scope, connectTimeoutMs = 3000, autoRecover = true, autoRetryDelayMs = 0,
            localSpeech = LocalSpeech { _, _, _ -> "x" }, localAvailable = { true })
        s.start(chainCfg); s.onAudio(frame()); ft.conns[0].listener.onOpen(); s.stop()
        ft.conns[0].listener.onFailure(unauthorized)
        ft.conns[1].listener.onFailure(unauthorized)
        assertEquals(SessionState.Transcribing, s.state.value)
        ft.conns[2].listener.onFailure(unauthorized)
        val e = s.state.value as SessionState.Error
        assertEquals(unauthorized, e.message)
        assertFalse(e.retryable)
        assertTrue(s.canTranscribeOnDevice.value)
        assertEquals(3, ft.conns.size) // no automatic resend on a bad token
    }

    @Test fun mixedFailuresAreNotATokenErrorAndOfferTheLocalFallback() {
        val s = DictationSession(ft, scope, connectTimeoutMs = 3000, autoRecover = false,
            localSpeech = LocalSpeech { _, _, _ -> "x" }, localAvailable = { true })
        s.start(chainCfg); s.onAudio(frame()); ft.conns[0].listener.onOpen(); s.stop()
        ft.conns[0].listener.onFailure(unauthorized)
        ft.conns[1].listener.onFailure(offline)
        ft.conns[2].listener.onFailure(offline)
        val e = s.state.value as SessionState.Error
        assertEquals(UiText.Res(R.string.cannot_reach_server, listOf(offline)), e.message)
        assertTrue(e.retryable)
        assertTrue(s.canTranscribeOnDevice.value)
    }

    @Test fun withoutBackupBadRequestAndTooLongStillSurfaceErrors() {
        val s = session()
        s.start(cfg); s.onAudio(frame()); ft.conns[0].listener.onOpen(); s.stop()
        ft.conns[0].listener.onText("""{"type":"error","code":"bad_request","message":"x"}""")
        assertEquals(1, ft.conns.size)
        assertTrue(s.state.value is SessionState.Error)
        val u = FakeTransport()
        val l = DictationSession(u, scope, autoRecover = false)
        l.start(cfg); l.onAudio(frame()); u.conns[0].listener.onOpen(); l.stop()
        u.conns[0].listener.onText("""{"type":"error","code":"too_long","message":"x"}""")
        assertEquals(1, u.conns.size)
        assertEquals(tooLongMessage, (l.state.value as SessionState.Error).message)
    }

    @Test fun emptyAudioWithoutRecordingDoesNotSwitchServer() {
        val t = FakeTransport()
        val e = DictationSession(t, scope, autoRecover = false)
        e.start(chainCfg); t.conns[0].listener.onOpen(); e.stop()
        t.conns[0].listener.onText("""{"type":"error","code":"empty_audio","message":"x"}""")
        assertEquals(1, t.conns.size)
        assertTrue(e.state.value is SessionState.Done)
    }

    @Test fun withoutFallbackServersNothingSwitches() {
        val s = session()
        s.start(chainCfg.copy(fallbackServers = emptyList())); s.onAudio(frame())
        ft.conns[0].listener.onFailure(offline)
        s.stop()
        assertEquals(1, ft.conns.size)
        assertTrue(s.state.value is SessionState.Error)
    }

    @Test fun fallbackServersGetPlainPcmAndNoProgressiveWhileTheActiveOneGetsOpus() {
        val s = DictationSession(ft, scope, autoRecover = false, encoderFactory = {
            object : AudioEncoder {
                override val codec = "opus"
                override fun encode(pcm: ByteArray) = byteArrayOf(1)
                override fun finish() = byteArrayOf(2)
                override fun release() = Unit
            }
        })
        s.start(chainCfg.copy(progressive = true, features = setOf("opus")))
        s.onAudio(frame()); s.onAudio(frame())
        ft.conns[0].listener.onOpen()
        assertTrue(ft.conns[0].texts.first().contains("\"codec\":\"opus\""))
        assertTrue(ft.conns[0].texts.first().contains("\"progressive\":true"))
        assertEquals(listOf(1, 1), ft.conns[0].binaries.map { it[0].toInt() })
        ft.conns[0].listener.onFailure(offline)
        ft.conns[1].listener.onOpen()
        val start = ft.conns[1].texts.first()
        assertFalse(start, start.contains("codec"))
        assertFalse(start, start.contains("progressive"))
        assertEquals(2, ft.conns[1].binaries.size)
        assertTrue(ft.conns[1].binaries.all { it.size == 3200 })
        assertEquals("pcm16", s.lastCodec)
        s.onAudio(frame()); s.stop()
        assertEquals(3, ft.conns[1].binaries.size)
        assertTrue(ft.conns[1].binaries.all { it.size == 3200 }) // never the Opus tail
    }

    @Test fun everyServerIsTriedOnceThenTheActiveOneGetsTheUsualSingleResend() {
        val s = session(recover = true)
        s.start(chainCfg); s.onAudio(frame()); ft.conns[0].listener.onOpen(); s.stop()
        ft.conns[0].listener.onFailure(offline)
        ft.conns[1].listener.onFailure(offline)
        assertEquals(3, ft.conns.size)
        assertEquals("wss://c.example:8766/v1/dictate", ft.conns[2].url)
        assertEquals(ConnState.Connecting(srvC), s.connection.value)
        ft.conns[2].listener.onFailure(offline)
        waitFor { ft.conns.size == 4 }
        assertEquals(listOf("wss://a.example/v1/dictate", "wss://b.example/v1/dictate", "wss://c.example:8766/v1/dictate", "wss://a.example/v1/dictate"),
            ft.conns.map { it.url })
        assertEquals(ConnState.Connecting(srvA), s.connection.value)
        ft.conns[3].listener.onFailure(offline) // the resend does not start a new round
        assertEquals(4, ft.conns.size)
        val e = s.state.value as SessionState.Error
        assertEquals(UiText.Res(R.string.cannot_reach_server, listOf(offline)), e.message)
        assertTrue(e.retryable)
    }

    @Test fun retryStartsOverFromTheActiveServerWithTheWholeChain() {
        val s = session()
        s.start(chainCfg); s.onAudio(frame()); ft.conns[0].listener.onOpen(); s.stop()
        ft.conns[0].listener.onFailure(offline)
        ft.conns[1].listener.onFailure(offline)
        ft.conns[2].listener.onFailure(offline)
        assertTrue(s.state.value is SessionState.Error)
        s.retry()
        assertEquals(4, ft.conns.size)
        assertEquals("wss://a.example/v1/dictate", ft.conns[3].url)
        assertEquals(ConnState.Connecting(srvA), s.connection.value)
        ft.conns[3].listener.onFailure(offline)
        assertEquals(5, ft.conns.size)
        assertEquals("wss://b.example/v1/dictate", ft.conns[4].url)
        ft.conns[4].listener.onOpen()
        assertEquals(1, ft.conns[4].binaries.size)
        ft.conns[4].listener.onText(okResult)
        assertTrue(s.state.value is SessionState.Done)
    }

    @Test fun trimmingAfterSwitchingFromOpusCutsThePcmAndKeepsBothNotices() {
        val s = DictationSession(ft, scope, autoRecover = false, encoderFactory = {
            object : AudioEncoder {
                override val codec = "opus"
                override fun encode(pcm: ByteArray) = byteArrayOf(1)
                override fun finish() = byteArrayOf(2)
                override fun release() = Unit
            }
        })
        s.start(chainCfg.copy(maxAudioSeconds = 600.0, features = setOf("opus"), fallbackServers = listOf(srvB)))
        repeat(1210) { s.onAudio(frame()) }
        ft.conns[0].listener.onOpen()
        ft.conns[0].listener.onFailure(offline)
        ft.conns[1].listener.onOpen()
        ft.conns[1].listener.onText("""{"type":"error","code":"too_long","max_audio_seconds":120}""")
        assertEquals(3, ft.conns.size)
        assertEquals("wss://b.example/v1/dictate", ft.conns[2].url)
        assertEquals(3_824_000L, s.bufferedBytes)
        ft.conns[2].listener.onOpen()
        assertEquals(3_824_000, ft.conns[2].audioBytes)
        ft.conns[2].listener.onText(okResult)
        val trimmed = UiText.Res(R.string.audio_trimmed, listOf(UiText.Res(R.string.duration_minutes, listOf(2))))
        val used = UiText.Res(R.string.server_fallback_used, listOf(UiText.Raw("A"), UiText.Raw("B")))
        assertEquals(UiText.Res(R.string.notices_joined, listOf(used, trimmed)), (s.state.value as SessionState.Done).result.notice)
    }

    @Test fun serverWithoutLabelIsNamedByItsHost() {
        assertEquals("c.example", srvC.displayName)
        assertEquals("A", srvA.displayName)
        assertEquals("host.example", ServerConfig("  ", "host.example/x", "t").displayName)
    }
}
