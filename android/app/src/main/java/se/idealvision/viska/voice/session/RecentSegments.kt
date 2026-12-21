package se.idealvision.viska.voice.session

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import se.idealvision.viska.voice.settings.KeystoreAesGcm
import se.idealvision.viska.voice.settings.SealedBox
import se.idealvision.viska.voice.settings.ViskaPrefs
import java.io.File
import java.util.concurrent.Executors

/** One finished dictation. [source] is the server's name (or host), or "phone" for on-device transcription. */
data class RecentSegment(val text: String, val source: String, val timeMillis: Long)

/** Where the encrypted blob lives. */
interface BlobStore {
    fun read(): ByteArray?
    fun write(bytes: ByteArray)
    fun clear()
}

/** The blob in a file under noBackupFilesDir (never backed up or transferred). Written atomically. */
class FileBlobStore(private val file: File) : BlobStore {
    override fun read(): ByteArray? = try { if (file.isFile) file.readBytes() else null } catch (_: Exception) { null }
    override fun write(bytes: ByteArray) {
        try {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        } catch (_: Exception) { /* storage failure: the in-memory list still works */ }
    }
    override fun clear() { try { file.delete(); File(file.path + ".tmp").delete() } catch (_: Exception) {} }
}

/**
 * The latest finished dictations, newest first. They are held in memory only, unless [persist] says
 * to also keep them encrypted in the app's private storage so they survive the process being killed.
 * Never logged, never sent anywhere. Decryption problems give an empty list, not an error.
 *
 * The shared instance lives in [DictationRuntime]; use [segments] to observe it. [enabled] and [limit]
 * are read from the settings at every call, and [applySettings] makes a change take effect at once
 * (clears everything when off, trims when the limit was lowered). With [create] that happens by itself
 * when the preferences change.
 */
class RecentSegments(
    private val store: BlobStore,
    private val box: SealedBox,
    private val enabled: () -> Boolean = { true },
    private val limit: () -> Int = { DEFAULT_LIMIT },
    private val clock: () -> Long = System::currentTimeMillis,
    /** Runs a persist task; Android uses a single background thread, tests run it inline. */
    private val runPersist: (Runnable) -> Unit = { it.run() },
    /** Keep the list on disk so it survives a restart. Off: memory only. */
    private val persist: () -> Boolean = { false },
) {
    private val lock = Any()
    private var loaded = false
    private val flow = MutableStateFlow<List<RecentSegment>>(emptyList())

    init {
        // Nothing may stay on disk unless the user asked for it (earlier versions always saved).
        if (!onDisk()) runPersist(Runnable { store.clear() })
    }

    /** Newest first. Collect this from the UI. */
    val segments: StateFlow<List<RecentSegment>> get() { ensureLoaded(); return flow }

    fun items(): List<RecentSegment> = segments.value

    /** Adds a result at the top. Empty text and the disabled mode are ignored; equal texts are kept. */
    fun record(text: String, source: String) = synchronized(lock) {
        val clean = text.trim()
        if (clean.isEmpty() || !enabled()) return@synchronized
        ensureLoaded()
        update((listOf(RecentSegment(clean, source, clock())) + flow.value).take(effectiveLimit()))
    }

    fun remove(index: Int) = synchronized(lock) {
        ensureLoaded()
        val list = flow.value
        if (index !in list.indices) return@synchronized
        update(list.filterIndexed { i, _ -> i != index })
    }

    fun clear() = synchronized(lock) {
        loaded = true
        flow.value = emptyList()
        runPersist(Runnable { store.clear() })
    }

    /**
     * Call after the settings changed: off clears everything, a lower limit trims at once, and "keep after
     * restart" writes or deletes the file.
     */
    fun applySettings() = synchronized(lock) {
        if (!enabled()) { clear(); return@synchronized }
        ensureLoaded()
        update(flow.value.take(effectiveLimit()))
    }

    private fun effectiveLimit() = limit().coerceIn(MIN_LIMIT, MAX_LIMIT)

    private fun onDisk() = enabled() && persist()

    private fun update(list: List<RecentSegment>) {
        flow.value = list
        if (!onDisk()) {
            runPersist(Runnable { store.clear() })
            return
        }
        val bytes = encode(list)
        runPersist(Runnable {
            try { store.write(box.seal(bytes)) } catch (_: Exception) { /* encryption unavailable: keep memory only */ }
        })
    }

    private fun ensureLoaded() = synchronized(lock) {
        if (loaded) return@synchronized
        loaded = true
        flow.value = if (!onDisk()) emptyList() else try {
            store.read()?.let { decode(box.open(it)).take(effectiveLimit()) } ?: emptyList()
        } catch (_: Exception) { emptyList() }
    }

    companion object {
        const val DEFAULT_LIMIT = 5
        const val MIN_LIMIT = 1
        const val MAX_LIMIT = 50
        /** The [RecentSegment.source] of text transcribed on the phone itself. */
        const val SOURCE_PHONE = "phone"

        internal fun encode(list: List<RecentSegment>): ByteArray = buildJsonArray {
            list.forEach { add(buildJsonObject { put("t", it.text); put("s", it.source); put("m", it.timeMillis) }) }
        }.toString().toByteArray(Charsets.UTF_8)

        internal fun decode(bytes: ByteArray): List<RecentSegment> =
            (Json.parseToJsonElement(String(bytes, Charsets.UTF_8)) as JsonArray).mapNotNull {
                val o = it as? JsonObject ?: return@mapNotNull null
                val text = (o["t"] as? JsonPrimitive)?.contentOrNull?.takeIf { t -> t.isNotBlank() } ?: return@mapNotNull null
                RecentSegment(text, (o["s"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                    (o["m"] as? JsonPrimitive)?.longOrNull ?: 0L)
            }

        private val writer by lazy { Executors.newSingleThreadExecutor { r -> Thread(r, "viska-recent").apply { isDaemon = true } } }

        private fun file(context: Context) = File(context.noBackupFilesDir, "recent_segments.bin")

        /** Deletes a saved list the settings do not allow, also in processes that never build the list. */
        fun deleteUnwantedFile(context: Context, prefs: ViskaPrefs) {
            if (!prefs.recentSegmentsEnabled || !prefs.recentSegmentsPersist) FileBlobStore(file(context)).clear()
        }

        /**
         * The Android instance: AES-GCM with a Keystore key of its own ("viska_recent_segments"), a file in
         * noBackupFilesDir, settings from [prefs]. Keep the returned object (it holds the preference listener).
         */
        fun create(context: Context, prefs: ViskaPrefs): RecentSegments {
            val app = context.applicationContext
            val instance = RecentSegments(
                store = FileBlobStore(file(app)),
                box = KeystoreAesGcm("viska_recent_segments"),
                enabled = { prefs.recentSegmentsEnabled },
                limit = { prefs.recentSegmentsLimit },
                runPersist = { writer.execute(it) },
                persist = { prefs.recentSegmentsPersist },
            )
            instance.listener = prefs.observeRecentSegmentsSettings { instance.applySettings() }
            return instance
        }
    }

    /** Strong reference: SharedPreferences only holds its listeners weakly. */
    @Suppress("unused") private var listener: Any? = null
}
