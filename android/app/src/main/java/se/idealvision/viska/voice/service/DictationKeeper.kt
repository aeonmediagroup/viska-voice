package se.idealvision.viska.voice.service

import se.idealvision.viska.voice.R
import se.idealvision.viska.voice.ui.UiText
import se.idealvision.viska.voice.ui.resolve
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.widget.Toast
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import se.idealvision.viska.voice.session.CallGuard
import se.idealvision.viska.voice.session.Delivery
import se.idealvision.viska.voice.session.RecentSegments
import se.idealvision.viska.voice.session.DictationRuntime
import se.idealvision.viska.voice.session.DictationSession
import se.idealvision.viska.voice.session.SessionState

/**
 * Runs one dictation on the shared [DictationRuntime] controller and looks after it, whichever process
 * component hosts it (DictationForegroundService or the IME): starts the recorder, holds the partial wake
 * lock while recording/transcribing, watches audio focus for phone calls, refreshes the ongoing
 * notification (only when a foreground service shows it) and hands the result to the coordinator
 * (field commit, else clipboard). Calls [onFinished] once when the dictation is over.
 *
 * Not unit-testable (needs a device): wake lock, audio focus, notifications. The decision logic is covered
 * by DictationCoordinatorTest, DictationSessionTest and DictationLimitsTest.
 */
class DictationKeeper(
    private val ctx: Context,
    private val runtime: DictationRuntime,
    private val ongoingNotification: Boolean,
    private val onFinished: () -> Unit,
) {
    private val controller get() = runtime.controller
    private var observer: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var focus: AudioFocusRequest? = null
    private var finished = false

    /** True from [begin] until the dictation is over. */
    val isRunning: Boolean get() = observer != null

    fun begin(lang: String?) {
        finished = false
        if (!controller.isBusy()) {
            if (!controller.hasMicPermission()) { failStart(UiText.Res(R.string.microphone_permission_missing)); return }
            DictationSession.invalidConfig(controller.prefs.sessionConfig())?.let { failStart(it); return }
            try {
                controller.begin { cfg -> if (lang != null) cfg.copy(lang = lang) else cfg }
            } catch (e: Exception) {
                failStart(UiText.Res(R.string.cannot_start_recording_detail, listOf(e.javaClass.simpleName))); return
            }
        }
        runtime.coordinator.startHandled()
        observer?.cancel()
        observer = runtime.scope.launch {
            launch { controller.session.state.collect(::onState) }
            // Once a second while recording: refresh the notification and watch for phone calls.
            launch {
                controller.session.audioMs.map { it / 1000 }.distinctUntilChanged().collect {
                    if (controller.session.state.value == SessionState.Recording) {
                        if (ongoingNotification) {
                            DictationNotifications.update(
                                ctx, DictationNotifications.recording(ctx, controller.session.audioMs.value, controller.session.maxMs.value),
                            )
                        }
                        if (CallGuard.isInCall(audioManager().mode)) controller.stop()
                    }
                }
            }
        }
    }

    private fun failStart(message: UiText) {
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
                if (ongoingNotification) DictationNotifications.update(ctx, DictationNotifications.transcribing(ctx))
            }
            is SessionState.Done -> {
                releaseAll()
                val delivery = runtime.coordinator.deliver(s.result)
                // Both when the text went into the field and when it went to the clipboard.
                if (delivery != Delivery.EMPTY) {
                    runtime.recentSegments.record(
                        s.result.text,
                        controller.session.resultServer?.displayName ?: RecentSegments.SOURCE_PHONE,
                    )
                }
                controller.session.reset()
                controller.end()
                finish()
            }
            is SessionState.Error -> {
                releaseAll()
                if (s.holdsAudio) {
                    // Keep the audio and the process alive so "Try again" (also in the notification) or
                    // "Transcribe on this phone" works from the panel, and the result can be delivered.
                    if (ongoingNotification) DictationNotifications.update(ctx, DictationNotifications.error(ctx, s.message.resolve(ctx), s.retryable))
                } else {
                    controller.end()
                    if (DictationNotifications.canNotify(ctx)) DictationNotifications.postResult(ctx, s.message.resolve(ctx))
                    else Toast.makeText(ctx, s.message.resolve(ctx), Toast.LENGTH_LONG).show()
                    finish()
                }
            }
            SessionState.Idle -> finish() // cancelled
        }
    }

    /** Ends the keeping (wake lock, focus, observer) and tells the host. Idempotent. */
    fun finish() {
        if (finished) return
        finished = true
        release()
        onFinished()
    }

    /** Drops wake lock, focus and observer without telling the host (host is going away). */
    fun release() {
        releaseAll()
        observer?.cancel(); observer = null
    }

    // ---- wake lock (only while recording or transcribing, 11 min safety timeout) ----

    private fun acquireWake() {
        val wl = wakeLock ?: (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Viska:dictation")
            .apply { setReferenceCounted(false) }.also { wakeLock = it }
        wl.acquire(WAKE_LOCK_TIMEOUT_MS)
    }

    private fun releaseAll() {
        wakeLock?.let { if (it.isHeld) it.release() }
        abandonFocus()
    }

    // ---- audio focus: only used to notice phone calls; transient loss never stops the recording ----

    private fun audioManager() = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager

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
        /** Longest recording is 10 min (host limit) plus transcription time. */
        const val WAKE_LOCK_TIMEOUT_MS = 11 * 60 * 1000L
    }
}
