package se.idealvision.viska.voice.ime

import androidx.compose.ui.res.stringResource
import se.idealvision.viska.voice.ui.resolve
import se.idealvision.viska.voice.R
import se.idealvision.viska.voice.ui.UiText
import android.content.Intent
import android.inputmethodservice.InputMethodService
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlinx.coroutines.flow.MutableStateFlow
import se.idealvision.viska.voice.lang.AndroidLanguageSource
import se.idealvision.viska.voice.lang.LanguageResolver
import se.idealvision.viska.voice.net.DictationResult
import se.idealvision.viska.voice.diag.AppDiagnostics
import se.idealvision.viska.voice.service.ServiceHost
import se.idealvision.viska.voice.session.DictationRuntime
import se.idealvision.viska.voice.session.DictationSession
import se.idealvision.viska.voice.session.HostSelector
import se.idealvision.viska.voice.session.RetryingHost
import se.idealvision.viska.voice.session.FieldTarget
import se.idealvision.viska.voice.session.ResultSink
import se.idealvision.viska.voice.session.SessionState
import se.idealvision.viska.voice.settings.SettingsActivity
import se.idealvision.viska.voice.text.TextInsertion
import se.idealvision.viska.voice.ui.DictationPanel
import se.idealvision.viska.voice.ui.copySegment
import se.idealvision.viska.voice.ui.ViskaTheme

/**
 * Voice-only input method. FUTO Keyboard (with "Disable built-in voice input") switches to the first
 * IME that has a voice subtype; we record, transcribe remotely, commit, and switch back.
 */
