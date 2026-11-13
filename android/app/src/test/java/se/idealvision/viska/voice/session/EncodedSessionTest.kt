package se.idealvision.viska.voice.session

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import se.idealvision.viska.voice.audio.AudioEncoder
import se.idealvision.viska.voice.net.ServerConfig
import se.idealvision.viska.voice.net.ProofreadMode

class EncodedSessionTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val transport = FakeTransport()
    private var released = 0
    private var encoded = 0
    private fun session() = DictationSession(transport, scope, autoRecover = false, encoderFactory = {
        object : AudioEncoder {
            override val codec = "opus"
            override fun encode(pcm: ByteArray): ByteArray { encoded += pcm.size; return byteArrayOf(1) }
            override fun finish() = byteArrayOf(2)
            override fun release() { released++ }
        }
    })
    private val config = SessionConfig(ServerConfig("Host", "wss://host.example", "token"),
        proofread = ProofreadMode.OFF, silenceSeconds = 0.0, features = setOf("opus"))
    @After fun close() = scope.cancel()

    @Test fun sendsEncodedDataBeforeEndAndResendsAllWithoutChangingPcmDuration() {
        val s = session()
        s.start(config)
        val first = transport.conns.single()
        first.listener.onOpen()
        s.onAudio(ByteArray(3200))
        assertEquals(100L, s.audioMs.value)
        assertEquals(3200L, s.bufferedBytes)
        assertEquals(3200, encoded)
        s.stop()
        assertEquals(1, released)
        assertEquals("opus", s.lastCodec)
        assertTrue(first.texts.first().contains("\"codec\":\"opus\""))
        assertEquals(listOf(1, 2), first.binaries.map { it[0].toInt() })
        assertTrue(first.texts.last().contains("\"end\""))
        first.listener.onFailure(se.idealvision.viska.voice.ui.UiText.Res(se.idealvision.viska.voice.R.string.connection_closed))
        s.retry()
        val second = transport.conns.last(); second.listener.onOpen()
        assertEquals(listOf(1, 2), second.binaries.map { it[0].toInt() })
        assertEquals(first.texts.first(), second.texts.first())
        assertEquals(3200L, s.bufferedBytes)
    }
}
