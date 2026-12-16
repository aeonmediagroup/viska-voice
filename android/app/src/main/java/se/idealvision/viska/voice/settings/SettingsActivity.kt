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
import androidx.activity.enableEdgeToEdge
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
import se.idealvision.viska.voice.R
import androidx.compose.ui.res.stringResource
import se.idealvision.viska.voice.ui.resolve
import se.idealvision.viska.voice.BuildConfig
import se.idealvision.viska.voice.ui.ViskaTheme
import se.idealvision.viska.voice.ui.CloudKeyEditor
import se.idealvision.viska.voice.ui.EngineModeChooser
import se.idealvision.viska.voice.ui.SpeechModels

class SettingsActivity : ComponentActivity() {
    private lateinit var micState: androidx.compose.runtime.MutableState<Boolean>
    private lateinit var notifState: androidx.compose.runtime.MutableState<Boolean>
    private val reload = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val prefs = ViskaPrefs(this)
        val autoRequest = intent.getBooleanExtra(EXTRA_REQUEST_MIC, false)
        // New installs get the start guide once; phones that already use a server do not.
        if (savedInstanceState == null && !autoRequest && !prefs.onboardingDone && prefs.servers.isEmpty()) {
            startActivity(Intent(this, OnboardingActivity::class.java))
        }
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

/** Ask the system to add the Viska tile to Quick Settings (Android 13 and later). */
@androidx.annotation.RequiresApi(33)
private fun requestQuickTile(ctx: android.content.Context) {
    val manager = ctx.getSystemService(android.app.StatusBarManager::class.java) ?: return
    manager.requestAddTileService(
        android.content.ComponentName(ctx, se.idealvision.viska.voice.tile.QuickDictateTileService::class.java),
        ctx.getString(R.string.quick_tile_label),
        android.graphics.drawable.Icon.createWithResource(ctx, R.drawable.ic_stat_viska),
        ctx.mainExecutor,
    ) { }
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
    var progressive by remember { mutableStateOf(prefs.progressive && prefs.localProgressive) }
    var engineMode by remember { mutableStateOf(prefs.engineMode) }
    var fallbackAuto by remember { mutableStateOf(prefs.deviceFallbackAuto) }
    var serverFallback by remember { mutableStateOf(prefs.serverFallback) }
    val recentSegments = remember { se.idealvision.viska.voice.session.DictationRuntime.get(ctx).recentSegments }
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
            android.widget.Toast.makeText(ctx, ctx.getString(R.string.clipboard_invalid), android.widget.Toast.LENGTH_LONG).show()
        } else {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(clip!!.trim()), ctx, PairActivity::class.java))
        }
    }

    Scaffold { pad ->
        Column(
            Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)

            // ---- Setup guide ----
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.setup_guide), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.setup_microphone))
                    Button(onClick = requestMic, enabled = !micGranted) {
                        Text(if (micGranted) stringResource(R.string.microphone_allowed) else stringResource(R.string.grant_microphone))
                    }
                    if (Build.VERSION.SDK_INT >= 33) {
                        Text(stringResource(R.string.setup_notifications))
                        Button(onClick = requestNotif, enabled = !notifGranted) {
                            Text(if (notifGranted) stringResource(R.string.notifications_allowed) else stringResource(R.string.grant_notifications))
                        }
                    }
                    Text(stringResource(R.string.setup_input_method))
                    Button(onClick = { ctx.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }) {
                        Text(stringResource(R.string.open_keyboard_settings))
                    }
                    Text(stringResource(R.string.setup_pair))
                    Button(onClick = { ctx.startActivity(Intent(ctx, se.idealvision.viska.voice.scan.ScanActivity::class.java)) }) {
                        Text(stringResource(R.string.scan_qr))
                    }
                    Text(
                        stringResource(R.string.setup_futo)
                    )
                    Text(stringResource(R.string.setup_other_keyboard))
                    Text(stringResource(R.string.setup_quick_tile))
                    if (Build.VERSION.SDK_INT >= 33) {
                        OutlinedButton(onClick = { requestQuickTile(ctx) }) {
                            Text(stringResource(R.string.add_quick_tile))
                        }
                    }
                    TextButton(onClick = { ctx.startActivity(Intent(ctx, OnboardingActivity::class.java)) }) {
                        Text(stringResource(R.string.open_setup_wizard))
                    }
                }
            }

            // ---- Where speech becomes text: a server, or the phone itself ----
            Text(stringResource(R.string.transcription_heading), style = MaterialTheme.typography.titleMedium)
            EngineModeChooser(engineMode) { engineMode = it; prefs.engineMode = it }
            Text(stringResource(R.string.speech_model_heading), style = MaterialTheme.typography.titleMedium)
            SpeechModels(prefs, deviceMode = engineMode == "device")
            if (engineMode == "server") {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.fallback_auto), Modifier.weight(1f))
                        Switch(checked = fallbackAuto, onCheckedChange = { fallbackAuto = it; prefs.deviceFallbackAuto = it })
                    }
                    Text(stringResource(R.string.fallback_auto_desc), style = MaterialTheme.typography.bodySmall)
                }
            }
            Text(stringResource(R.string.cloud_key_heading), style = MaterialTheme.typography.titleMedium)
            CloudKeyEditor(prefs)
            HorizontalDivider()

            // ---- Servers: one selected server, each with its own token (kept, but hidden on the phone) ----
            if (engineMode == "server") {
            Text(stringResource(R.string.server_heading), style = MaterialTheme.typography.titleMedium)
            if (servers.isEmpty()) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.pair_host), style = MaterialTheme.typography.titleMedium)
                        Text(
                            stringResource(R.string.setup_host)
                        )
                        Button(onClick = scanQr) { Text(stringResource(R.string.scan_qr)) }
                        OutlinedButton(onClick = pasteLink) { Text(stringResource(R.string.paste_link)) }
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
            }) { Text(stringResource(R.string.add_server)) }
            Text(
                stringResource(R.string.multiple_servers),
                style = MaterialTheme.typography.bodySmall,
            )
            if (servers.size > 1) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.server_fallback_setting), Modifier.weight(1f))
                        Switch(checked = serverFallback, onCheckedChange = { serverFallback = it; prefs.serverFallback = it })
                    }
                    Text(stringResource(R.string.server_fallback_desc), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (servers.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = scanQr) { Text(stringResource(R.string.scan_qr)) }
                    OutlinedButton(onClick = pasteLink) { Text(stringResource(R.string.paste_link)) }
                }
            }
            }

            HorizontalDivider()
            se.idealvision.viska.voice.ui.RecentSegmentsSettings(prefs, recentSegments)

            HorizontalDivider()
            Text(stringResource(R.string.language_heading), style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    LanguageResolver.SETTING_LAST to stringResource(R.string.last_used),
                    "sv" to stringResource(R.string.swedish), "en" to stringResource(R.string.english), "auto" to stringResource(R.string.auto),
                ).forEach { (code, name) ->
                    FilterChip(selected = lang == code, onClick = { lang = code; prefs.language = code }, label = { Text(name) })
                }
            }
            Text(
                stringResource(R.string.language_help),
                style = MaterialTheme.typography.bodySmall,
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.follow_keyboard), Modifier.weight(1f))
                Switch(checked = follow, onCheckedChange = { follow = it; prefs.followKeyboard = it })
            }
            Text(stringResource(R.string.follow_languages), style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("sv" to stringResource(R.string.swedish), "en" to stringResource(R.string.english)).forEach { (code, name) ->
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

            Text(stringResource(R.string.default_mode), style = MaterialTheme.typography.titleMedium)
            SingleChoiceSegmentedButtonRow {
                val modes = listOf(ProofreadMode.OFF to stringResource(R.string.raw_mode), ProofreadMode.INTUITIVE to stringResource(R.string.intuitive_mode))
                modes.forEachIndexed { i, (m, name) ->
                    SegmentedButton(
                        selected = proof == m, onClick = { proof = m; prefs.proofread = m },
                        shape = SegmentedButtonDefaults.itemShape(i, modes.size),
                    ) { Text(name) }
                }
            }

            Text(stringResource(R.string.custom_prompt), style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = proofPrompt,
                onValueChange = {
                    proofPrompt = it.take(Protocol.MAX_PROMPT_CHARS)
                    prefs.proofreadPrompt = proofPrompt
                },
                modifier = Modifier.fillMaxWidth(),
                minLines = 3, maxLines = 8,
                placeholder = { Text(stringResource(R.string.prompt_placeholder)) },
                supportingText = {
                    Text(
                        stringResource(R.string.prompt_help, proofPrompt.length, Protocol.MAX_PROMPT_CHARS)
                    )
                },
            )

            Text(stringResource(R.string.while_speaking), style = MaterialTheme.typography.titleMedium)
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.progressive), Modifier.weight(1f))
                    Switch(checked = progressive, onCheckedChange = {
                        progressive = it; prefs.progressive = it; prefs.localProgressive = it
                    })
                }
                Text(
                    stringResource(R.string.progressive_desc),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.show_partials), Modifier.weight(1f))
                    Switch(checked = showPartials, enabled = progressive,
                        onCheckedChange = { showPartials = it; prefs.showPartials = it })
                }
                Text(stringResource(R.string.show_partials_desc), style = MaterialTheme.typography.bodySmall)
            }

            Text(stringResource(R.string.stop_after_silence), style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DictationLimits.SILENCE_OPTIONS.forEach { sec ->
                    FilterChip(
                        selected = silence == sec,
                        onClick = { silence = sec; prefs.silenceSeconds = sec },
                        label = { Text(if (sec == 0) stringResource(R.string.off) else stringResource(R.string.seconds_short, sec)) },
                    )
                }
            }

            Text(stringResource(R.string.max_length), style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DictationLimits.MAX_MINUTES_OPTIONS.forEach { min ->
                    FilterChip(
                        selected = maxMinutes == min,
                        onClick = { maxMinutes = min; prefs.maxMinutes = min },
                        label = { Text(stringResource(R.string.minutes_short, min)) },
                    )
                }
            }
            Text(
                stringResource(R.string.max_length_desc),
                style = MaterialTheme.typography.bodySmall,
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.show_timings), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                androidx.compose.material3.Switch(checked = showTimings, onCheckedChange = { showTimings = it; prefs.showTimings = it })
            }

            HorizontalDivider()
            Text(stringResource(R.string.diagnostics), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.diagnostics_help),
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = { showDiagnostics = !showDiagnostics }) {
                Text(if (showDiagnostics) stringResource(R.string.diagnostics_hide) else stringResource(R.string.diagnostics_show))
            }
            if (showDiagnostics) {
                Text(
                    remember { se.idealvision.viska.voice.diag.AppDiagnostics.report(ctx) },
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                )
                OutlinedButton(onClick = { se.idealvision.viska.voice.ui.copyDiagnostics(ctx) }) { Text(stringResource(R.string.copy_diagnostics)) }
            }

            HorizontalDivider()
            Text(stringResource(R.string.privacy_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.privacy_text))
            OutlinedButton(onClick = { openUrl(ctx, PRIVACY_POLICY_URL) }) { Text(stringResource(R.string.privacy_policy)) }
            OutlinedButton(onClick = { openUrl(ctx, SOURCE_CODE_URL) }) { Text(stringResource(R.string.source_code)) }
            OutlinedButton(onClick = { ctx.startActivity(Intent(ctx, AboutActivity::class.java)) }) {
                Text(stringResource(R.string.about_licenses))
            }
            Text(stringResource(R.string.version_label, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.bodyMedium)
            // The Google Play build is updated through Play only, so it has no link to the website download.
            if (BuildConfig.SELF_UPDATE_CHECK) {
                OutlinedButton(onClick = {
                    checkingUpdate = true
                    updateResult = null
                    updateScope.launch {
                        updateResult = updateChecker.check(BuildConfig.VERSION_NAME)
                        checkingUpdate = false
                    }
                }, enabled = !checkingUpdate) { Text(if (checkingUpdate) stringResource(R.string.checking) else stringResource(R.string.check_updates)) }
                when (val result = updateResult) {
                    UpdateResult.UpToDate -> Text(stringResource(R.string.up_to_date))
                    is UpdateResult.Available -> {
                        Text(stringResource(R.string.available_version, result.version))
                        TextButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(result.url))) }) {
                            Text(stringResource(R.string.open_download))
                        }
                    }
                    is UpdateResult.Failed -> Text(stringResource(R.string.update_failed, result.message.resolve(ctx)))
                    null -> Unit
                }
            }

        }
    }
}

