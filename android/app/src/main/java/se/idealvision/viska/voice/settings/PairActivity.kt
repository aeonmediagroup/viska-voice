package se.idealvision.viska.voice.settings

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
        val link = PairingLink.parse(intent?.dataString)
        val prefs = ViskaPrefs(this)
        setContent {
            ViskaTheme {
                if (link == null) {
                    Message("Ogiltig parkopplingslänk. Den ska börja med viska-voice://pair och innehålla en https-adress och en token.") { finish() }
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
            Text("Parkoppling", style = MaterialTheme.typography.headlineMedium)
            Text(text)
            Button(onClick = onClose) { Text("Stäng") }
        }
    }
}

@Composable
private fun PairScreen(link: PairingLink, prefs: ViskaPrefs, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var replaceFirst by remember { mutableStateOf(prefs.servers.isNotEmpty()) }
    var label by remember { mutableStateOf(link.defaultLabel) }
    var busy by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    val results = remember { mutableStateListOf<String>() }

    Scaffold { pad ->
        Column(
            Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Parkoppling", style = MaterialTheme.typography.headlineMedium)
            Text("Parkoppla med värd ${link.host}?", style = MaterialTheme.typography.titleMedium)
            Text(link.url, style = MaterialTheme.typography.bodyMedium)
            if (!done) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = replaceFirst, onClick = { replaceFirst = true })
                    Text("Ersätt första servern")
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = !replaceFirst, onClick = { replaceFirst = false })
                    Text("Lägg till som ny server")
                }
                OutlinedTextField(
                    value = label, onValueChange = { label = it }, singleLine = true,
                    label = { Text("Namn") }, modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "Den nya token ersätter den sparade token.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = !busy,
                        onClick = {
                            busy = true
                            val server = PairingLink.apply(emptyList(), link, label, false).first()
                            prefs.servers = PairingLink.apply(prefs.servers, link, label, replaceFirst)
                            prefs.token = link.token
                            scope.launch {
                                results.addAll(testConnection(server, link.token))
                                busy = false
                                done = true
                            }
                        },
                    ) { Text(if (busy) "Testar…" else "Parkoppla") }
                    OutlinedButton(enabled = !busy, onClick = onClose) { Text("Avbryt") }
                }
            } else {
                Text("Parkopplad. Anslutningstest:", style = MaterialTheme.typography.titleSmall)
                results.forEach { Text(it) }
                Button(onClick = onClose) { Text("Klar") }
            }
        }
    }
}
