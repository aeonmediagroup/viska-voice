package se.idealvision.viska.voice.tile

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import se.idealvision.viska.voice.R
import se.idealvision.viska.voice.session.DictationController
import se.idealvision.viska.voice.session.SessionState
import se.idealvision.viska.voice.ui.DictationPanel
import se.idealvision.viska.voice.ui.ViskaTheme
import se.idealvision.viska.voice.ui.useDictationDialogWidth

/** Dictation started from the Quick Settings tile; the result goes to the clipboard. */
class QuickDictateActivity : ComponentActivity() {
    private lateinit var controller: DictationController
    private var started = false

    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) begin() else finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        controller = DictationController(this, lifecycleScope)
        if (savedInstanceState != null) { finish(); return }
        setContent {
            ViskaTheme { DictationPanel(controller, onCancel = { controller.cancel(); finish() }) }
        }
        useDictationDialogWidth()
        lifecycleScope.launch {
            controller.session.state.collect { s ->
                if (s is SessionState.Done) {
                    val text = s.result.text.trim()
                    controller.session.reset(); controller.end()
                    if (text.isNotEmpty()) copy(text)
                    finish()
                }
            }
        }
        if (controller.hasMicPermission()) begin() else permission.launch(Manifest.permission.RECORD_AUDIO)
    }

    private fun begin() {
        if (started) return
        started = true
        controller.begin { it }
    }

    private fun copy(text: String) {
        val clipboard = getSystemService(ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.app_name), text))
        // Android 13 and later confirm a copy themselves; avoid a second message.
        if (Build.VERSION.SDK_INT < 33) {
            Toast.makeText(this, R.string.quick_tile_copied, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onStop() {
        super.onStop()
        if (isFinishing) controller.cancel()
    }

    override fun onDestroy() {
        controller.cancel()
        super.onDestroy()
    }
}
