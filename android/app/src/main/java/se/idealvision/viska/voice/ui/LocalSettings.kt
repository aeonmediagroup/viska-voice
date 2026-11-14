package se.idealvision.viska.voice.ui

import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import se.idealvision.viska.voice.R
import se.idealvision.viska.voice.local.DownloadState
import se.idealvision.viska.voice.local.ModelDownloads
import se.idealvision.viska.voice.settings.ViskaPrefs

/** Speech models offered per language group: (model id, recommended?). */
val SWEDISH_MODELS = listOf("kb-whisper-small-ggml-q5" to true, "kb-whisper-base-ggml-q5" to false)
val OTHER_MODELS = listOf("whisper-small-ggml-q5" to true, "whisper-base-ggml-q5" to false)

/** "With a server" / "On this phone", with a one-line explanation of the selected choice. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EngineModeChooser(mode: String, onChange: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            val modes = listOf("server" to stringResource(R.string.engine_server), "device" to stringResource(R.string.engine_device))
            modes.forEachIndexed { i, (value, label) ->
                SegmentedButton(
                    selected = mode == value, onClick = { onChange(value) },
                    shape = SegmentedButtonDefaults.itemShape(i, modes.size),
                ) { Text(label) }
            }
        }
        Text(
            stringResource(if (mode == "device") R.string.engine_device_desc else R.string.engine_server_desc),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/**
 * The two language groups with their models. Selecting a model makes it the one used for that
 * group; downloading continues in the background when the screen closes.
 */
@Composable
fun SpeechModels(prefs: ViskaPrefs, deviceMode: Boolean) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) {
        ModelDownloads.refresh(ctx, (SWEDISH_MODELS + OTHER_MODELS).map { it.first } + ModelDownloads.VAD_ID)
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(if (deviceMode) R.string.speech_model_help_device else R.string.speech_model_help_server),
            style = MaterialTheme.typography.bodySmall,
        )
        ModelGroup(stringResource(R.string.swedish), "sv", SWEDISH_MODELS, prefs)
        ModelGroup(stringResource(R.string.model_for_other), "other", OTHER_MODELS, prefs)
        Text(stringResource(R.string.model_wifi_hint), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ModelGroup(title: String, lang: String, models: List<Pair<String, Boolean>>, prefs: ViskaPrefs) {
    var selected by remember { mutableStateOf(prefs.localModelFor(lang)) }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            models.forEach { (id, recommended) ->
                ModelRow(id, recommended, selected == id) { selected = id; prefs.setLocalModelFor(lang, id) }
            }
        }
    }
}

@Composable
fun ModelRow(id: String, recommended: Boolean, selected: Boolean, showRadio: Boolean = true, onSelect: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { ModelDownloads.store(ctx) }
    val model = remember(id) { store.catalog.get(id) }
    val state by remember(id) { ModelDownloads.state(ctx, id) }.collectAsState()
    val size = Formatter.formatShortFileSize(ctx, model.sizeBytes)
    val indent = if (showRadio) 48.dp else 0.dp
    Column(Modifier.fillMaxWidth().clickable(onClick = onSelect)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (showRadio) RadioButton(selected = selected, onClick = onSelect)
            Column(Modifier.weight(1f)) {
                Text(model.name.substringBefore(" ("), style = MaterialTheme.typography.bodyLarge)
                Text(
                    stringResource(if (recommended) R.string.model_recommended else R.string.model_faster) + " · " + size,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            when (val s = state) {
                DownloadState.Installed -> TextButton(onClick = { ModelDownloads.delete(ctx, id) }) {
                    Text(stringResource(R.string.model_delete), color = MaterialTheme.colorScheme.error)
                }
                is DownloadState.Progress -> TextButton(onClick = { ModelDownloads.cancel(ctx, id) }) {
                    Text(stringResource(R.string.cancel))
                }
                else -> OutlinedButton(onClick = { onSelect(); ModelDownloads.start(ctx, id) }) {
                    Text(stringResource(R.string.model_download))
                }
            }
        }
        when (val s = state) {
            is DownloadState.Progress -> {
                val fraction = if (s.total > 0) s.bytes.toFloat() / s.total else 0f
                LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth().padding(start = indent))
                Text(stringResource(R.string.model_downloading, (fraction * 100).toInt()),
                    style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(start = indent))
            }
            DownloadState.Installed -> Text(stringResource(R.string.model_installed),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = indent))
            is DownloadState.Failed -> Text(stringResource(R.string.model_failed, s.reason),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(start = indent))
            DownloadState.Idle -> Unit
        }
    }
}

/** The user's own Ollama Cloud key for proofreading on the phone; never shown again once saved. */
@Composable
fun CloudKeyEditor(prefs: ViskaPrefs) {
    val ctx = LocalContext.current
    var saved by remember { mutableStateOf(prefs.hasOllamaKey) }
    var draft by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.cloud_key_desc), style = MaterialTheme.typography.bodySmall)
        if (saved) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.cloud_key_saved), Modifier.weight(1f), color = MaterialTheme.colorScheme.primary)
                TextButton(onClick = { prefs.clearOllamaKey(); saved = false }) {
                    Text(stringResource(R.string.cloud_key_remove), color = MaterialTheme.colorScheme.error)
                }
            }
        } else {
            OutlinedTextField(
                value = draft, onValueChange = { draft = it.trim() }, singleLine = true,
                label = { Text(stringResource(R.string.cloud_key_label)) },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(enabled = draft.isNotBlank(), onClick = { prefs.setOllamaKey(draft); draft = ""; saved = true }) {
                    Text(stringResource(R.string.cloud_key_save))
                }
                TextButton(onClick = {
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://ollama.com/settings/keys")))
                }) { Text(stringResource(R.string.cloud_key_get)) }
            }
        }
    }
}

/** A highlighted choice card used by the start guide. */
@Composable
fun ChoiceCard(selected: Boolean, title: String, text: String, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = if (selected) colors.secondaryContainer else colors.surfaceVariant),
        border = if (selected) BorderStroke(2.dp, colors.primary) else null,
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = selected, onClick = onClick)
            Column(Modifier.weight(1f).padding(start = 4.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(text, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
        }
    }
}
