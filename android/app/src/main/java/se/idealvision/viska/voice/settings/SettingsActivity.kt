package se.idealvision.viska.voice.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import se.idealvision.viska.voice.lang.LanguageResolver
import se.idealvision.viska.voice.session.DictationLimits
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import se.idealvision.viska.voice.net.HealthChecker
import se.idealvision.viska.voice.net.PairingLink
import se.idealvision.viska.voice.net.ProofreadMode
import se.idealvision.viska.voice.net.Protocol
import se.idealvision.viska.voice.net.ServerConfig
import se.idealvision.viska.voice.ui.ViskaTheme

class SettingsActivity : ComponentActivity() {
    private lateinit var micState: androidx.compose.runtime.MutableState<Boolean>
    private lateinit var notifState: androidx.compose.runtime.MutableState<Boolean>
    private val reload = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = ViskaPrefs(this)
        val autoRequest = intent.getBooleanExtra(EXTRA_REQUEST_MIC, false)
        setContent {
            ViskaTheme {
                micState = remember { mutableStateOf(hasMic()) }
                notifState = remember { mutableStateOf(hasNotif()) }
                val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { notifState.value = it }
                // Notifications (API 33+) are needed for the Stoppa/Avbryt notification during background
                // recording; dictation still works if they are denied, just without the notification.
                val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
                    micState.value = it
                    if (it && !notifState.value) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                LaunchedEffect(Unit) { if (autoRequest && !micState.value) launcher.launch(Manifest.permission.RECORD_AUDIO) }
                key(reload.intValue) {
                    SettingsScreen(
                        prefs, micState.value, notifState.value,
                        requestMic = { launcher.launch(Manifest.permission.RECORD_AUDIO) },
                        requestNotif = { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::micState.isInitialized) micState.value = hasMic()
        if (::notifState.isInitialized) notifState.value = hasNotif()
        reload.intValue++ // pick up servers/token saved by PairActivity
    }

    private fun hasMic() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun hasNotif() = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    companion object {
        const val EXTRA_REQUEST_MIC = "request_mic"
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun SettingsScreen(
    prefs: ViskaPrefs, micGranted: Boolean, notifGranted: Boolean,
    requestMic: () -> Unit, requestNotif: () -> Unit,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val servers = remember { mutableStateListOf<ServerConfig>().apply { addAll(prefs.servers) } }
    var token by remember { mutableStateOf(prefs.token) }
    var lang by remember { mutableStateOf(prefs.language) }
    var follow by remember { mutableStateOf(prefs.followKeyboard) }
    var followLangs by remember { mutableStateOf(LanguageResolver.parseSupported(prefs.followLanguages)) }
    var proof by remember { mutableStateOf(prefs.proofread) }
    var proofPrompt by remember { mutableStateOf(prefs.proofreadPrompt) }
    var showTimings by remember { mutableStateOf(prefs.showTimings) }
    var silence by remember { mutableStateOf(prefs.silenceSeconds) }
    var maxMinutes by remember { mutableStateOf(prefs.maxMinutes) }
    val results = remember { mutableStateListOf<String>() }
    var testing by remember { mutableStateOf(false) }

    fun saveServers() { prefs.servers = servers.toList() }
    val scanQr = { ctx.startActivity(Intent(ctx, se.idealvision.viska.voice.scan.ScanActivity::class.java)) }
    val pasteLink = {
        val clip = ctx.getSystemService(android.content.ClipboardManager::class.java)
            ?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString()
        if (PairingLink.parse(clip) == null) {
            android.widget.Toast.makeText(ctx, "Urklipp innehåller ingen giltig parkopplingslänk", android.widget.Toast.LENGTH_LONG).show()
        } else {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(clip!!.trim()), ctx, PairActivity::class.java))
        }
    }

    Scaffold { pad ->
        Column(
            Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Viska Voice", style = MaterialTheme.typography.headlineMedium)

            // ---- Setup guide ----
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Installationsguide", style = MaterialTheme.typography.titleMedium)
                    Text("1. Ge Viska Voice tillstånd att använda mikrofonen.")
                    Button(onClick = requestMic, enabled = !micGranted) {
                        Text(if (micGranted) "Mikrofon: tillåten" else "Ge mikrofontillstånd")
                    }
                    if (Build.VERSION.SDK_INT >= 33) {
                        Text("Tillåt notiser så att du kan stoppa eller avbryta en pågående inspelning från notisen.")
                        Button(onClick = requestNotif, enabled = !notifGranted) {
                            Text(if (notifGranted) "Notiser: tillåtna" else "Ge notistillstånd")
                        }
                    }
                    Text("2. Aktivera Viska Voice som inmatningsmetod.")
                    Button(onClick = { ctx.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }) {
                        Text("Öppna tangentbordsinställningar")
                    }
                    Text("Parkoppla med din dator: skanna QR-koden i Viska på datorn.")
                    Button(onClick = { ctx.startActivity(Intent(ctx, se.idealvision.viska.voice.scan.ScanActivity::class.java)) }) {
                        Text("Skanna QR-kod")
                    }
                    Text(
                        "3. Öppna FUTO Keyboards inställningar → Röstinmatning och slå på " +
                            "\"Disable built-in voice input\". Stäng av andra röstinmatningar, t.ex. " +
                            "FUTO Voice Input, eftersom FUTO väljer den första röstmetoden den hittar."
                    )
                }
            }

            // ---- Servers ----
            Text("Servrar (provas uppifrån och ned)", style = MaterialTheme.typography.titleMedium)
            if (servers.isEmpty()) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Parkoppla med din Viska-värd", style = MaterialTheme.typography.titleMedium)
                        Text("Öppna Viska Desktop på din dator, slå på värdläget och skanna QR-koden.")
                        Button(onClick = scanQr) { Text("Skanna QR-kod") }
                        OutlinedButton(onClick = pasteLink) { Text("Klistra in länk") }
                    }
                }
            }
            servers.forEachIndexed { i, s ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = s.enabled, onCheckedChange = { servers[i] = s.copy(enabled = it); saveServers() })
                            OutlinedTextField(
                                value = s.label, singleLine = true, label = { Text("Namn") },
                                onValueChange = { servers[i] = s.copy(label = it); saveServers() },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        OutlinedTextField(
                            value = s.url, singleLine = true, label = { Text("Adress (wss://…)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            onValueChange = { servers[i] = s.copy(url = it.trim()); saveServers() },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row {
                            TextButton(enabled = i > 0, onClick = { servers.add(i - 1, servers.removeAt(i)); saveServers() }) { Text("Upp") }
                            TextButton(enabled = i < servers.lastIndex, onClick = { servers.add(i + 1, servers.removeAt(i)); saveServers() }) { Text("Ned") }
                            TextButton(onClick = { servers.removeAt(i); saveServers() }) { Text("Ta bort") }
                        }
                    }
                }
            }
            OutlinedButton(onClick = { servers.add(ServerConfig("", "wss://", true)); saveServers() }) { Text("Lägg till server") }
            if (servers.isNotEmpty()) {
                OutlinedButton(onClick = pasteLink) { Text("Klistra in parkopplingslänk") }
                OutlinedButton(onClick = scanQr) { Text("Skanna QR-kod") }
            }

