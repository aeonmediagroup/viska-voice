package se.idealvision.viska.voice.local

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Job
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

sealed interface DownloadState {
    data object Idle : DownloadState
    data class Progress(val bytes: Long, val total: Long) : DownloadState
    data object Installed : DownloadState
    data class Failed(val reason: String) : DownloadState
}

/** Installed files are rehashed before use, including files copied in for diagnostics. */
class ModelStore(private val directory: File, val catalog: ModelCatalog, private val client: OkHttpClient = OkHttpClient()) {
    constructor(context: Context, catalog: ModelCatalog = ModelCatalog.fromAssets(context)) : this(File(context.filesDir, "models"), catalog)
    private val flows = ConcurrentHashMap<String, MutableStateFlow<DownloadState>>()
    private val calls = ConcurrentHashMap<String, okhttp3.Call>()
    private val locks = ConcurrentHashMap<String, Any>()
    fun state(id: String): StateFlow<DownloadState> = flows.computeIfAbsent(catalog.get(id).id) { MutableStateFlow(DownloadState.Idle) }
    fun installed(): List<LocalModel> = catalog.models.filter { pathFor(it.id) != null }
    fun pathFor(id: String): File? {
        val m = catalog.get(id)
        val file = File(directory, m.filename)
        return file.takeIf { valid(it, m) }
    }
    fun cancel(id: String) { catalog.get(id); calls[id]?.cancel() }
    fun delete(id: String) {
        val m = catalog.get(id); cancel(id)
        synchronized(locks.computeIfAbsent(id) { Any() }) {
            File(directory, m.filename).delete(); File(directory, m.filename + ".part").delete()
            flows.computeIfAbsent(id) { MutableStateFlow(DownloadState.Idle) }.value = DownloadState.Idle
        }
    }
    @OptIn(kotlinx.coroutines.InternalCoroutinesApi::class)
    suspend fun download(id: String): File = withContext(Dispatchers.IO) {
        val m = catalog.get(id)
        val flow = flows.computeIfAbsent(id) { MutableStateFlow(DownloadState.Idle) }
        synchronized(locks.computeIfAbsent(id) { Any() }) {
            val target = File(directory, m.filename)
            if (valid(target, m)) { flow.value = DownloadState.Installed; return@synchronized target }
            directory.mkdirs()
            val part = File(directory, m.filename + ".part")
            try {
                while (true) {
                    coroutineContext.ensureActive()
                    if (valid(part, m)) {
                        if (!part.renameTo(target)) throw IOException("Cannot install model")
                        flow.value = DownloadState.Installed
                        return@synchronized target
                    }
                    val offset = part.length().takeIf { it in 1 until m.sizeBytes } ?: 0L
                    if (offset == 0L) part.delete()
                    val request = Request.Builder().url(m.url).apply { if (offset > 0) header("Range", "bytes=$offset-") }.build()
                    val call = client.newCall(request); calls[id] = call
                    val cancellation = coroutineContext[Job]?.invokeOnCompletion(onCancelling = true, invokeImmediately = true) {
                        if (it != null) call.cancel()
                    }
                    try {
                        call.execute().use { response ->
                            if (response.code !in listOf(200, 206)) throw IOException("HTTP ${response.code}")
                            if (response.code == 206 && response.header("Content-Range")?.startsWith("bytes $offset-") != true) throw IOException("Invalid Content-Range")
                            val append = offset > 0 && response.code == 206
                            val body = response.body ?: throw IOException("Empty download")
                            java.io.FileOutputStream(part, append).use { output ->
                                body.byteStream().use { stream ->
                                    val buf = ByteArray(65536); var total = if (append) offset else 0L
                                    while (true) {
                                        coroutineContext.ensureActive()
                                        val n = stream.read(buf)
                                        if (n < 0) break
                                        output.write(buf, 0, n); total += n
                                        if (total > m.sizeBytes) throw IOException("Download exceeds expected size")
                                        flow.value = DownloadState.Progress(total, m.sizeBytes)
                                    }
                                    output.fd.sync()
                                }
                            }
                        }
                    } finally { cancellation?.dispose(); calls.remove(id, call) }
                    break
                }
                if (!valid(part, m)) { part.delete(); throw IOException("SHA256 or size mismatch") }
                if (!part.renameTo(target)) throw IOException("Cannot install model")
                flow.value = DownloadState.Installed
                target
            } catch (e: Exception) {
                if (e is CancellationException || !coroutineContext.isActive) { flow.value = DownloadState.Idle; throw CancellationException("Download cancelled", e) }
                flow.value = DownloadState.Failed(e.message ?: "Download failed"); throw e
            }
        }
    }
    private fun valid(file: File, m: LocalModel): Boolean {
        if (!file.isFile || file.length() != m.sizeBytes) return false
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buf = ByteArray(65536)
            while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) } == m.sha256
    }
}
