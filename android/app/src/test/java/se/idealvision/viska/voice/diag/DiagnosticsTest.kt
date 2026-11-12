package se.idealvision.viska.voice.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsTest {
    private val labels = DiagnosticsLabels("Viska Voice diagnostics", "Error", "No recording start information has been saved yet.", "Selected path", "none", "Attempt", "FAILED", "cause")
    private val device = DeviceInfo(36, "google/husky/husky:16/BP4A.1:user/release-keys", 35, "0.5.1")

    private fun deepThrow(n: Int) { if (n == 0) throw SecurityException("Starting FGS with type microphone") else deepThrow(n - 1) }

    private fun entry(t: Long = 1_700_000_000_000): DiagnosticsEntry {
        val ex = try { deepThrow(30); error("unreachable") } catch (e: SecurityException) { e }
        return DiagnosticsEntry(t, device, listOf(AttemptRecord.failure("a", ex), AttemptRecord.success("b")), "b")
    }

    @Test fun keepsClassMessageAndFifteenStackLines() {
        val a = entry().attempts[0]
        assertEquals("java.lang.SecurityException", a.exceptionClass)
        assertEquals("Starting FGS with type microphone", a.message)
        assertEquals(15, a.stack.size)
    }

    @Test fun reportHasDeviceFactsAndEveryAttempt() {
        val text = DiagnosticsFormatter.format(listOf(entry()), device, labels, "Kunde inte starta")
        assertTrue("SDK_INT: 36" in text)
        assertTrue("targetSdk: 35" in text)
        assertTrue(device.fingerprint in text)
        assertTrue("Attempt a: FAILED" in text)
        assertTrue("java.lang.SecurityException: Starting FGS with type microphone" in text)
        assertTrue("Attempt b: OK" in text)
        assertTrue("Error: Kunde inte starta" in text)
    }

    @Test fun containsNoTokenOrTranscriptFields() {
        // The types cannot carry a token: no field of the diagnostics model is named after one.
        listOf(DeviceInfo::class.java, AttemptRecord::class.java, DiagnosticsEntry::class.java).forEach { c ->
            c.declaredFields.forEach { f ->
                assertFalse("${c.simpleName}.${f.name}", f.name.contains("token", true) || f.name.contains("transcript", true) || f.name.contains("text", true))
            }
        }
        val text = DiagnosticsFormatter.format(listOf(entry()), device, labels) + DiagnosticsFormatter.encode(listOf(entry()))
        assertFalse(text.contains("token", ignoreCase = true))
        assertFalse(text.contains("wss://"))
    }

    @Test fun encodeDecodeRoundTrips() {
        val list = listOf(entry(1), entry(2))
        assertEquals(list, DiagnosticsFormatter.decode(DiagnosticsFormatter.encode(list)))
        assertEquals(emptyList<DiagnosticsEntry>(), DiagnosticsFormatter.decode("garbage"))
    }

    @Test fun logKeepsLastThreeInMemoryAndPrefs() {
        var stored: String? = null
        val log = DiagnosticsLog(load = { stored }, save = { stored = it })
        (1L..5L).forEach { log.record(entry(it)) }
        assertEquals(listOf(3L, 4L, 5L), log.entries().map { it.timeMillis })
        // A fresh instance (process restart) reads the same three back from prefs.
        assertEquals(listOf(3L, 4L, 5L), DiagnosticsLog({ stored }, { stored = it }).entries().map { it.timeMillis })
    }
}
