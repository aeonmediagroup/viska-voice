package se.idealvision.viska.voice.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import se.idealvision.viska.voice.R
import se.idealvision.viska.voice.net.PairingLink
import se.idealvision.viska.voice.net.ProofreadMode
import se.idealvision.viska.voice.scan.ScanActivity
import se.idealvision.viska.voice.ui.ChoiceCard
import se.idealvision.viska.voice.ui.CloudKeyEditor
import se.idealvision.viska.voice.ui.ModelRow
import se.idealvision.viska.voice.ui.ViskaTheme

/**
 * First-run guide: where speech becomes text (server or phone), the speech model or the
 * server connection, transcribing while speaking, proofreading, and the keyboard. Every
 * choice is a normal setting and can be changed later.
 */
class OnboardingActivity : ComponentActivity() {
    private val resumed = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val prefs = ViskaPrefs(this)
        setContent {
            ViskaTheme {
                OnboardingScreen(prefs, resumed.intValue, onFinish = {
                    prefs.onboardingDone = true
                    startActivity(Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
                    finish()
                })
            }
        }
    }

    // Pairing happens in PairActivity/ScanActivity; coming back re-reads the saved server.
    override fun onResume() { super.onResume(); resumed.intValue++ }
}

private enum class Step { WELCOME, ENGINE, SETUP, PROGRESSIVE, PROOFREAD, KEYBOARD, DONE }

@Composable
private fun OnboardingScreen(prefs: ViskaPrefs, resumed: Int, onFinish: () -> Unit) {
    val ctx = LocalContext.current
    var step by remember { mutableStateOf(Step.WELCOME) }
    var engine by remember { mutableStateOf(prefs.engineMode) }
    var progressive by remember { mutableStateOf(prefs.progressive && prefs.localProgressive) }
    var proofread by remember { mutableStateOf(prefs.proofread != ProofreadMode.OFF) }
    var micGranted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        micGranted = it
        if (it && Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    val steps = Step.entries
    val index = steps.indexOf(step)
    fun next() { if (index < steps.lastIndex) step = steps[index + 1] else onFinish() }
    fun back() { if (index > 0) step = steps[index - 1] }
    BackHandler(enabled = index > 0) { back() }

    Scaffold { pad ->
        Column(Modifier.padding(pad).fillMaxSize().navigationBarsPadding()) {
            if (step != Step.WELCOME) {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                    Text(stringResource(R.string.wizard_step, index, steps.size - 1),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(progress = { index / (steps.size - 1f) }, modifier = Modifier.fillMaxWidth())
                }
            }
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                when (step) {
                    Step.WELCOME -> {
                        Spacer(Modifier.height(48.dp))
                        Text(stringResource(R.string.wizard_welcome_title), style = MaterialTheme.typography.headlineMedium)
                        Text(stringResource(R.string.wizard_welcome_text), style = MaterialTheme.typography.bodyLarge)
                    }
                    Step.ENGINE -> {
                        Title(R.string.wizard_engine_title)
                        ChoiceCard(engine == "device", stringResource(R.string.engine_device), stringResource(R.string.engine_device_desc)) {
                            engine = "device"; prefs.engineMode = "device"
                        }
                        ChoiceCard(engine == "server", stringResource(R.string.engine_server), stringResource(R.string.engine_server_desc)) {
                            engine = "server"; prefs.engineMode = "server"
                        }
                    }
                    Step.SETUP -> if (engine == "device") {
                        Title(R.string.wizard_model_title)
                        Text(stringResource(R.string.wizard_model_text))
                        ModelRow(prefs.localModelFor("sv"), recommended = true, selected = true, showRadio = false) { }
                        Text(stringResource(R.string.wizard_model_other), style = MaterialTheme.typography.titleSmall)
                        ModelRow(prefs.localModelFor("en"), recommended = true, selected = true, showRadio = false) { }
                        Text(stringResource(R.string.wizard_model_background), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        Title(R.string.wizard_server_title)
                        Text(stringResource(R.string.setup_host))
                        // Re-read after returning from pairing (resumed changes).
                        val server = remember(resumed) { prefs.activeServer?.takeIf { it.url.isNotBlank() && it.token.isNotBlank() } }
                        if (server != null) {
                            Text(stringResource(R.string.wizard_server_connected, server.label.ifBlank { server.url }),
                                color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { ctx.startActivity(Intent(ctx, ScanActivity::class.java)) }) {
                                Text(stringResource(R.string.scan_qr))
                            }
                            OutlinedButton(onClick = { pastePairingLink(ctx) }) { Text(stringResource(R.string.paste_link)) }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(stringResource(R.string.wizard_backup_model), style = MaterialTheme.typography.titleSmall)
                        Text(stringResource(R.string.wizard_backup_model_text), style = MaterialTheme.typography.bodySmall)
                        ModelRow(prefs.localModelFor("sv"), recommended = true, selected = true, showRadio = false) { }
                    }
                    Step.PROGRESSIVE -> {
                        Title(R.string.wizard_progressive_title)
                        Text(stringResource(R.string.wizard_progressive_text))
                        SwitchRow(stringResource(R.string.progressive), progressive) {
                            progressive = it; prefs.progressive = it; prefs.localProgressive = it
                        }
                    }
                    Step.PROOFREAD -> {
                        Title(R.string.wizard_proofread_title)
                        Text(stringResource(R.string.wizard_proofread_text))
                        SwitchRow(stringResource(R.string.wizard_proofread_on), proofread) {
                            proofread = it; prefs.proofread = if (it) ProofreadMode.INTUITIVE else ProofreadMode.OFF
                        }
                        if (proofread) {
                            if (engine == "device") CloudKeyEditor(prefs)
                            else Text(stringResource(R.string.wizard_proofread_server_note), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Step.KEYBOARD -> {
                        Title(R.string.wizard_keyboard_title)
                        Text(stringResource(R.string.wizard_keyboard_text))
                        Button(onClick = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) }, enabled = !micGranted) {
                            Text(stringResource(if (micGranted) R.string.microphone_allowed else R.string.grant_microphone))
                        }
                        OutlinedButton(onClick = { ctx.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }) {
                            Text(stringResource(R.string.open_keyboard_settings))
                        }
                    }
                    Step.DONE -> {
                        Spacer(Modifier.height(32.dp))
                        Title(R.string.wizard_done_title)
                        Text(stringResource(R.string.wizard_done_text), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                when (step) {
                    Step.WELCOME -> TextButton(onClick = onFinish) { Text(stringResource(R.string.wizard_skip)) }
                    else -> TextButton(onClick = ::back) { Text(stringResource(R.string.wizard_back)) }
                }
                Spacer(Modifier.weight(1f))
                Button(onClick = ::next, modifier = Modifier.widthIn(min = 140.dp)) {
                    Text(stringResource(when (step) {
                        Step.WELCOME -> R.string.wizard_start
                        Step.DONE -> R.string.wizard_finish
                        else -> R.string.wizard_next
                    }))
                }
            }
        }
    }
}

@Composable
private fun Title(id: Int) = Text(stringResource(id), style = MaterialTheme.typography.headlineSmall)

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

private fun pastePairingLink(ctx: android.content.Context) {
    val clip = ctx.getSystemService(android.content.ClipboardManager::class.java)
        ?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString()
    if (PairingLink.parse(clip) == null) {
        android.widget.Toast.makeText(ctx, ctx.getString(R.string.clipboard_invalid), android.widget.Toast.LENGTH_LONG).show()
    } else {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(clip!!.trim()), ctx, PairActivity::class.java))
    }
}
