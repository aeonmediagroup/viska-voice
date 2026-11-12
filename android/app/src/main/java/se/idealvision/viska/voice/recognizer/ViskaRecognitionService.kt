package se.idealvision.viska.voice.recognizer

import se.idealvision.viska.voice.R
import se.idealvision.viska.voice.ui.UiText
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import se.idealvision.viska.voice.lang.LanguageResolver
import se.idealvision.viska.voice.session.DictationController
import se.idealvision.viska.voice.session.SessionState

/** Phase 2: lets Viska act as the system speech recogniser (results delivered once, after stop). */
class ViskaRecognitionService : RecognitionService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var controller: DictationController
    private var current: Callback? = null
    private val jobs = ArrayList<kotlinx.coroutines.Job>()

    override fun onCreate() {
        super.onCreate()
        controller = DictationController(this, scope)
    }

    override fun onStartListening(intent: Intent, callback: Callback) {
        if (current != null) { callback.error(SpeechRecognizer.ERROR_RECOGNIZER_BUSY); return }
        if (!controller.hasMicPermission()) { callback.error(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS); return }
        current = callback
        val requested = LanguageResolver.fromExtra(intent.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE))
        controller.begin { cfg ->
            val c = if (requested != null) cfg.copy(lang = requested) else cfg
            // Clients expect endpointing, so never leave silence auto-stop off here.
            if (c.silenceSeconds <= 0) c.copy(silenceSeconds = 2.0) else c
        }
        if (controller.session.state.value is SessionState.Error) {
            finish()
            callback.error(SpeechRecognizer.ERROR_RECOGNIZER_BUSY)
            return
        }
        runCatching { callback.readyForSpeech(Bundle()) }
        var began = false
        jobs += scope.launch {
            controller.session.level.collect { l ->
                if (!began && l > 0.3f) { began = true; runCatching { callback.beginningOfSpeech() } }
                runCatching { callback.rmsChanged(l * 10f) }
            }
        }
        jobs += scope.launch {
            controller.session.state.collect { s ->
                val cb = current ?: return@collect
                when (s) {
                    SessionState.Transcribing -> runCatching { cb.endOfSpeech() }
                    is SessionState.Done -> {
                        val text = s.result.text.trim()
                        finish()
                        if (text.isEmpty()) cb.error(SpeechRecognizer.ERROR_NO_MATCH) else {
                            cb.results(Bundle().apply {
                                putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text))
                                putFloatArray(SpeechRecognizer.CONFIDENCE_SCORES, floatArrayOf(1f))
                            })
                        }
                    }
                    is SessionState.Error -> {
                        finish()
                        cb.error(if (s.message == UiText.Res(R.string.dictation_busy) ||
                            s.message == UiText.Res(R.string.microphone_busy)) SpeechRecognizer.ERROR_RECOGNIZER_BUSY
                            else SpeechRecognizer.ERROR_NETWORK)
                    }
                    else -> Unit
                }
            }
        }
    }

    override fun onStopListening(callback: Callback) = controller.stop()

    override fun onCancel(callback: Callback) {
        controller.cancel()
        finish()
    }

    private fun finish() {
        current = null
        jobs.forEach { it.cancel() }; jobs.clear()
        controller.session.reset()
        controller.end()
    }

    override fun onDestroy() {
        controller.cancel()
        scope.cancel()
        super.onDestroy()
    }
}
