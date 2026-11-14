package se.idealvision.viska.voice.local

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * One model store per process, with downloads that outlive the screen that started them
 * (settings, start guide). Every speech model also needs the small Silero VAD model, so
 * starting a model download fetches that first.
 */
object ModelDownloads {
    const val VAD_ID = "silero-vad-v6.2.0"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()
    @Volatile private var instance: ModelStore? = null

    fun store(context: Context): ModelStore =
        instance ?: synchronized(this) { instance ?: ModelStore(context.applicationContext).also { instance = it } }

    fun state(context: Context, id: String): StateFlow<DownloadState> = store(context).state(id)

    /** Publishes Installed for files already on disk; the first check of a file may hash it. */
    fun refresh(context: Context, ids: Collection<String>) {
        val store = store(context)
        scope.launch { ids.forEach { runCatching { store.refresh(it) } } }
    }

    fun start(context: Context, id: String) {
        val store = store(context)
        if (jobs[id]?.isActive == true) return
        jobs[id] = scope.launch {
            runCatching { store.download(VAD_ID) }
            runCatching { store.download(id) }
        }
    }

    fun cancel(context: Context, id: String) { jobs.remove(id)?.cancel(); store(context).cancel(id) }

    fun delete(context: Context, id: String) { jobs.remove(id)?.cancel(); store(context).delete(id) }

    fun installed(context: Context, id: String): Boolean =
        store(context).pathFor(id) != null && store(context).pathFor(VAD_ID) != null
}