class VoiceImeService : InputMethodService(), LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val store = ViewModelStore()
    private val savedStateController = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val viewModelStore: ViewModelStore get() = store
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    private lateinit var runtime: DictationRuntime
    private val controller get() = runtime.controller
    private val needsPermission = MutableStateFlow(false)
    /** The field the keyboard is shown for is a password field: nothing is recorded (see [PasswordFields]). */
    private val passwordBlocked = MutableStateFlow(false)
    private lateinit var imeHosts: ImeHosts
    private lateinit var selector: HostSelector
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    /** Where a finished dictation goes when the IME is bound to the field it was started in. */
    private val sink = object : ResultSink {
        override fun currentField(): FieldTarget? {
            if (currentInputConnection == null) return null
            return currentInputEditorInfo?.let { FieldTarget(it.packageName, it.fieldId, it.inputType, it.imeOptions, it.hintText?.toString()) }
        }

        override fun commit(text: String, result: DictationResult): Boolean {
            val ic = currentInputConnection ?: return false
            // A dictation that was already running never lands in a password field; it goes to the clipboard.
            if (currentInputEditorInfo?.let { PasswordFields.isPassword(it.inputType) } == true) return false
            val toInsert = TextInsertion.prepare(text, ic.getTextBeforeCursor(4, 0))
            if (toInsert.isEmpty()) return true
            ic.beginBatchEdit()
            val ok = ic.commitText(toInsert, 1)
            ic.endBatchEdit()
            if (ok) resultNote(result)?.let { Toast.makeText(applicationContext, it, Toast.LENGTH_SHORT).show() }
            return ok
        }

        override fun isPanelVisible() = isInputViewShown
        override fun switchBack() = this@VoiceImeService.switchBack()
    }

    override fun onCreate() {
        super.onCreate()
        savedStateController.performAttach()
        savedStateController.performRestore(null)
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
        runtime = DictationRuntime.get(this)
        runtime.coordinator.sink = sink
        imeHosts = ImeHosts(this, runtime)
        // a) foreground service, b) startForeground on this IME, c) record right here (see HostSelection.kt).
        selector = HostSelector(
            listOf(
                RetryingHost(ServiceHost(applicationContext, runtime.handshake), { ms, run -> handler.postDelayed(run, ms) }),
                imeHosts.imeForeground, imeHosts.direct,
            ),
            runtime.hostMemory, AppDiagnostics.deviceInfo(this), runtime.diagnostics,
        )
    }

    override fun onCreateInputView(): View {
        // Compose looks the owners up on the window's decor view (the IME window has no Activity).
        window?.window?.decorView?.let { decor ->
            decor.setViewTreeLifecycleOwner(this)
            decor.setViewTreeViewModelStoreOwner(this)
            decor.setViewTreeSavedStateRegistryOwner(this)
        }
        lifecycleRegistry.currentState = Lifecycle.State.RESUMED
        return ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                ViskaTheme {
                    val noPerm by needsPermission.collectAsState()
                    val noPassword by passwordBlocked.collectAsState()
                    if (noPassword) PasswordBlockedPanel(onCancel = ::switchBack)
                    else if (noPerm) PermissionPanel(onOpen = ::openPermissionSettings, onCancel = ::switchBack)
                    else DictationPanel(
                        controller, onCancel = ::cancelAndSwitchBack, hostActive = runtime.hostMemory.active,
                        recent = runtime.recentSegments.segments, onInsertRecent = ::insertRecent,
                    )
                }
            }
        }
    }

    override fun onEvaluateFullscreenMode() = false

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        val coordinator = runtime.coordinator
        val passwordField = info != null && PasswordFields.isPassword(info.inputType)
        // A running (or retryable) dictation is never restarted: the panel just shows its live state.
        if (coordinator.isActive()) {
            needsPermission.value = false
            // Never keep recording while a password field has focus: stop now. The text is transcribed and,
            // because the field is a password field, goes to the clipboard instead (see sink.commit).
            if (passwordField && controller.session.state.value == SessionState.Recording) controller.stop()
            passwordBlocked.value = passwordField
            return
        }
        // Owner decision: never record for a password field. Show a short note; Cancel goes back to the previous keyboard.
        if (passwordField) {
            passwordBlocked.value = true
            needsPermission.value = false
            return
        }
        passwordBlocked.value = false
        if (!controller.hasMicPermission()) {
            needsPermission.value = true
            return
        }
        needsPermission.value = false
        DictationSession.invalidConfig(controller.prefs.sessionConfig())?.let { message ->
            coordinator.onPanelShown(info?.let {
                FieldTarget(it.packageName, it.fieldId, it.inputType, it.imeOptions, it.hintText?.toString())
            }) {
                controller.session.reset()
                controller.session.failToStart(message)
                coordinator.startHandled()
            }
            return
        }
        val supported = LanguageResolver.parseSupported(controller.prefs.followLanguages)
        val lang = LanguageResolver.resolve(
            previousImeTag = AndroidLanguageSource.previousImeTag(this),
            hintTags = AndroidLanguageSource.hintTags(info),
            lastUsed = controller.prefs.lastLanguage,
            languageSetting = controller.prefs.language,
            supported = supported,
            follow = controller.prefs.followKeyboard,
        )
        coordinator.onPanelShown(info?.let { FieldTarget(it.packageName, it.fieldId, it.inputType, it.imeOptions, it.hintText?.toString()) }) {
            controller.prefs.rememberLanguage(lang)
            whenPanelOnScreen {
                selector.start(lang) { e ->
                    // Even the last resort failed; the exception is in the diagnostics.
                    controller.session.failToStart(UiText.Res(R.string.cannot_start_recording_detail, listOf(e.javaClass.simpleName)))
                    coordinator.startHandled()
                }
            }
        }
    }

    /**
     * Runs [start] once the keyboard is really on the screen.
     *
     * Android only gives a foreground service the microphone when the app has a visible window at that
     * moment. onStartInputView comes before the window's first frame, so a service started from there was
     * refused, and the recording then ended as soon as the keyboard was closed. [RetryingHost] covers the
     * short time the system needs after the frame.
     */
    private fun whenPanelOnScreen(start: () -> Unit) {
        val decor = window?.window?.decorView
        if (decor == null) { start(); return }
        var pending = true
        val once = Runnable { if (pending) { pending = false; start() } }
        decor.postDelayed(once, PANEL_TIMEOUT_MS) // never let a missing frame block a dictation
        decor.postOnAnimation {
            // The system marks the window visible when it has shown the frame, just after it was drawn.
            decor.postOnAnimation { decor.postDelayed(once, PANEL_SHOWN_MS) }
            decor.invalidate()
        }
    }

    // Deliberately no onFinishInputView/onFinishInput handling: hiding the window (tap elsewhere,
    // screen off) must not end a recording. Only Stoppa, Avbryt, silence and max length do.

    override fun onDestroy() {
        // Without the IME the result goes to the clipboard. A recording hosted here is stopped and transcribed.
        imeHosts.onImeDestroy()
        if (runtime.coordinator.sink === sink) runtime.coordinator.sink = null
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        store.clear()
        super.onDestroy()
    }

    private fun resultNote(r: DictationResult): String? {
        val parts = ArrayList<String>()
        if (controller.prefs.showTimings) r.timings?.let { t ->
            val bits = listOfNotNull(
                t.asrMs?.let { getString(R.string.timing_asr, it) },
                t.proofMs?.takeIf { r.proofreadApplied }?.let { getString(R.string.timing_proof, it) },
                t.totalMs?.let { getString(R.string.timing_total, it) },
            )
            if (bits.isNotEmpty()) parts += bits.joinToString(" · ")
        }
        if (r.warning != null && !r.proofreadApplied) {
            parts.add(0, getString(R.string.proofread_failed, r.warning))
        }
        r.notice?.let { parts.add(0, it.resolve(this)) }
        return parts.takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    /** Inserts an earlier segment at the cursor instead of a new dictation, then hands the keyboard back. */
    private fun insertRecent(text: String) {
        controller.cancel()
        val ic = currentInputConnection
        if (ic == null) { copySegment(this, text); switchBack(); return }
        val toInsert = TextInsertion.prepare(text, ic.getTextBeforeCursor(4, 0))
        if (toInsert.isNotEmpty()) {
            var inserted = false
            ic.beginBatchEdit()
            try {
                inserted = ic.commitText(toInsert, 1)
            } finally {
                ic.endBatchEdit()
            }
            // Same feedback as a dictation that could not be inserted: the text goes to the clipboard.
            if (!inserted) runtime.copyForPaste(text)
        }
        switchBack()
    }

    private fun cancelAndSwitchBack() {
        controller.cancel() // the foreground service notices Idle and ends itself
        switchBack()
    }

    private fun switchBack() {
        val ok = try { switchToPreviousInputMethod() } catch (e: Exception) { false }
        if (!ok) {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
        }
    }

    private fun openPermissionSettings() {
        startActivity(
            Intent(this, SettingsActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(SettingsActivity.EXTRA_REQUEST_MIC, true)
        )
        requestHideSelf(0)
    }
}

private const val PANEL_SHOWN_MS = 60L
private const val PANEL_TIMEOUT_MS = 700L

@androidx.compose.runtime.Composable
private fun PermissionPanel(onOpen: () -> Unit, onCancel: () -> Unit) {
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().height(260.dp).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.permission_panel), style = MaterialTheme.typography.bodyLarge)
            Button(onClick = onOpen) { Text(stringResource(R.string.open_settings)) }
            TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
        }
    }
}

@androidx.compose.runtime.Composable
private fun PasswordBlockedPanel(onCancel: () -> Unit) {
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().height(260.dp).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.password_field_blocked), style = MaterialTheme.typography.bodyLarge)
            TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
        }
    }
}
