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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.CardDefaults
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
import androidx.compose.material3.RadioButton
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
import se.idealvision.viska.voice.net.UpdateChecker
import se.idealvision.viska.voice.net.UpdateResult
import se.idealvision.viska.voice.BuildConfig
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
    val servers = remember { mutableStateListOf<ServerConfig>().apply { addAll(prefs.servers) } }
    var activeIndex by remember { mutableIntStateOf(prefs.activeServerIndex) }
    var lang by remember { mutableStateOf(prefs.language) }
    var follow by remember { mutableStateOf(prefs.followKeyboard) }
    var followLangs by remember { mutableStateOf(LanguageResolver.parseSupported(prefs.followLanguages)) }
    var proof by remember { mutableStateOf(prefs.proofread) }
    var proofPrompt by remember { mutableStateOf(prefs.proofreadPrompt) }
    var progressive by remember { mutableStateOf(prefs.progressive) }
    var showPartials by remember { mutableStateOf(prefs.showPartials) }
    var updateResult by remember { mutableStateOf<UpdateResult?>(null) }
    var checkingUpdate by remember { mutableStateOf(false) }
    val updateScope = rememberCoroutineScope()
    val updateChecker = remember { UpdateChecker() }
    var showTimings by remember { mutableStateOf(prefs.showTimings) }
    var silence by remember { mutableStateOf(prefs.silenceSeconds) }
    var maxMinutes by remember { mutableStateOf(prefs.maxMinutes) }
    var cardGeneration by remember { mutableIntStateOf(0) }
    var showDiagnostics by remember { mutableStateOf(false) }

    fun saveServers() { prefs.saveServers(servers.toList()); activeIndex = prefs.activeServerIndex }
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

            // ---- Servers: one selected server, each with its own token ----
            Text("Server", style = MaterialTheme.typography.titleMedium)
            if (servers.isEmpty()) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Parkoppla med din Viska-värd", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Slå på värdläget i Viska på datorn, eller kör viska-server pair på din " +
                                "Viska Server. Skanna sedan QR-koden som visas."
                        )
                        Button(onClick = scanQr) { Text("Skanna QR-kod") }
                        OutlinedButton(onClick = pasteLink) { Text("Klistra in länk") }
                    }
                }
            }
            servers.forEachIndexed { i, s ->
                // Removing a server shifts the indices; a new generation resets each card's state.
                key(cardGeneration, i) {
                    ServerCard(
                        server = s, active = i == activeIndex,
                        startExpanded = s.url.isBlank() || s.token.isBlank(),
                        onSelect = { prefs.setActive(i); activeIndex = prefs.activeServerIndex },
                        onChange = { servers[i] = it; saveServers() },
                        onRemove = {
                            prefs.removeServer(i); servers.removeAt(i)
                            activeIndex = prefs.activeServerIndex; cardGeneration++
                        },
                    )
                }
            }
            OutlinedButton(onClick = {
                val index = prefs.addServer(ServerConfig("", ""))
                prefs.setActive(index); activeIndex = index
                servers.add(prefs.servers.last())
            }) { Text("Lägg till server") }
            Text(
                "Har du flera servrar, till exempel hemma och på jobbet? Lägg till dem här och välj vilken som används.",
                style = MaterialTheme.typography.bodySmall,
            )
            if (servers.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = scanQr) { Text("Skanna QR-kod") }
                    OutlinedButton(onClick = pasteLink) { Text("Klistra in länk") }
                }
            }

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

            Text("Medan du pratar", style = MaterialTheme.typography.titleMedium)
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Transkribera medan jag pratar", Modifier.weight(1f))
                    Switch(checked = progressive, onCheckedChange = { progressive = it; prefs.progressive = it })
                }
                Text(
                    "Värden börjar transkribera vid pauser medan du fortfarande pratar, så att väntan efteråt blir kort. Kräver att värden har funktionen påslagen.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Visa texten medan jag pratar", Modifier.weight(1f))
                    Switch(checked = showPartials, enabled = progressive,
                        onCheckedChange = { showPartials = it; prefs.showPartials = it })
                }
                Text("Visar det som hittills har transkriberats i inspelningspanelen.", style = MaterialTheme.typography.bodySmall)
            }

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
                "Teknisk information om hur inspelningen startades, för felsökning. Innehåller enhetsmodell " +
                    "och felmeddelanden, aldrig token, servrar eller dikterad text.",
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = { showDiagnostics = !showDiagnostics }) {
                Text(if (showDiagnostics) "Dölj diagnostik ▾" else "Visa diagnostik ▸")
            }
            if (showDiagnostics) {
                Text(
                    remember { se.idealvision.viska.voice.diag.AppDiagnostics.report(ctx) },
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                )
                OutlinedButton(onClick = { se.idealvision.viska.voice.ui.copyDiagnostics(ctx) }) { Text("Kopiera diagnostik") }
            }

            HorizontalDivider()
            Text(LegalText.PRIVACY_TITLE, style = MaterialTheme.typography.titleMedium)
            Text(LegalText.PRIVACY)
            OutlinedButton(onClick = { ctx.startActivity(Intent(ctx, AboutActivity::class.java)) }) {
                Text("Om appen / Licenser")
            }
            Text("Version ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = {
                checkingUpdate = true
                updateResult = null
                updateScope.launch {
                    updateResult = updateChecker.check(BuildConfig.VERSION_NAME)
                    checkingUpdate = false
                }
            }, enabled = !checkingUpdate) { Text(if (checkingUpdate) "Söker…" else "Sök efter uppdatering") }
            when (val result = updateResult) {
                UpdateResult.UpToDate -> Text("Du har den senaste versionen.")
                is UpdateResult.Available -> {
                    Text("Version ${result.version} finns att hämta.")
                    TextButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(result.url))) }) {
                        Text("Öppna nedladdningssidan")
                    }
                }
                is UpdateResult.Failed -> Text("Kunde inte söka efter uppdatering: ${result.message}")
                null -> Unit
            }

        }
    }
}

