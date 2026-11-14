package se.idealvision.viska.voice.local

import android.content.Context
import android.content.ComponentCallbacks2
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

fun interface LocalSpeech { suspend fun transcribe(pcm: ShortArray, lang: String, prompt: String?): String }

/** Shared native model, serialized inference and a five-minute idle eviction. */
object LocalServices {
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var active: LocalTranscriber? = null
    private var model: String? = null
    private var eviction: Job? = null
    @Volatile private var callbacksRegistered = false
    fun get(context: Context, modelId: String): LocalSpeech {
        val app = context.applicationContext
        if (!callbacksRegistered) synchronized(this) {
            if (!callbacksRegistered) {
                app.registerComponentCallbacks(object : ComponentCallbacks2 {
                    override fun onConfigurationChanged(config: android.content.res.Configuration) = Unit
                    override fun onLowMemory() { scope.launch { unload() } }
                    override fun onTrimMemory(level: Int) {
                        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) scope.launch { unload() }
                    }
                })
                callbacksRegistered = true
            }
        }
        return LocalSpeech { pcm, lang, prompt ->
            mutex.withLock {
                eviction?.cancel()
                if (model != modelId) {
                    active?.close(); active = null
                    active = LocalTranscriber(app, modelId); model = modelId
                }
                try { active!!.transcribe(pcm, lang, prompt).text }
                finally { eviction = scope.launch { delay(300_000); unload() } }
            }
        }
    }
    private suspend fun unload() = mutex.withLock { active?.unload(); active = null; model = null }
}