/**
 * One server: the header selects it ("Tap the circle to use this one") and toggles the editor; the
 * address and its own token sit together, and the connection test reports in place.
 */
@Composable
private fun ServerCard(
    server: ServerConfig, active: Boolean, startExpanded: Boolean,
    onSelect: () -> Unit, onChange: (ServerConfig) -> Unit, onRemove: () -> Unit,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(startExpanded) }
    var address by remember { mutableStateOf(server.url) }
    val addressInvalid = address.isNotBlank() && Protocol.displayUrl(address) == null
    var testing by remember { mutableStateOf(false) }
    val results = remember { mutableStateListOf<se.idealvision.viska.voice.ui.UiText>() }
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
                        server.label.ifBlank { stringResource(R.string.new_server) },
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        server.url.ifBlank { stringResource(R.string.no_address_yet) },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                    if (server.pin.isNotEmpty()) {
                        Text(
                            stringResource(R.string.server_local_network),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.primary,
                        )
                    }
                    Text(
                        when {
                            server.url.isBlank() -> stringResource(R.string.enter_address_token)
                            server.token.isBlank() -> stringResource(R.string.token_missing)
                            active -> stringResource(R.string.in_use)
                            else -> stringResource(R.string.select_server_hint)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (server.url.isBlank() || server.token.isBlank()) colors.error else colors.primary,
                    )
                }
                Text(if (expanded) "▾" else "▸", style = MaterialTheme.typography.titleMedium)
            }
            if (expanded) {
                OutlinedTextField(
                    value = server.label, singleLine = true, label = { Text(stringResource(R.string.name)) },
                    placeholder = { Text(stringResource(R.string.name_example)) },
                    onValueChange = { onChange(server.copy(label = it)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = address, singleLine = true, label = { Text(stringResource(R.string.server_address)) },
                    placeholder = { Text(stringResource(R.string.server_url_example)) },
                    isError = addressInvalid,
                    supportingText = {
                        Text(
                            if (addressInvalid) stringResource(R.string.invalid_secure_address)
                            else stringResource(R.string.server_address_help)
                        )
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    onValueChange = {
                        address = it
                        // Never keep a half-typed earlier interpretation ("https://http"
                        // while typing "http://…"): an invalid address is stored as none.
                        val url = if (it.isBlank()) "" else Protocol.displayUrl(it)
                        onChange(server.copy(url = url ?: ""))
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = server.token, singleLine = true, label = { Text(stringResource(R.string.token)) },
                    onValueChange = { onChange(server.copy(token = it.trim())) },
                    visualTransformation = PasswordVisualTransformation(),
                    supportingText = {
                        Text(stringResource(R.string.token_help))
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
                    ) { Text(if (testing) stringResource(R.string.testing) else stringResource(R.string.test_connection)) }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onRemove) { Text(stringResource(R.string.remove), color = colors.error) }
                }
                results.forEach { Text(it.resolve(ctx), style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
}
