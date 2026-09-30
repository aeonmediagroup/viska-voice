package se.idealvision.viska.voice.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import se.idealvision.viska.voice.session.CallGuard
import se.idealvision.viska.voice.session.DictationRuntime
import se.idealvision.viska.voice.session.SessionState

/**
 * Keeps a dictation alive while the IME window is hidden or the screen is off.
 *
 * Started (foreground, type microphone) from the IME while its window is visible, which satisfies the
 * while-in-use microphone restriction. It starts the shared [DictationRuntime] controller, holds a
 * partial wake lock while recording/transcribing, shows the ongoing notification with Stoppa/Avbryt,
 * and hands the result to the coordinator (commit into the field, or clipboard). It ends only when the
 * result was delivered, the dictation was cancelled, or it failed for good.
 *
 * Not unit-testable (needs a device): the while-in-use microphone rule, wake lock and Doze behaviour,
 * notification actions and permission prompts, audio focus/phone-call handling, the real
 * InputConnection commit and switchToPreviousInputMethod. The decision logic is covered by
 * DictationCoordinatorTest, DictationSessionTest and DictationLimitsTest.
 */
class DictationForegroundService : Service() {
    private lateinit var runtime: DictationRuntime
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observer: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var focus: AudioFocusRequest? = null
    private var finished = false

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
            ACTION_STOP -> controller.stop()
            ACTION_CANCEL -> controller.cancel() // the state observer ends the service
            ACTION_RETRY -> controller.retry()
            else -> if (observer == null) stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun begin(lang: String?) {
        finished = false
        if (scope.coroutineContext[Job]?.isActive != true) scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        try {
            ServiceCompat.startForeground(
                this, DictationNotifications.ID_ONGOING,
                DictationNotifications.recording(this, 0, controller.session.maxMs.value),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            )
        } catch (e: Exception) { // e.g. not allowed to start a microphone service from the background
            failStart("Kunde inte starta inspelning i bakgrunden (${e.javaClass.simpleName})"); return
        }
        if (!controller.isBusy()) {
            if (!controller.hasMicPermission()) { failStart("Mikrofontillstånd saknas"); return }
            controller.begin { cfg -> if (lang != null) cfg.copy(lang = lang) else cfg }
        }
        runtime.coordinator.startHandled()
        observer?.cancel()
        observer = scope.launch {
            launch { controller.session.state.collect(::onState) }
            // Once a second while recording: refresh the notification and watch for phone calls.
            launch {
                controller.session.audioMs.map { it / 1000 }.distinctUntilChanged().collect {
                    if (controller.session.state.value == SessionState.Recording) {
                        DictationNotifications.update(
                            this@DictationForegroundService,
                            DictationNotifications.recording(this@DictationForegroundService, controller.session.audioMs.value, controller.session.maxMs.value),
                        )
                        if (CallGuard.isInCall(audioManager().mode)) controller.stop()
                    }
                }
            }
        }
    }

    private fun failStart(message: String) {
        controller.session.failToStart(message)
        runtime.coordinator.startHandled()
        finish()
    }

    private fun onState(s: SessionState) {
        if (finished) return
        when (s) {
            SessionState.Recording -> { acquireWake(); requestFocus() }
            SessionState.Transcribing -> {
                acquireWake(); abandonFocus()
                DictationNotifications.update(this, DictationNotifications.transcribing(this))
            }
            is SessionState.Done -> {
                releaseAll()
                runtime.coordinator.deliver(s.result)
                controller.session.reset()
                controller.end()
                finish()
            }
            is SessionState.Error -> {
                releaseAll()
                if (s.retryable) {
                    // Keep the audio and the process alive so "Försök igen" works from panel and notification.
                    DictationNotifications.update(this, DictationNotifications.error(this, s.message, true))
                } else {
                    controller.end()
                    DictationNotifications.postResult(this, s.message)
                    finish()
                }
            }
            SessionState.Idle -> finish() // cancelled
        }
    }

    private fun finish() {
        if (finished) return
        finished = true
        releaseAll()
        observer?.cancel(); observer = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        releaseAll()
        if (controller.isBusy()) controller.cancel()
        runtime.coordinator.startHandled()
        scope.cancel()
        super.onDestroy()
    }

    // ---- wake lock (only while recording or transcribing, 11 min safety timeout) ----

    private fun acquireWake() {
        val wl = wakeLock ?: (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Viska:dictation")
            .apply { setReferenceCounted(false) }.also { wakeLock = it }
        wl.acquire(WAKE_LOCK_TIMEOUT_MS)
    }

    private fun releaseAll() {
        wakeLock?.let { if (it.isHeld) it.release() }
        abandonFocus()
    }

    // ---- audio focus: only used to notice phone calls; transient loss never stops the recording ----

    private fun audioManager() = getSystemService(AUDIO_SERVICE) as AudioManager

    private fun requestFocus() {
        if (focus != null) return
        val am = audioManager()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
            )
            .setOnAudioFocusChangeListener({ change ->
                // A call takes focus (usually as LOSS_TRANSIENT); only then stop and transcribe what we have.
                if (change != AudioManager.AUDIOFOCUS_GAIN && CallGuard.isInCall(am.mode) &&
                    controller.session.state.value == SessionState.Recording
                ) controller.stop()
            }, Handler(Looper.getMainLooper()))
            .build()
        am.requestAudioFocus(req)
        focus = req
    }

    private fun abandonFocus() {
        focus?.let { audioManager().abandonAudioFocusRequest(it) }
        focus = null
    }

    companion object {
        const val ACTION_START = "se.idealvision.viska.voice.action.START"
        const val ACTION_STOP = "se.idealvision.viska.voice.action.STOP"
        const val ACTION_CANCEL = "se.idealvision.viska.voice.action.CANCEL"
        const val ACTION_RETRY = "se.idealvision.viska.voice.action.RETRY"
        const val EXTRA_LANG = "lang"
        /** Longest recording is 10 min (host limit) plus transcription time. */
        const val WAKE_LOCK_TIMEOUT_MS = 11 * 60 * 1000L

        /** Must be called while the IME window is visible (while-in-use microphone restriction). */
        fun start(ctx: Context, lang: String) {
            ContextCompat.startForegroundService(
                ctx, Intent(ctx, DictationForegroundService::class.java).setAction(ACTION_START).putExtra(EXTRA_LANG, lang)
            )
        }
    }
}
