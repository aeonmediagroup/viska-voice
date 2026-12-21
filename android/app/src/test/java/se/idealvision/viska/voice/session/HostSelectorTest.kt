package se.idealvision.viska.voice.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import se.idealvision.viska.voice.diag.DeviceInfo
import se.idealvision.viska.voice.diag.DiagnosticsEntry
import se.idealvision.viska.voice.diag.DiagnosticsSink

class HostSelectorTest {
    private class FakeHost(override val path: HostPath, private val failure: Throwable? = null, private val async: Boolean = false) : DictationHost {
        var started = 0
        var runs = 0 // dictation actually running in this host
        var pendingDone: ((Throwable?) -> Unit)? = null
        override fun start(lang: String, done: (Throwable?) -> Unit) {
            started++
            if (async) { pendingDone = done; return }
            if (failure != null) throw failure
            done(null); runs++
        }
    }

    private class Sink : DiagnosticsSink {
        val entries = ArrayList<DiagnosticsEntry>()
        override fun record(entry: DiagnosticsEntry) { entries += entry }
    }

    private val device = DeviceInfo(36, "google/fake/build", 35, "0.5.1")
    private val sink = Sink()
    private val memory = HostMemory()
    private var allFailed: Throwable? = null

    private fun selector(vararg hosts: FakeHost) = HostSelector(hosts.toList(), memory, device, sink) { 1000L }
    private fun HostSelector.go() = start("sv") { allFailed = it }

    @Test fun firstHostWorks() {
        val a = FakeHost(HostPath.SERVICE_FGS); val b = FakeHost(HostPath.IME_FGS); val c = FakeHost(HostPath.IME_DIRECT)
        selector(a, b, c).go()
        assertEquals(1, a.runs); assertEquals(0, b.started); assertEquals(0, c.started)
        assertEquals(HostPath.SERVICE_FGS, memory.remembered)
        assertEquals("a", sink.entries.single().chosen)
    }

    @Test fun aThrowsThenBIsAttempted() {
        val a = FakeHost(HostPath.SERVICE_FGS, SecurityException("mic not allowed"))
        val b = FakeHost(HostPath.IME_FGS); val c = FakeHost(HostPath.IME_DIRECT)
        selector(a, b, c).go()
        assertEquals(1, b.runs); assertEquals(0, c.started)
        assertEquals(HostPath.IME_FGS, memory.remembered)
        val e = sink.entries.single()
        assertEquals(listOf("a", "b"), e.attempts.map { it.path })
        assertEquals(listOf(false, true), e.attempts.map { it.ok })
        assertEquals("java.lang.SecurityException", e.attempts[0].exceptionClass)
        assertEquals("mic not allowed", e.attempts[0].message)
        assertTrue(e.attempts[0].stack.size in 1..15)
        assertEquals("b", e.chosen)
    }

    @Test fun bThrowsThenFallbackRunsAndDictationProceeds() {
        val a = FakeHost(HostPath.SERVICE_FGS, SecurityException("a"))
        val b = FakeHost(HostPath.IME_FGS, IllegalStateException("b"))
        val c = FakeHost(HostPath.IME_DIRECT)
        selector(a, b, c).go()
        assertEquals(1, c.runs)
        assertNull(allFailed)
        assertNull(memory.remembered)
        assertEquals(HostPath.IME_DIRECT, memory.active.value)
        assertEquals(listOf("a", "b", "c"), sink.entries.single().attempts.map { it.path })
        assertEquals("c", sink.entries.single().chosen)
    }

    @Test fun asyncFailureOfServiceHostMovesOn() {
        val a = FakeHost(HostPath.SERVICE_FGS, async = true)
        val b = FakeHost(HostPath.IME_FGS)
        selector(a, b).go()
        assertEquals(0, b.started) // still waiting for the service to report
        a.pendingDone!!(ForegroundNotAllowed())
        assertEquals(1, b.runs)
        a.pendingDone!!(null) // a second report is ignored
        assertEquals(HostPath.IME_FGS, memory.remembered)
    }

    private class ForegroundNotAllowed : RuntimeException("startForeground not allowed")

    @Test fun rememberedResultSkipsFailedHostsNextTime() {
        val a = FakeHost(HostPath.SERVICE_FGS, SecurityException("a"))
        val b = FakeHost(HostPath.IME_FGS)
        val c = FakeHost(HostPath.IME_DIRECT)
        val sel = selector(a, b, c)
        sel.go(); sel.go()
        assertEquals(1, a.started); assertEquals(2, b.runs); assertEquals(0, c.runs)
        assertEquals(1, sink.entries.size) // the second, uneventful start is not logged again
    }

    @Test fun recordingWithoutAServiceIsNeverSettledFor() {
        val a = FakeHost(HostPath.SERVICE_FGS, SecurityException("a"))
        val b = FakeHost(HostPath.IME_FGS, SecurityException("b"))
        val c = FakeHost(HostPath.IME_DIRECT)
        val sel = selector(a, b, c)
        sel.go(); sel.go()
        assertEquals(2, a.started); assertEquals(2, b.started); assertEquals(2, c.runs)
        assertNull(memory.remembered)
    }

    @Test fun rememberedHostThatFailsLaterFallsThrough() {
        memory.remembered = HostPath.IME_FGS
        val a = FakeHost(HostPath.SERVICE_FGS); val b = FakeHost(HostPath.IME_FGS, SecurityException("b")); val c = FakeHost(HostPath.IME_DIRECT)
        selector(a, b, c).go()
        assertEquals(0, a.started); assertEquals(1, c.runs)
    }

    @Test fun everythingFailingReportsLastError() {
        val a = FakeHost(HostPath.SERVICE_FGS, SecurityException("a"))
        val c = FakeHost(HostPath.IME_DIRECT, IllegalStateException("c"))
        selector(a, c).go()
        assertEquals("c", allFailed?.message)
        assertNull(sink.entries.single().chosen)
        assertNull(memory.remembered)
    }

    @Test fun aRefusedMicrophoneIsAskedForAgainUntilTheWindowIsVisible() {
        var calls = 0
        val inner = object : DictationHost {
            override val path = HostPath.SERVICE_FGS
            override fun start(lang: String, done: (Throwable?) -> Unit) {
                calls++
                if (calls == 2) throw SecurityException("too early")
                done(if (calls < 4) SecurityException("too early") else null)
            }
        }
        val waits = ArrayList<Long>()
        val results = ArrayList<Throwable?>()
        RetryingHost(inner, { ms, run -> waits += ms; run() }).start("sv") { results += it }
        assertEquals(4, calls)
        assertEquals(listOf(150L, 150L, 150L), waits)
        assertEquals(listOf<Throwable?>(null), results)
    }

    @Test fun retryingGivesUpAndNeverRepeatsOtherFailures() {
        val later: (Long, () -> Unit) -> Unit = { _, run -> run() }
        val refused = FakeHost(HostPath.SERVICE_FGS, SecurityException("no"))
        val results = ArrayList<Throwable?>()
        RetryingHost(refused, later, attempts = 3).start("sv") { results += it }
        assertEquals(3, refused.started)
        assertEquals("no", results.single()?.message)
        val broken = FakeHost(HostPath.SERVICE_FGS, IllegalStateException("broken"))
        RetryingHost(broken, later).start("sv") { results += it }
        assertEquals(1, broken.started)
        assertEquals("broken", results.last()?.message)
    }
}