            OutlinedTextField(
                value = token, onValueChange = { token = it; prefs.token = it },
                label = { Text("Token") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                supportingText = { Text("Sparas i klartext i appens privata lagring.") },
                modifier = Modifier.fillMaxWidth(),
            )

            HorizontalDivider()
            Text("Språk", style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    LanguageResolver.SETTING_LAST to "Senast använda (rekommenderas)",
                    "sv" to "Svenska", "en" to "Engelska", "auto" to "Auto",
                ).forEach { (code, name) ->
                    FilterChip(selected = lang == code, onClick = { lang = code; prefs.language = code }, label = { Text(name) })
                }
            }
            Text(
                "Varje diktering börjar på det språk du använde sist, om inte tangentbordet uppger sitt språk " +
                    "och \"Följ tangentbordets språk\" är på. Språkchipen i inspelningspanelen sparar ditt val.",
                style = MaterialTheme.typography.bodySmall,
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Följ tangentbordets språk", Modifier.weight(1f))
                Switch(checked = follow, onCheckedChange = { follow = it; prefs.followKeyboard = it })
            }
            Text("Språk som följer tangentbordet", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("sv" to "Svenska", "en" to "Engelska").forEach { (code, name) ->
                    FilterChip(
                        selected = code in followLangs, enabled = follow,
                        onClick = {
                            val next = if (code in followLangs) followLangs - code else (followLangs + code).sortedBy { LanguageResolver.ALL.indexOf(it) }
                            if (next.isNotEmpty()) { followLangs = next; prefs.followLanguages = next.joinToString(",") }
                        },
                        label = { Text(name) },
                    )
                }
            }

