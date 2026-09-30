package se.idealvision.viska.voice.service

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import se.idealvision.viska.voice.session.DictationHost
import se.idealvision.viska.voice.session.HostPath
import java.util.concurrent.TimeoutException

/**
 * Carries the result of "did the foreground service manage startForeground" from the service back to the
 * host selector. The result arrives asynchronously (startForegroundService returns before the service runs).
 */
class ServiceHandshake(private val scope: CoroutineScope, private val timeoutMs: Long = 4000) {
    private var pending: ((Throwable?) -> Unit)? = null
    private var timer: Job? = null

    @Synchronized fun arm(done: (Throwable?) -> Unit) {
        pending = done
        timer?.cancel()
        timer = scope.launch {
            delay(timeoutMs)
            complete(TimeoutException("Foreground service did not report within $timeoutMs ms"))
        }
    }

    /** Reports the outcome. False if nobody is waiting any more (already reported or timed out). */
    fun complete(error: Throwable?): Boolean {
        val cb: ((Throwable?) -> Unit)?
        synchronized(this) {
            cb = pending; pending = null
            timer?.cancel(); timer = null
        }
        cb ?: return false
        cb(error)
        return true
    }
}

/** Path a: the microphone foreground service started with startForegroundService while the IME is visible. */
class ServiceHost(private val ctx: Context, private val handshake: ServiceHandshake) : DictationHost {
    override val path = HostPath.SERVICE_FGS

    override fun start(lang: String, done: (Throwable?) -> Unit) {
        handshake.arm(done)
        try {
            DictationForegroundService.start(ctx, lang)
        } catch (e: Exception) {
            handshake.complete(e)
        }
    }
}
