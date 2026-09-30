package se.idealvision.viska.voice.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import se.idealvision.viska.voice.session.DictationRuntime

/**
 * Host path a: keeps a dictation alive while the IME window is hidden or the screen is off.
 *
 * Started (foreground, type microphone) from the IME while its window is visible. It reports through the
 * [se.idealvision.viska.voice.service.ServiceHandshake] whether startForeground was accepted; if the system
 * refuses (the while-in-use microphone restriction), the host selector moves on to the IME-hosted paths and
 * this service just ends. Otherwise a [DictationKeeper] runs the dictation: wake lock, ongoing notification
 * with Stoppa/Avbryt, and result delivery. It ends only when the result was delivered, the dictation was
 * cancelled, or it failed for good.
 *
 * Not unit-testable (needs a device): the while-in-use microphone rule and notification actions. The
 * selection logic is covered by HostSelectorTest.
 */
class DictationForegroundService : Service() {
    private lateinit var runtime: DictationRuntime
    private var keeper: DictationKeeper? = null

    private val controller get() = runtime.controller

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        runtime = DictationRuntime.get(this)
        DictationNotifications.ensureChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> begin(intent.getStringExtra(EXTRA_LANG))
            // Notification actions. They also arrive when the IME hosts the dictation (paths b/c); then this
            // service only relays them to the shared controller and ends again.
            ACTION_STOP -> { controller.stop(); endIfIdle() }
            ACTION_CANCEL -> { controller.cancel(); endIfIdle() } // a running keeper ends the service itself
            ACTION_RETRY -> { controller.retry(); endIfIdle() }
            else -> endIfIdle()
        }
        return START_NOT_STICKY
    }

    private fun endIfIdle() { if (keeper == null) stopSelf() }

    private fun begin(lang: String?) {
        try {
            ServiceCompat.startForeground(
                this, DictationNotifications.ID_ONGOING,
                DictationNotifications.recording(this, 0, controller.session.maxMs.value),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            )
        } catch (e: Exception) { // e.g. not allowed to start a microphone service from the IME's window
            stopSelf()
            runtime.handshake.complete(e) // the selector falls back to the IME-hosted paths
            return
        }
        if (!runtime.handshake.complete(null)) {
            // Nobody is waiting any more (timed out and fell back): do not run a second dictation.
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        val k = DictationKeeper(this, runtime, ongoingNotification = true, onFinished = ::onKeeperFinished)
        keeper = k
        k.begin(lang)
    }

    private fun onKeeperFinished() {
        runtime.hostMemory.setActive(null)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        keeper?.let {
            it.release()
            if (controller.isBusy()) controller.cancel()
            runtime.coordinator.startHandled()
        }
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "se.idealvision.viska.voice.action.START"
        const val ACTION_STOP = "se.idealvision.viska.voice.action.STOP"
        const val ACTION_CANCEL = "se.idealvision.viska.voice.action.CANCEL"
        const val ACTION_RETRY = "se.idealvision.viska.voice.action.RETRY"
        const val EXTRA_LANG = "lang"

        /** Must be called while the IME window is visible (while-in-use microphone restriction). */
        fun start(ctx: Context, lang: String) {
            ContextCompat.startForegroundService(
                ctx, Intent(ctx, DictationForegroundService::class.java).setAction(ACTION_START).putExtra(EXTRA_LANG, lang)
            )
        }
    }
}
