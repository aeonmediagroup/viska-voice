package se.idealvision.viska.voice.ime

import android.content.pm.ServiceInfo
import android.inputmethodservice.InputMethodService
import androidx.core.app.ServiceCompat
import se.idealvision.viska.voice.service.DictationKeeper
import se.idealvision.viska.voice.service.DictationNotifications
import se.idealvision.viska.voice.session.DictationHost
import se.idealvision.viska.voice.session.DictationRuntime
import se.idealvision.viska.voice.session.HostPath
import se.idealvision.viska.voice.session.SessionState

/**
 * The two IME-hosted ways to run a dictation.
 *
 * b) [imeForeground]: startForeground(microphone) on the InputMethodService itself. The system binds the
 *    visible IME with BIND_INCLUDE_CAPABILITIES, so its process has microphone capability while the window
 *    is shown; whether startForeground is accepted on a bound-only service is decided by the system at
 *    runtime, so a refusal is caught and reported.
 * c) [direct]: record in the IME process with no foreground service (the 0.4.1 way), which only keeps
 *    recording while the keyboard stays open.
 */
class ImeHosts(private val ime: InputMethodService, private val runtime: DictationRuntime) {
    private var keeper: DictationKeeper? = null
    private var foreground = false

    val imeForeground = object : DictationHost {
        override val path = HostPath.IME_FGS
        override fun start(lang: String, done: (Throwable?) -> Unit) {
            DictationNotifications.ensureChannels(ime)
            ServiceCompat.startForeground(
                ime, DictationNotifications.ID_ONGOING,
                DictationNotifications.recording(ime, 0, runtime.controller.session.maxMs.value),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            )
            foreground = true
            done(null)
            run(lang, ongoing = true)
        }
    }

    val direct = object : DictationHost {
        override val path = HostPath.IME_DIRECT
        override fun start(lang: String, done: (Throwable?) -> Unit) {
            done(null)
            run(lang, ongoing = false)
        }
    }

    private fun run(lang: String, ongoing: Boolean) {
        keeper?.release()
        val k = DictationKeeper(ime, runtime, ongoing, onFinished = ::onFinished)
        keeper = k
        k.begin(lang)
    }

    private fun onFinished() {
        stopForeground()
        DictationNotifications.cancelOngoing(ime)
        runtime.hostMemory.setActive(null)
    }

    private fun stopForeground() {
        if (!foreground) return
        foreground = false
        try { ServiceCompat.stopForeground(ime, ServiceCompat.STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
    }

    /** The IME is going away: let a running recording be transcribed rather than lost, and drop foreground state. */
    fun onImeDestroy() {
        if (keeper?.isRunning == true && runtime.controller.session.state.value == SessionState.Recording) {
            runtime.controller.stop()
        }
        stopForeground()
        runtime.hostMemory.setActive(null)
    }
}
