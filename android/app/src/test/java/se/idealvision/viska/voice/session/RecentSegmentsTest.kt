package se.idealvision.viska.voice.session

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import se.idealvision.viska.voice.settings.SealedBox

class RecentSegmentsTest {
    private class MemoryStore : BlobStore {
        var bytes: ByteArray? = null
        var broken = false
        override fun read(): ByteArray? { if (broken) error("disk"); return bytes }
        override fun write(bytes: ByteArray) { if (broken) error("disk"); this.bytes = bytes }
        override fun clear() { bytes = null }
    }

    /** Stand-in for the Keystore: reversible and not plain text. */
    private class FakeBox : SealedBox {
        var failOpen = false
        override fun seal(plain: ByteArray) = byteArrayOf(42) + plain.map { (it.toInt() xor 0x5a).toByte() }
        override fun open(blob: ByteArray): ByteArray {
            if (failOpen) error("key gone")
            require(blob.isNotEmpty() && blob[0] == 42.toByte())
            return blob.copyOfRange(1, blob.size).map { (it.toInt() xor 0x5a).toByte() }.toByteArray()
        }
    }

    private val store = MemoryStore()
    private val box = FakeBox()
    private var enabled = true
    private var persist = true
    private var limit = 5
    private var now = 1000L
    private fun make() = RecentSegments(store, box, { enabled }, { limit }, { now++ }, persist = { persist })

    @Test fun newestFirstWithSourceAndTime() {
        val r = make()
        r.record("första", "A"); r.record("andra", "phone")
        assertEquals(listOf("andra", "första"), r.items().map { it.text })
        assertEquals(RecentSegment("andra", "phone", 1001L), r.items()[0])
        assertEquals(r.items(), r.segments.value)
    }

    @Test fun equalTextsAreKeptAndBlankTextIsIgnored() {
        val r = make()
        r.record("ja", "A"); r.record("ja", "A"); r.record("   ", "A"); r.record("", "A")
        assertEquals(2, r.items().size)
    }

    @Test fun limitKeepsTheNewestAndLoweringItTrimsAtOnce() {
        val r = make()
        repeat(8) { r.record("s$it", "A") }
        assertEquals(listOf("s7", "s6", "s5", "s4", "s3"), r.items().map { it.text })
        limit = 2
        r.applySettings()
        assertEquals(listOf("s7", "s6"), r.items().map { it.text })
        r.record("s8", "A")
        assertEquals(listOf("s8", "s7"), r.items().map { it.text })
    }

    @Test fun limitIsClampedToOneThroughFifty() {
        val r = make()
        limit = 0
        repeat(3) { r.record("x$it", "A") }
        assertEquals(1, r.items().size)
        limit = 500
        repeat(80) { r.record("y$it", "A") }
        assertEquals(50, r.items().size)
    }

    @Test fun turningItOffClearsEverythingAndStopsRecording() {
        val r = make()
        r.record("hemligt", "A")
        assertNotNull(store.bytes)
        enabled = false
        r.applySettings()
        assertTrue(r.items().isEmpty())
        assertNull(store.bytes)
        r.record("mer", "A")
        assertTrue(r.items().isEmpty())
        assertNull(store.bytes)
        enabled = true
        r.record("igen", "A")
        assertEquals(listOf("igen"), r.items().map { it.text })
    }

    @Test fun removeAndClear() {
        val r = make()
        r.record("a", "A"); r.record("b", "A"); r.record("c", "A")
        r.remove(1)
        assertEquals(listOf("c", "a"), r.items().map { it.text })
        r.remove(9); r.remove(-1)
        assertEquals(2, r.items().size)
        r.clear()
        assertTrue(r.items().isEmpty())
        assertNull(store.bytes)
    }

    @Test fun surviveANewInstanceAndAreStoredEncrypted() {
        make().apply { record("hej världen", "Hem"); record("två", "phone") }
        val raw = store.bytes!!
        assertFalse(String(raw, Charsets.ISO_8859_1).contains("hej"))
        val again = make()
        assertEquals(listOf("två", "hej världen"), again.items().map { it.text })
        assertEquals("Hem", again.items()[1].source)
        again.remove(0)
        assertEquals(listOf("hej världen"), make().items().map { it.text })
    }

    @Test fun anInstanceStartedWhileOffStartsEmptyAndTrimsALoweredLimit() {
        make().apply { repeat(5) { record("s$it", "A") } }
        limit = 3
        assertEquals(listOf("s4", "s3", "s2"), make().items().map { it.text })
        enabled = false
        assertTrue(make().items().isEmpty())
    }

    @Test fun failedDecryptionGivesAnEmptyListAndRecordingWorksAgain() {
        make().record("gammal", "A")
        box.failOpen = true
        val r = make()
        assertTrue(r.items().isEmpty())
        box.failOpen = false
        r.record("ny", "A")
        assertEquals(listOf("ny"), make().items().map { it.text })
    }

    @Test fun garbageOrBrokenStorageGivesAnEmptyList() {
        store.bytes = byteArrayOf(1, 2, 3, 4)
        assertTrue(make().items().isEmpty())
        store.bytes = box.seal("not json".toByteArray())
        assertTrue(make().items().isEmpty())
        store.broken = true
        val r = make()
        assertTrue(r.items().isEmpty())
        r.record("fortfarande i minnet", "A") // writing fails silently, the list still works
        assertEquals(1, r.items().size)
    }

    @Test fun persistTasksCanRunOutsideTheCallerThread() {
        val tasks = ArrayList<Runnable>()
        val r = RecentSegments(store, box, { true }, { 5 }, { 1L }, { tasks.add(it) }, { true })
        r.record("a", "A")
        assertNull(store.bytes)
        tasks.forEach { it.run() }
        assertNotNull(store.bytes)
        assertArrayEquals(store.bytes, box.seal(RecentSegments.encode(r.items())))
    }

    @Test fun leftoverFileIsDeletedAtStartWhenTheFeatureIsOff() {
        make().record("gammal", "A")
        assertNotNull(store.bytes)
        enabled = false
        make()
        assertNull(store.bytes)
    }

    @Test fun withoutKeepAfterRestartTheListLivesInMemoryOnly() {
        persist = false
        val r = make()
        r.record("ett", "A"); r.record("två", "A"); r.remove(0); r.applySettings()
        assertEquals(listOf("ett"), r.items().map { it.text })
        assertNull(store.bytes)
        assertTrue(make().items().isEmpty())
    }

    @Test fun fileFromAnEarlierVersionIsDeletedUnlessKeptAfterRestart() {
        make().record("gammal", "A")
        persist = false
        assertTrue(make().items().isEmpty())
        assertNull(store.bytes)
    }

    @Test fun keepAfterRestartWritesAndDeletesTheFileAtOnce() {
        persist = false
        val r = make()
        r.record("a", "A")
        persist = true
        r.applySettings()
        assertEquals(listOf("a"), make().items().map { it.text })
        persist = false
        r.applySettings()
        assertNull(store.bytes)
        assertEquals(listOf("a"), r.items().map { it.text })
    }
}
