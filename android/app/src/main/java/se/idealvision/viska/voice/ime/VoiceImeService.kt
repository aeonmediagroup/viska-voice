package se.idealvision.viska.voice.ime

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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import se.idealvision.viska.voice.lang.AndroidLanguageSource
import se.idealvision.viska.voice.lang.LanguageResolver
import se.idealvision.viska.voice.net.DictationResult
import se.idealvision.viska.voice.session.DictationController
import se.idealvision.viska.voice.session.SessionState
import se.idealvision.viska.voice.settings.SettingsActivity
import se.idealvision.viska.voice.text.TextInsertion
import se.idealvision.viska.voice.ui.DictationPanel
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

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var controller: DictationController
    private val needsPermission = MutableStateFlow(false)
    private var sessionField: Pair<String?, Int>? = null

    override fun onCreate() {
        super.onCreate()
        savedStateController.performAttach()
        savedStateController.performRestore(null)
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
        controller = DictationController(this, scope)
        scope.launch {
            controller.session.state.collect { s -> if (s is SessionState.Done) onResult(s.result) }
        }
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
                    if (noPerm) PermissionPanel(onOpen = ::openPermissionSettings, onCancel = ::switchBack)
                    else DictationPanel(controller, onCancel = ::cancelAndSwitchBack)
                }
            }
        }
    }

    override fun onEvaluateFullscreenMode() = false

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        val field = info?.let { it.packageName to it.fieldId }
        if (restarting && controller.isBusy()) return
        // View re-shown while a hidden-view transcription is pending in this same field: keep waiting.
        if (controller.session.state.value == SessionState.Transcribing && field == sessionField) return
        if (!controller.hasMicPermission()) {
            needsPermission.value = true
            return
        }
        needsPermission.value = false
        sessionField = field
        val lang = LanguageResolver.resolve(
            previousImeTag = AndroidLanguageSource.previousImeTag(this),
            hintTags = AndroidLanguageSource.hintTags(info),
            defaultLang = controller.prefs.language,
            supported = LanguageResolver.parseSupported(controller.prefs.followLanguages),
            follow = controller.prefs.followKeyboard,
        )
        controller.begin { it.copy(lang = lang) }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        // Only the view was hidden while transcribing: keep going, result is committed if the field is unchanged.
        if (!finishingInput && controller.session.state.value == SessionState.Transcribing) return
        controller.cancel()
    }

    override fun onDestroy() {
        controller.cancel()
        scope.cancel()
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        store.clear()
        super.onDestroy()
    }

    private fun onResult(r: DictationResult) {
        val ic = currentInputConnection
        val cur = currentInputEditorInfo?.let { it.packageName to it.fieldId }
        val sameField = cur != null && cur == sessionField
        if (ic != null && sameField && r.text.isNotBlank()) {
            val toInsert = TextInsertion.prepare(r.text, ic.getTextBeforeCursor(4, 0))
            if (toInsert.isNotEmpty()) {
                ic.beginBatchEdit()
                ic.commitText(toInsert, 1)
                ic.endBatchEdit()
            }
        }
        val note = resultNote(r)
        controller.session.reset()
        controller.end()
        if (note != null) Toast.makeText(applicationContext, note, Toast.LENGTH_SHORT).show()
        switchBack()
    }

    private fun resultNote(r: DictationResult): String? {
        val parts = ArrayList<String>()
        if (controller.prefs.showTimings) r.timings?.let { t ->
            val bits = listOfNotNull(
                t.asrMs?.let { "tolkning $it ms" },
                t.proofMs?.takeIf { r.proofreadApplied }?.let { "korrektur $it ms" },
                t.totalMs?.let { "totalt $it ms" },
            )
            if (bits.isNotEmpty()) parts += bits.joinToString(" · ")
        }
        if (r.warning != null && !r.proofreadApplied) {
            parts.add(0, "Korrekturen misslyckades (${r.warning}) – råtext infogad")
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    private fun cancelAndSwitchBack() {
        controller.cancel()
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

@androidx.compose.runtime.Composable
private fun PermissionPanel(onOpen: () -> Unit, onCancel: () -> Unit) {
    Surface(Modifier.fillMaxWidth().height(260.dp), color = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier.padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Viska Voice saknar tillstånd att använda mikrofonen.", style = MaterialTheme.typography.bodyLarge)
            Button(onClick = onOpen) { Text("Öppna inställningar") }
            TextButton(onClick = onCancel) { Text("Avbryt") }
        }
    }
}
