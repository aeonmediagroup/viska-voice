package se.idealvision.viska.voice.session

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import se.idealvision.viska.voice.R
import se.idealvision.viska.voice.local.LocalProgressiveSegmenter
import se.idealvision.viska.voice.local.LocalSpeech
import se.idealvision.viska.voice.net.ProofreadMode
import se.idealvision.viska.voice.net.ServerConfig
import se.idealvision.viska.voice.proofread.CloudProofreader
import se.idealvision.viska.voice.ui.UiText

class LocalSessionTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @After fun close() = scope.cancel()
    private fun awaitDone(s: DictationSession): SessionState.Done {
        repeat(200) {
            (s.state.value as? SessionState.Done)?.let { return it }
            Thread.sleep(10)
        }
        fail("Did not finish: ${s.state.value}")
        error("unreachable")
    }
    private fun sound(seconds: Int) = ShortArray(16000 * seconds) { 8000 }

    @Test fun pauseCutAfterFifteenSecondsAndTail() {
        val s = LocalProgressiveSegmenter()
        assertTrue(s.feed(sound(15)).isEmpty())
        val cut = s.feed(ShortArray(16000))
        assertEquals(1, cut.size)
        assertTrue(cut.single().pcm.size >= 15 * 16000)
        s.feed(sound(2))
        assertEquals(2 * 16000 + 6400, s.tail().size)
    }
    @Test fun forcedCutAtThirtySeconds() {
        val s = LocalProgressiveSegmenter()
        assertTrue(s.feed(sound(29)).isEmpty())
        assertEquals(30 * 16000, s.feed(sound(1)).single().pcm.size)
        assertTrue(s.tail().isEmpty())
    }
    @Test fun deviceDictationWithCloudProofreadingAndNoNetwork() {
        val transport = FakeTransport()
        var seen = ""
        val s = DictationSession(transport, scope, localSpeech = LocalSpeech { pcm, _, _ ->
            assertEquals(1600, pcm.size); "hej"
        }, cloudProofreader = CloudProofreader { raw, _, _, _, _ -> seen = raw; "Hej." })
        s.start(SessionConfig(null, proofread = ProofreadMode.INTUITIVE, silenceSeconds = 0.0,
            engineMode = "device", ollamaKey = "fake"))
        s.onAudio(ByteArray(3200)); s.stop()
        val result = awaitDone(s).result
        assertEquals("hej", seen)
        assertEquals("Hej.", result.text)
        assertTrue(result.proofreadApplied)
        assertTrue(transport.conns.isEmpty())
    }
    // Pieces are transcribed while the user speaks, but proofreading must get the whole
    // dictation at once: the intuitive prompt relies on the larger context.
    @Test fun progressiveDictationIsProofreadOnceWithTheWholeTranscript() {
        var pieces = 0
        val seen = mutableListOf<String>()
        val s = DictationSession(FakeTransport(), scope, localSpeech = LocalSpeech { _, _, _ ->
            "del${++pieces}"
        }, cloudProofreader = CloudProofreader { raw, _, _, _, _ ->
            synchronized(seen) { seen.add(raw) }; "Rättad."
        })
        s.start(SessionConfig(null, proofread = ProofreadMode.INTUITIVE, silenceSeconds = 0.0,
            engineMode = "device", ollamaKey = "fake", localProgressive = true))
        val second = ByteArray(32000) { if (it % 2 == 1) 0x1f else 0 }
        repeat(32) { s.onAudio(second) }
        s.stop()
        val result = awaitDone(s).result
        assertTrue(pieces >= 2)
        assertEquals(listOf((1..pieces).joinToString(" ") { "del$it" }), synchronized(seen) { seen.toList() })
        assertEquals("Rättad.", result.text)
    }
    @Test fun cloudFailurePreservesRawText() {
        val s = DictationSession(FakeTransport(), scope, localSpeech = LocalSpeech { _, _, _ -> "hej" },
            cloudProofreader = CloudProofreader { _, _, _, _, _ -> error("offline") })
        s.start(SessionConfig(null, silenceSeconds = 0.0, engineMode = "device", ollamaKey = "fake"))
        s.onAudio(ByteArray(3200)); s.stop()
        val result = awaitDone(s).result
        assertEquals("hej", result.text)
        assertFalse(result.proofreadApplied)
        assertEquals(R.string.cloud_proofread_failed, (result.notice as UiText.Res).id)
    }
    @Test fun serverFallbackRetainsPcmEvenWhenOpusIsUsed() {
        val transport = FakeTransport()
        var samples = 0
        val s = DictationSession(transport, scope, autoRecover = false,
            encoderFactory = { object : se.idealvision.viska.voice.audio.AudioEncoder {
                override val codec = "opus"
                override fun encode(pcm: ByteArray) = byteArrayOf(1)
                override fun finish() = byteArrayOf(2)
                override fun release() = Unit
            } }, localSpeech = LocalSpeech { pcm, _, _ -> samples = pcm.size; "hej" },
            localAvailable = { true })
        s.start(SessionConfig(ServerConfig("host", "wss://host.example", "token"),
            silenceSeconds = 0.0, proofread = ProofreadMode.OFF))
        s.onAudio(ByteArray(3200)); s.stop()
        transport.conns.single().listener.onFailure(UiText.Res(R.string.connection_closed))
        assertTrue(s.canTranscribeOnDevice.value)
        s.transcribeOnDevice()
        val result = awaitDone(s).result
        assertEquals(1600, samples)
        assertEquals(R.string.device_fallback_used, (result.notice as UiText.Res).id)
    }
    @Test fun automaticFallbackStartsOnlyWhenEnabled() {
        val transport = FakeTransport()
        val s = DictationSession(transport, scope, autoRecover = false,
            localSpeech = LocalSpeech { _, _, _ -> "hej" }, localAvailable = { true })
        s.start(SessionConfig(ServerConfig("host", "wss://host.example", "token"),
            silenceSeconds = 0.0, proofread = ProofreadMode.OFF, deviceFallbackAuto = true))
        s.onAudio(ByteArray(3200)); s.stop()
        transport.conns.single().listener.onFailure(UiText.Res(R.string.connection_closed))
        assertEquals("hej", awaitDone(s).result.text)
        assertFalse(s.canTranscribeOnDevice.value)
    }

    @Test fun failedPhoneTranscriptionKeepsTheAudioForTheServer() {
        val transport = FakeTransport()
        val s = DictationSession(transport, scope, autoRecover = false,
            localSpeech = LocalSpeech { _, _, _ -> error("no model") }, localAvailable = { true })
        s.start(SessionConfig(ServerConfig("host", "wss://host.example", "token"),
            silenceSeconds = 0.0, proofread = ProofreadMode.OFF))
        s.onAudio(ByteArray(3200)); s.stop()
        transport.conns.single().listener.onFailure(UiText.Res(R.string.connection_closed))
        s.transcribeOnDevice()
        repeat(200) { if ((s.state.value as? SessionState.Error)?.retryable != true) Thread.sleep(10) }
        assertTrue((s.state.value as SessionState.Error).retryable)
        assertEquals(3200L, s.bufferedBytes)
        s.retry()
        val retried = transport.conns.last()
        retried.listener.onOpen()
        assertEquals(3200, retried.audioBytes)
    }

    @Test fun audioIsDroppedWhenNothingCanUseIt() {
        fun server() = SessionConfig(ServerConfig("host", "wss://host.example", "token"), silenceSeconds = 0.0)
        val transport = FakeTransport()
        val s = DictationSession(transport, scope, autoRecover = false)
        s.start(server())
        s.onAudio(ByteArray(3200)); s.stop()
        transport.conns.last().listener.onFailure(UiText.Res(R.string.invalid_token_401_capital))
        assertEquals(0L, s.bufferedBytes)
        assertEquals(0, s.bufferedAudio().size)

        s.start(server())
        s.onAudio(ByteArray(3200))
        s.abort(UiText.Res(R.string.cannot_start_microphone))
        assertEquals(0L, s.bufferedBytes)

        s.start(server())
        s.onAudio(ByteArray(3200)); s.cancel()
        assertEquals(0L, s.bufferedBytes)

        val device = DictationSession(FakeTransport(), scope, localSpeech = LocalSpeech { _, _, _ -> "hej" })
        device.start(SessionConfig(null, silenceSeconds = 0.0, engineMode = "device", localProgressive = false))
        device.onAudio(ByteArray(3200))
        device.abort(UiText.Res(R.string.cannot_start_microphone), retryable = true)
        assertFalse((device.state.value as SessionState.Error).retryable)
        assertEquals(0L, device.bufferedBytes)
    }

    private fun tokenConfig() = SessionConfig(ServerConfig("host", "wss://host.example", "token"),
        silenceSeconds = 0.0, proofread = ProofreadMode.OFF)

    @Test fun invalidTokenKeepsTheAudioForThePhone() {
        val transport = FakeTransport()
        val s = DictationSession(transport, scope,
            localSpeech = LocalSpeech { pcm, _, _ -> assertEquals(3200, pcm.size); "hej" }, localAvailable = { true })
        s.start(tokenConfig())
        s.onAudio(ByteArray(3200))
        // Like an unreachable server: the recording goes on and the error comes on stop.
        transport.conns.single().listener.onFailure(UiText.Res(R.string.invalid_token_401_capital))
        assertEquals(SessionState.Recording, s.state.value)
        s.onAudio(ByteArray(3200)); s.stop()
        val error = s.state.value as SessionState.Error
        assertEquals(UiText.Res(R.string.invalid_token_401_capital), error.message)
        assertFalse(error.retryable)
        assertTrue(error.holdsAudio)
        assertTrue(s.canTranscribeOnDevice.value)
        assertEquals(6400L, s.bufferedBytes)
        s.transcribeOnDevice()
        val result = awaitDone(s).result
        assertEquals("hej", result.text)
        assertEquals(UiText.Res(R.string.device_fallback_token), result.notice)
        assertEquals(0L, s.bufferedBytes)
        assertEquals(1, transport.conns.size)
    }

    @Test fun dismissingOrStartingAgainAfterAnInvalidTokenDropsTheAudio() {
        val transport = FakeTransport()
        val s = DictationSession(transport, scope, localSpeech = LocalSpeech { _, _, _ -> "hej" }, localAvailable = { true })
        fun fail() {
            s.start(tokenConfig())
            s.onAudio(ByteArray(3200)); s.stop()
            transport.conns.last().listener.onFailure(UiText.Res(R.string.invalid_token_401_capital))
            assertEquals(3200L, s.bufferedBytes)
        }
        fail(); s.cancel(); assertEquals(0L, s.bufferedBytes)
        fail(); s.reset(); assertEquals(0L, s.bufferedBytes)
        fail(); s.start(tokenConfig()); assertEquals(0L, s.bufferedBytes)
    }

    @Test fun invalidTokenWithoutAPhoneModelEndsAtOnceAndDropsTheAudio() {
        val transport = FakeTransport()
        val s = DictationSession(transport, scope, localSpeech = LocalSpeech { _, _, _ -> "hej" })
        s.start(tokenConfig())
        s.onAudio(ByteArray(3200))
        transport.conns.single().listener.onFailure(UiText.Res(R.string.invalid_token_401_capital))
        val error = s.state.value as SessionState.Error
        assertFalse(error.retryable)
        assertFalse(error.holdsAudio)
        assertFalse(s.canTranscribeOnDevice.value)
        assertEquals(0L, s.bufferedBytes)
    }

    @Test fun failedPhoneTranscriptionAfterAnInvalidTokenKeepsTheAudio() {
        val transport = FakeTransport()
        var fail = true
        val s = DictationSession(transport, scope,
            localSpeech = LocalSpeech { _, _, _ -> if (fail) error("no model") else "hej" }, localAvailable = { true })
        s.start(tokenConfig())
        s.onAudio(ByteArray(3200)); s.stop()
        transport.conns.single().listener.onFailure(UiText.Res(R.string.invalid_token_401_capital))
        s.transcribeOnDevice()
        repeat(200) { if (!s.canTranscribeOnDevice.value) Thread.sleep(10) }
        val error = s.state.value as SessionState.Error
        assertFalse(error.retryable)
        assertTrue(error.holdsAudio)
        assertEquals(3200L, s.bufferedBytes)
        fail = false
        s.transcribeOnDevice()
        assertEquals("hej", awaitDone(s).result.text)
    }
}
