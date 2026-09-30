package se.idealvision.viska.voice.session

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
import se.idealvision.viska.voice.service.DictationNotifications

/**
 * Process singleton holding the controller (recorder + session) and the coordinator for the IME path.
 * It outlives the IME service and the panel; [se.idealvision.viska.voice.service.DictationForegroundService]
 * drives it and keeps the process alive, the IME panel only observes it.
 */
class DictationRuntime private constructor(app: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val controller = DictationController(app, scope)
    val coordinator = DictationCoordinator(controller.session.state, ClipboardFallback(app))

    private class ClipboardFallback(private val app: Context) : FallbackOutput {
        override fun copyToClipboard(text: String) {
            val cm = app.getSystemService(ClipboardManager::class.java) ?: return
            val clip = ClipData.newPlainText("Viska Voice", text)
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
            DictationNotifications.postResult(app, "Texten kopierad – klistra in där du vill")
            // Also visible if notifications are denied.
            Toast.makeText(app, "Texten kopierad – klistra in där du vill", Toast.LENGTH_LONG).show()
        }

        override fun notifyNothingHeard() {
            DictationNotifications.postResult(app, "Viska hörde ingen text")
        }
    }

    companion object {
        @Volatile private var instance: DictationRuntime? = null
        fun get(context: Context): DictationRuntime =
            instance ?: synchronized(this) { instance ?: DictationRuntime(context.applicationContext).also { instance = it } }
    }
}