            Text("Standardläge", style = MaterialTheme.typography.titleMedium)
            SingleChoiceSegmentedButtonRow {
                val modes = listOf(ProofreadMode.OFF to "Rå", ProofreadMode.INTUITIVE to "Intuitiv")
                modes.forEachIndexed { i, (m, name) ->
                    SegmentedButton(
                        selected = proof == m, onClick = { proof = m; prefs.proofread = m },
                        shape = SegmentedButtonDefaults.itemShape(i, modes.size),
                    ) { Text(name) }
                }
            }

            Text("Egen korrekturprompt", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = proofPrompt,
                onValueChange = {
                    proofPrompt = it.take(Protocol.MAX_PROMPT_CHARS)
                    prefs.proofreadPrompt = proofPrompt
                },
                modifier = Modifier.fillMaxWidth(),
                minLines = 3, maxLines = 8,
                placeholder = { Text("Tomt: värdens egen prompt används") },
                supportingText = {
                    Text(
                        "Ersätter instruktionerna för intuitiv korrekturläsning när värden stöder det. " +
                            "Lämna tomt för att använda värdens standard. ${proofPrompt.length}/${Protocol.MAX_PROMPT_CHARS}"
                    )
                },
            )

            Text("Stoppa efter tystnad", style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DictationLimits.SILENCE_OPTIONS.forEach { sec ->
                    FilterChip(
                        selected = silence == sec,
                        onClick = { silence = sec; prefs.silenceSeconds = sec },
                        label = { Text(if (sec == 0) "Av" else "$sec s") },
                    )
                }
            }

            Text("Maxlängd för en diktering", style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DictationLimits.MAX_MINUTES_OPTIONS.forEach { min ->
                    FilterChip(
                        selected = maxMinutes == min,
                        onClick = { maxMinutes = min; prefs.maxMinutes = min },
                        label = { Text("$min min") },
                    )
                }
            }
            Text(
                "När tiden är slut stoppas inspelningen och tolkas som om du tryckt Stoppa. Längsta möjliga är 10 minuter (värdens gräns).",
                style = MaterialTheme.typography.bodySmall,
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Visa tider efter diktering", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                androidx.compose.material3.Switch(checked = showTimings, onCheckedChange = { showTimings = it; prefs.showTimings = it })
            }

            HorizontalDivider()
            Text("Diagnostik", style = MaterialTheme.typography.titleMedium)
            Text(
                "Visar hur inspelningen startades på den här enheten. Innehåller enhetsmodell och felmeddelanden, " +
                    "aldrig token, servrar eller dikterad text.",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                remember { se.idealvision.viska.voice.diag.AppDiagnostics.report(ctx) },
                style = MaterialTheme.typography.bodySmall,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
            )
            OutlinedButton(onClick = { se.idealvision.viska.voice.ui.copyDiagnostics(ctx) }) { Text("Kopiera diagnostik") }

            HorizontalDivider()
            Text(LegalText.PRIVACY_TITLE, style = MaterialTheme.typography.titleMedium)
            Text(LegalText.PRIVACY)
            OutlinedButton(onClick = { ctx.startActivity(Intent(ctx, AboutActivity::class.java)) }) {
                Text("Om appen / Licenser")
            }

            HorizontalDivider()
            Button(
                enabled = !testing,
                onClick = {
                    testing = true; results.clear()
                    scope.launch {
                        val hc = HealthChecker()
                        for (s in servers.filter { it.url.isNotBlank() }) {
                            results.addAll(testConnection(s, prefs.token, hc))
                        }
                        if (results.isEmpty()) results.add("Inga servrar att testa")
                        testing = false
                    }
                },
            ) { Text(if (testing) "Testar…" else "Testa anslutning") }
            results.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}
