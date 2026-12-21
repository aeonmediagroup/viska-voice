package se.idealvision.viska.voice.local

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.security.MessageDigest

class LocalFoundationTest {
    @get:Rule val temp = TemporaryFolder()
    private fun catalog(bytes: ByteArray, sha: String, id: String = "sample"): ModelCatalog = ModelCatalog.parse(
        """{"version":1,"models":[{"id":"$id","name":"Test","languages":["sv","en"],"filename":"test.bin","url":"https://huggingface.co/example/model/resolve/0123456789012345678901234567890123456789/test.bin","sha256":"$sha","size_bytes":${bytes.size},"license":"MIT","kind":"whisper"}]}""".byteInputStream())
    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private fun client(server: MockWebServer) = OkHttpClient.Builder().addInterceptor { chain ->
        chain.proceed(chain.request().newBuilder().url(server.url("/model")).build())
    }.build()

    @Test fun parseCatalog() {
        val model = catalog("test".toByteArray(), hash("test".toByteArray())).get("sample")
        assertEquals(listOf("sv", "en"), model.languages)
        assertEquals("MIT", model.license)
        assertEquals(4L, model.sizeBytes)
        val actual = ModelCatalog.parse(java.io.File("src/main/assets/local_models.json").inputStream())
        assertEquals(listOf("sv"), actual.get("kb-whisper-small-ggml-q5").languages)
        assertEquals(listOf("sv", "en", "it", "es", "ru", "de", "zh", "ja"), actual.get("whisper-small-ggml-q5").languages)
    }
    @Test fun shaFailureNeverInstalls() = runBlocking {
        val bytes = "wrong".toByteArray()
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("wrong"))
            val store = ModelStore(temp.root, catalog(bytes, hash("right".toByteArray())), client(server))
            try { store.download("sample"); fail("Expected checksum failure") } catch (_: java.io.IOException) { }
            assertNull(store.pathFor("sample"))
            assertTrue(store.installed().isEmpty())
            assertFalse(temp.root.resolve("test.bin.part").exists())
        }
    }
    @Test fun resumeChecksRangeAndHash() = runBlocking {
        val bytes = "resumable data".toByteArray()
        temp.root.resolve("test.bin.part").writeBytes(bytes.copyOfRange(0, 5))
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(206).addHeader("Content-Range", "bytes 5-${bytes.lastIndex}/${bytes.size}").setBody(String(bytes.copyOfRange(5, bytes.size))))
            val store = ModelStore(temp.root, catalog(bytes, hash(bytes)), client(server))
            assertArrayEquals(bytes, store.download("sample").readBytes())
            assertEquals("bytes=5-", server.takeRequest().getHeader("Range"))
            assertEquals(1, store.installed().size)
        }
    }
    @Test fun serverIgnoringRangeRestarts() = runBlocking {
        val bytes = "entire file".toByteArray()
        temp.root.resolve("test.bin.part").writeBytes(bytes.copyOfRange(0, 3))
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(200).setBody(String(bytes)))
            val store = ModelStore(temp.root, catalog(bytes, hash(bytes)), client(server))
            assertArrayEquals(bytes, store.download("sample").readBytes())
        }
    }
    private val patterns = "src/main/assets/hallucinations.json"
    private fun filter() = TextCleanup.parse(java.io.File(patterns).inputStream())
    private fun s(text: String) = LocalSegment(text, 0, 100)
    @Test fun desktopCases() {
        val f = filter()
        for (text in listOf("Tack för att du tittade!", "Textning: Stina Hedin", "Svensktextning.nu", "Thanks for watching.", "Subtitles by the Amara.org community", "Uppdrag granskning.", "www.sdimedia.se", "<|nospeech|> Applåder")) assertTrue(text, f.isEdgeHallucination(text))
        for (text in listOf("Tack för att du tittade på mitt förslag, jag återkommer.", "Jag gillar textning på film.", "Thanks.", "")) assertFalse(text, f.isEdgeHallucination(text))
        assertEquals(listOf("Hej, vi ses i morgon.", "Tack för att du tittade.", "Sedan fortsätter vi."), f.dropEdgeHallucinations(listOf(s("Textning: Stina Hedin"), s("Hej, vi ses i morgon."), s("Tack för att du tittade."), s("Sedan fortsätter vi."), s("Tack för att ni tittade!"))).map { it.text })
        assertEquals(listOf("Svensktextning.nu Hej Anna.", "Vi ses vid lunch."), f.dropEdgeHallucinations(listOf(s("Svensktextning.nu Hej Anna."), s("Vi ses vid lunch. Uppdrag granskning."))).map { it.text })
        assertEquals("Kom ihåg mjölken.", f.clean(listOf(s("<|nospeech|>"),s("Kom ihåg mjölken."),s("www.sdimedia.se"),s("<|nospeech|>"))).text)
        val genuine = listOf(s("Jag såg Uppdrag granskning i går."), s("Tack så mycket. Läs mer på svt.se om du vill."))
        assertEquals(genuine, f.dropEdgeHallucinations(genuine))
        assertTrue(f.dropEdgeHallucinations(listOf(s("Thanks for watching!"))).isEmpty())
        assertEquals("Hej världen", f.stripNonSpeech("[MUSIC] Hej (skratt) världen ♪ <|nospeech|>"))
    }
    @Test fun dictatedParenthesesStay() {
        val f = filter()
        val dictated = "Skicka bilagan (den från i går) till Anna [utkast]."
        assertEquals(dictated, f.clean(listOf(s(dictated))).text)
        for (note in listOf("music", "Musik", "applause", "APPLÅDER", "laughter", "skratt", "silence",
            "tystnad", "noise", "brus", "BLANK_AUDIO", "inaudible", "Ohörbart")) {
            assertEquals(note, "Hej då", f.stripNonSpeech("Hej ($note) då [$note]"))
        }
        assertEquals("Hej. Vi ses.", f.clean(listOf(s("Hej."), s(" (dörren stängs). "), s("[typing]"), s("Vi ses."))).text)
        assertEquals("(se bilaga)", f.clean(listOf(s("(se"), s("bilaga)"))).text)
        assertEquals("(a) eller (b)", f.stripNonSpeech("(a) eller (b)"))
    }
    @Test fun trimKeepsInternalPausesAndMargin() {
        val samples = FloatArray(16000 * 5)
        val clipped = SpeechTrimmer.trim(samples) { floatArrayOf(1f,1.5f, 3f,3.5f) }!!
        assertEquals(700L, clipped.offsetMs)
        assertEquals(49600, clipped.pcm.size)
        assertNull(SpeechTrimmer.trim(samples) { floatArrayOf() })
    }
}
