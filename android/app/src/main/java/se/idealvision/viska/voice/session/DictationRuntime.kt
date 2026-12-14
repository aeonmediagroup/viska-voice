package se.idealvision.viska.voice.session

import se.idealvision.viska.voice.R
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import se.idealvision.viska.voice.diag.AppDiagnostics
import se.idealvision.viska.voice.service.DictationNotifications
import se.idealvision.viska.voice.service.ServiceHandshake

/**
 * Process singleton holding the controller (recorder + session) and the coordinator for the IME path.
 * It outlives the IME service and the panel; [se.idealvision.viska.voice.service.DictationForegroundService]
 * (or the IME itself, see HostSelection.kt) drives it and keeps the process alive, the IME panel only observes it.
 */
class DictationRuntime private constructor(app: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val controller = DictationController(app, scope)
    private val clipboardFallback = ClipboardFallback(app)
    val coordinator = DictationCoordinator(controller.session.state, clipboardFallback)
    /** The latest finished dictations (encrypted on disk); shared by settings, the panel and the service. */
    val recentSegments = RecentSegments.create(app, controller.prefs)
    /** Which host path worked in this process (a/b/c); reset by a process restart, e.g. after an update. */
    val hostMemory = HostMemory()
    /** Carries the foreground service's startForeground result back to the host selector. */
    val handshake = ServiceHandshake(scope)
    val diagnostics = AppDiagnostics.get(app)

    /** Puts [text] on the clipboard and tells the user, exactly as a dictation that could not be inserted. */
    fun copyForPaste(text: String) {
        clipboardFallback.copyToClipboard(text)
        clipboardFallback.notifyCopied()
    }

    private class ClipboardFallback(private val app: Context) : FallbackOutput {
        override fun copyToClipboard(text: String) {
            val cm = app.getSystemService(ClipboardManager::class.java) ?: return
            val clip = ClipData.newPlainText(app.getString(R.string.app_name), text)
            // Marked sensitive so Android does not preview the dictated text in the clipboard overlay.
            clip.description.extras = PersistableBundle().apply {
                putBoolean(
                    if (Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE",
                    true,
                )
            }
            cm.setPrimaryClip(clip)
        }

        override fun notifyCopied() {
            // A notification when allowed, otherwise a toast so the user still learns where the text went.
            if (DictationNotifications.canNotify(app)) DictationNotifications.postResult(app, app.getString(R.string.copied_notice))
            else Toast.makeText(app, app.getString(R.string.copied_notice), Toast.LENGTH_LONG).show()
        }

        override fun notifyNothingHeard() {
            if (DictationNotifications.canNotify(app)) DictationNotifications.postResult(app, app.getString(R.string.nothing_heard))
            else Toast.makeText(app, app.getString(R.string.nothing_heard), Toast.LENGTH_LONG).show()
        }
    }

    companion object {
        @Volatile private var instance: DictationRuntime? = null
        fun get(context: Context): DictationRuntime =
            instance ?: synchronized(this) { instance ?: DictationRuntime(context.applicationContext).also { instance = it } }
    }
}