/**
 * One server: the header selects it ("Använd den här") and toggles the editor; the
 * address and its own token sit together, and the connection test reports in place.
 */
@Composable
private fun ServerCard(
    server: ServerConfig, active: Boolean, startExpanded: Boolean,
    onSelect: () -> Unit, onChange: (ServerConfig) -> Unit, onRemove: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(startExpanded) }
    var address by remember { mutableStateOf(server.url) }
    val addressInvalid = address.isNotBlank() && Protocol.displayUrl(address) == null
    var testing by remember { mutableStateOf(false) }
    val results = remember { mutableStateListOf<String>() }
    val colors = MaterialTheme.colorScheme
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (active) colors.secondaryContainer else colors.surfaceVariant,
        ),
        border = if (active) BorderStroke(2.dp, colors.primary) else null,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                Modifier.fillMaxWidth().clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = active, onClick = onSelect)
                Column(Modifier.weight(1f)) {
                    Text(
                        server.label.ifBlank { "Ny server" },
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        server.url.ifBlank { "Ingen adress än" },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                    Text(
                        when {
                            server.url.isBlank() -> "Ange adress och token"
                            server.token.isBlank() -> "Token saknas"
                            active -> "Används"
                            else -> "Tryck på cirkeln för att använda den här"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (server.url.isBlank() || server.token.isBlank()) colors.error else colors.primary,
                    )
                }
                Text(if (expanded) "▾" else "▸", style = MaterialTheme.typography.titleMedium)
            }
            if (expanded) {
                OutlinedTextField(
                    value = server.label, singleLine = true, label = { Text("Namn") },
                    placeholder = { Text("Till exempel Hemma") },
                    onValueChange = { onChange(server.copy(label = it)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = address, singleLine = true, label = { Text("Serveradress") },
                    placeholder = { Text("https://min-gpu.tailnet.ts.net") },
                    isError = addressInvalid,
                    supportingText = {
                        Text(
                            if (addressInvalid) "Adressen ska börja med https://. Viska Voice skickar bara tal över krypterade anslutningar."
                            else "Adressen till din Viska Server eller datorn som kör Viska som värd. " +
                                "Tailscale-namn och egna HTTPS-domäner fungerar."
                        )
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    onValueChange = {
                        address = it
                        val url = if (it.isBlank()) "" else Protocol.displayUrl(it)
                        if (url != null) onChange(server.copy(url = url))
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = server.token, singleLine = true, label = { Text("Token") },
                    onValueChange = { onChange(server.copy(token = it.trim())) },
                    visualTransformation = PasswordVisualTransformation(),
                    supportingText = {
                        Text("Visas av värden eller med viska-server pair. Sparas bara på den här telefonen.")
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        enabled = !testing && server.url.isNotBlank(),
                        onClick = {
                            testing = true; results.clear()
                            scope.launch {
                                results.addAll(testConnection(server, HealthChecker()))
                                testing = false
                            }
                        },
                    ) { Text(if (testing) "Testar…" else "Testa anslutning") }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onRemove) { Text("Ta bort", color = colors.error) }
                }
                results.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
}
