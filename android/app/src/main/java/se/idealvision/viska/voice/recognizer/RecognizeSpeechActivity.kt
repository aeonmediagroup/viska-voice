package se.idealvision.viska.voice.recognizer

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import se.idealvision.viska.voice.lang.LanguageResolver
import se.idealvision.viska.voice.session.DictationController
import se.idealvision.viska.voice.session.SessionState
import se.idealvision.viska.voice.ui.DictationPanel
import se.idealvision.viska.voice.ui.ViskaTheme
import se.idealvision.viska.voice.ui.useDictationDialogWidth

/** Phase 2: handles android.speech.action.RECOGNIZE_SPEECH and returns EXTRA_RESULTS. */
class RecognizeSpeechActivity : ComponentActivity() {
    private lateinit var controller: DictationController
    private var started = false

    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) begin() else finishCancelled()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        controller = DictationController(this, lifecycleScope)
        if (savedInstanceState != null) { finishCancelled(); return }
        setContent {
            ViskaTheme { DictationPanel(controller, onCancel = { controller.cancel(); finishCancelled() }) }
        }
        useDictationDialogWidth()
        lifecycleScope.launch {
            controller.session.state.collect { s ->
                if (s is SessionState.Done) {
                    val text = s.result.text.trim()
                    controller.session.reset(); controller.end()
                    if (text.isEmpty()) finishCancelled() else {
                        setResult(
                            Activity.RESULT_OK,
                            Intent().putStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS, arrayListOf(text)),
                        )
                        finish()
                    }
                }
            }
        }
        if (controller.hasMicPermission()) begin() else permission.launch(Manifest.permission.RECORD_AUDIO)
    }

    private fun begin() {
        if (started) return
        started = true
        val requested = LanguageResolver.fromExtra(intent.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE))
        controller.begin { cfg ->
            if (requested != null) cfg.copy(lang = requested) else cfg
        }
    }

    private fun finishCancelled() {
        setResult(Activity.RESULT_CANCELED)
        finish()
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
