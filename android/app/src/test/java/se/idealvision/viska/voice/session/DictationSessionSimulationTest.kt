package se.idealvision.viska.voice.session

import se.idealvision.viska.voice.R
import se.idealvision.viska.voice.ui.UiText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import se.idealvision.viska.voice.net.Connection
import se.idealvision.viska.voice.net.ServerConfig
import se.idealvision.viska.voice.net.Transport
import se.idealvision.viska.voice.net.TransportListener
import java.util.Random
import java.util.concurrent.CountDownLatch

/** Randomized connection, producer and back-pressure interleavings; reproducible with SEED. */
class DictationSessionSimulationTest {
    private class FakeTransport : Transport {
        class Conn(val listener: TransportListener) : Connection {
            private val audio = ArrayList<ByteArray>()
            private val texts = ArrayList<String>()
            @Volatile var queued = 0L
            @Synchronized override fun sendText(text: String): Boolean { texts.add(text); return true }
            @Synchronized override fun sendBinary(data: ByteArray): Boolean {
                audio.add(data.copyOf()); return true
            }
            override fun queuedBytes(): Long = queued
            override fun close() = Unit
            override fun abort() = Unit
            @Synchronized fun audioSnapshot(): ByteArray = audio.fold(ByteArray(0)) { out, b -> out + b }
            @Synchronized fun textSnapshot(): List<String> = texts.toList()
        }
        private val connections = ArrayList<Conn>()
        @Synchronized override fun open(url: String, token: String, pin: String, listener: TransportListener): Connection =
            Conn(listener).also { connections.add(it) }
        @Synchronized fun snapshot(): List<Conn> = connections.toList()
    }

    @Test fun randomizedReconnectsRetriesBackPressureAndTwoProducersNeverDuplicateOnOneConnection() = randomized(emptyList())

    @Test fun randomizedWithAServerChainKeepsEveryConnectionAPrefixOfTheSameAudio() =
        randomized(listOf(ServerConfig("b", "wss://b.example", "tb"), ServerConfig("c", "wss://c.example", "tc")))

    private fun randomized(fallbacks: List<ServerConfig>) {
        val rng = Random(SEED)
        repeat(120) { iteration ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val transport = FakeTransport()
                val session = DictationSession(
                    transport, scope, connectTimeoutMs = 60_000, resultTimeoutMs = 60_000,
                    maxQueuedBytes = 3_200, autoRecover = true, autoRetryDelayMs = 0,
                )
                session.start(SessionConfig(ServerConfig("test", "wss://example.test", "token"),
                    silenceSeconds = 0.0, maxAudioSeconds = 4.0, fallbackServers = fallbacks))
                var nextFrame = 0
                var accepted = ByteArray(0)
                fun frame(): ByteArray = ByteArray(3_200).also { b ->
                    val id = nextFrame++
                    b[0] = id.toByte()
                    b[1] = (id shr 8).toByte()
                    b[2] = (id shr 16).toByte()
                    b[3] = (id shr 24).toByte()
                    b.fill((id xor 0x5a).toByte(), 4)
                }
                fun check(step: Int) {
                    val expected = if (session.bufferedBytes == 0L) accepted else session.bufferedAudio()
                    if (session.bufferedBytes != 0L) accepted = expected
                    for ((index, c) in transport.snapshot().withIndex()) {
                        val actual = c.audioSnapshot()
                        assertTrue("iteration=$iteration step=$step connection=$index length=${actual.size} buffer=${expected.size}",
                            actual.size <= expected.size)
                        assertArrayEquals("iteration=$iteration step=$step connection=$index: audio must be a prefix, without duplicates",
                            expected.copyOf(actual.size), actual)
                        val texts = c.textSnapshot()
                        assertTrue("iteration=$iteration step=$step connection=$index: duplicate end",
                            texts.count { it.contains("\"type\":\"end\"") } <= 1)
                        if (texts.any { it.contains("\"type\":\"end\"") }) {
                            assertArrayEquals("iteration=$iteration step=$step connection=$index: end before all audio was enqueued",
                                expected, actual)
                        }
                    }
                }
                repeat(110) { step ->
                    val connections = transport.snapshot()
                    when (rng.nextInt(12)) {
                        0, 1, 2 -> session.onAudio(frame())
                        3 -> if (session.state.value == SessionState.Recording) {
                            // Simulates two producers calling into the same session simultaneously.
                            val gate = CountDownLatch(1)
                            val a = frame(); val b = frame()
                            val t1 = Thread { gate.await(); session.onAudio(a) }
                            val t2 = Thread { gate.await(); session.onAudio(b) }
                            t1.start(); t2.start(); gate.countDown(); t1.join(); t2.join()
                        }
                        4 -> connections.lastOrNull()?.listener?.onOpen()
                        5 -> connections.lastOrNull()?.listener?.onFailure(UiText.Res(R.string.external_error, listOf(UiText.Raw("offline"))))
                        6 -> connections.lastOrNull()?.listener?.onClosed()
                        7 -> session.stop()
                        8 -> session.retry()
                        9 -> connections.lastOrNull()?.queued = 20_000
                        10 -> connections.lastOrNull()?.queued = 0
                        11 -> if (connections.size > 1) connections.first().listener.onOpen() // stale callback
                    }
                    check(step)
                }
                transport.snapshot().forEach { it.queued = 0 }
                // Give an already scheduled retry/back-pressure poll time to run.
                Thread.sleep(120)
                transport.snapshot().lastOrNull()?.listener?.onOpen()
                check(110)
                session.stop()
                Thread.sleep(120)
                check(111)
                assertTrue("iteration=$iteration: session exceeded configured four seconds",
                    accepted.size <= 4 * 32_000)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test fun serverWithShorterConfiguredLimitRejectsTwoMinutesDespiteTenMinuteClientSetting() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val transport = FakeTransport()
            val session = DictationSession(transport, scope, connectTimeoutMs = 60_000)
            session.start(SessionConfig(ServerConfig("test", "wss://example.test", "token"),
                silenceSeconds = 0.0, maxAudioSeconds = 600.0))
            val conn = transport.snapshot().single()
            conn.listener.onOpen()
            repeat(1_210) { session.onAudio(ByteArray(3_200)) } // 121 s > a server configured for 120 s
            assertEquals(SessionState.Recording, session.state.value)
            assertEquals(121L * 32_000, session.bufferedBytes)
            assertEquals(session.bufferedBytes.toInt(), conn.audioSnapshot().size)
            // This is the response the real server emits when max_audio_seconds=120.
            conn.listener.onText("""{"type":"error","code":"too_long","message":"audio exceeds limit"}""")
            assertEquals(UiText.Res(R.string.host_audio_too_long),
                (session.state.value as SessionState.Error).message)
            assertEquals(121L * 32_000, session.bufferedBytes) // older host: retain for manual retry
        } finally {
            scope.cancel()
        }
    }

    companion object { private const val SEED = 0x0700_2026L }
}
