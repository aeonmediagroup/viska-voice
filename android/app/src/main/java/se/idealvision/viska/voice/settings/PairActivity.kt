package se.idealvision.viska.voice.settings

import se.idealvision.viska.voice.R
import androidx.compose.ui.res.stringResource
import se.idealvision.viska.voice.ui.UiText
import se.idealvision.viska.voice.ui.resolve
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import se.idealvision.viska.voice.net.PairingLink
import se.idealvision.viska.voice.ui.ViskaTheme

/**
 * Opened by `viska-voice://pair?url=…&token=…` (QR code from Viska Desktop in host mode, scanned with
 * the camera app) or from the "Klistra in parkopplingslänk" button in Settings. Shows a confirmation
 * screen, saves on confirm and reports the connection test. The token is never logged or displayed.
 */
class PairActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val link = PairingLink.parse(intent?.dataString)
        val prefs = ViskaPrefs(this)
        setContent {
            ViskaTheme {
                if (link == null) {
                    Message(stringResource(R.string.pair_invalid)) { finish() }
                } else {
                    PairScreen(link, prefs) { finish() }
                }
            }
        }
    }
}

@Composable
private fun Message(text: String, onClose: () -> Unit) {
    Scaffold { pad ->
        Column(Modifier.padding(pad).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.pair_title), style = MaterialTheme.typography.headlineMedium)
            Text(text)
            Button(onClick = onClose) { Text(stringResource(R.string.close)) }
        }
    }
}

@Composable
private fun PairScreen(link: PairingLink, prefs: ViskaPrefs, onClose: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    // Re-pairing the same address replaces that server; a new address is added next to the others.
    var replaceActive by remember { mutableStateOf(prefs.activeServer?.url == link.url) }
    var label by remember {
        mutableStateOf(if (link.pin.isNotEmpty() && link.host.all { it.isDigit() || it == '.' }) ctx.getString(R.string.local_network_label) else link.defaultLabel)
    }
    var busy by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    val results = remember { mutableStateListOf<UiText>() }

    Scaffold { pad ->
        Column(
            Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.pair_title), style = MaterialTheme.typography.headlineMedium)
            Text(stringResource(R.string.pair_host_question, link.host), style = MaterialTheme.typography.titleMedium)
            Text(link.url, style = MaterialTheme.typography.bodyMedium)
            if (link.pin.isNotEmpty()) {
                Text(stringResource(R.string.pair_local_network), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            }
            if (!done) {
                if (prefs.activeServer != null) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = replaceActive, onClick = { replaceActive = true })
                    Text(stringResource(R.string.replace_server))
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = !replaceActive, onClick = { replaceActive = false })
                    Text(stringResource(R.string.add_new_server))
                }
                OutlinedTextField(
                    value = label, onValueChange = { label = it }, singleLine = true,
                    label = { Text(stringResource(R.string.name)) }, modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = !busy,
                        onClick = {
                            busy = true
                            val (updated, index) = PairingLink.apply(prefs.servers, prefs.activeServerIndex, link, label, replaceActive)
                            prefs.saveServers(updated)
                            prefs.setActive(index)
                            val server = updated[index]
                            scope.launch {
                                results.addAll(testConnection(server))
                                busy = false
                                done = true
                            }
                        },
                    ) { Text(if (busy) stringResource(R.string.testing) else stringResource(R.string.pair)) }
                    OutlinedButton(enabled = !busy, onClick = onClose) { Text(stringResource(R.string.cancel)) }
                }
            } else {
                Text(stringResource(R.string.pair_complete), style = MaterialTheme.typography.titleSmall)
                results.forEach { Text(it.resolve(ctx)) }
                Button(onClick = onClose) { Text(stringResource(R.string.done_button)) }
            }
        }
    }
}
