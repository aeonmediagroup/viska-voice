package se.idealvision.viska.voice.session

import kotlinx.coroutines.flow.StateFlow
import se.idealvision.viska.voice.net.DictationResult

/** EditorInfo snapshot; a missing/placeholder field id needs other attributes to be trusted. */
data class FieldTarget(
    val packageName: String?,
    val fieldId: Int,
    val inputType: Int? = null,
    val imeOptions: Int? = null,
    val hintText: String? = null,
) {
    val isReliable: Boolean get() = fieldId != 0 && fieldId != -1 ||
        (inputType != null && inputType != 0 && imeOptions != null && imeOptions != 0 && !hintText.isNullOrBlank())
}

/** What the IME can do with a finished dictation. Implemented by VoiceImeService; absent when the IME is gone. */
interface ResultSink {
    /** The field the IME is bound to right now, or null when it has no input connection. */
    fun currentField(): FieldTarget?
    /** Commits [text] (spacing heuristic applied) to the current field; false if that failed. [result] carries timings/warnings. */
    fun commit(text: String, result: DictationResult): Boolean
    /** True while our panel is on screen (then the user is looking at it and we switch back). */
    fun isPanelVisible(): Boolean
    fun switchBack()
}

/** Fallback when the text cannot go into the field: clipboard + notification. Implemented by the service. */
interface FallbackOutput {
    fun copyToClipboard(text: String)
    fun notifyCopied()
    fun notifyNothingHeard()
}

enum class Delivery { COMMITTED, CLIPBOARD, EMPTY }

/**
 * Process-wide brain between the IME panel and the foreground service (pure Kotlin, unit tested).
 *
 * - [onPanelShown] starts a dictation only when none is active, so re-showing the panel (tap elsewhere,
 *   screen on/off, focus change) never restarts a running session.
 * - [deliver] commits into the remembered target field if the IME is bound to it, else copies to the
 *   clipboard. Text is never dropped.
 */
class DictationCoordinator(
    private val state: StateFlow<SessionState>,
    private val fallback: FallbackOutput,
) {
    @Volatile var sink: ResultSink? = null
    /** Field the current dictation was started in. */
    @Volatile var target: FieldTarget? = null
        private set
    @Volatile private var pendingStart = false

    /** A dictation exists that must not be replaced: starting, recording, transcribing, awaiting retry or delivery. */
    fun isActive(): Boolean = pendingStart || state.value.let {
        when (it) {
            SessionState.Idle -> false
            is SessionState.Error -> it.retryable
            else -> true
        }
    }

    /**
     * The panel was (re)shown in [field]. Returns true if a new dictation is started via [start];
     * false if one is already active (the panel just shows its live state).
     */
    fun onPanelShown(field: FieldTarget?, start: () -> Unit): Boolean {
        if (isActive()) return false
        target = field
        pendingStart = true
        start()
        return true
    }

    /** The service has taken over (session left Idle) or start failed. */
    fun startHandled() { pendingStart = false }

    /** Decides where [text] goes. Pure, see tests. */
    fun decide(text: String, current: FieldTarget?): Delivery = when {
        text.isBlank() -> Delivery.EMPTY
        current != null && current == target && current.isReliable -> Delivery.COMMITTED
        else -> Delivery.CLIPBOARD
    }

    fun deliver(result: DictationResult): Delivery {
        val text = result.text.trim()
        val s = sink
        val d = decide(text, runCatching { s?.currentField() }.getOrNull())
        when (d) {
            Delivery.EMPTY -> {
                if (s?.isPanelVisible() == true) runCatching { s.switchBack() } else fallback.notifyNothingHeard()
            }
            Delivery.COMMITTED ->
                if (runCatching { s!!.commit(text, result) }.getOrDefault(false)) runCatching { s!!.switchBack() } else return copy(text, s)
            Delivery.CLIPBOARD -> return copy(text, s)
        }
        return d
    }

    private fun copy(text: String, s: ResultSink?): Delivery {
        fallback.copyToClipboard(text)
        fallback.notifyCopied()
        if (runCatching { s?.isPanelVisible() }.getOrNull() == true) runCatching { s!!.switchBack() }
        return Delivery.CLIPBOARD
    }
}
