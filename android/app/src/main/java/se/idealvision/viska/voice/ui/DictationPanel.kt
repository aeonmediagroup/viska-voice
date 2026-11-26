package se.idealvision.viska.voice.ui

import se.idealvision.viska.voice.R
import androidx.compose.ui.res.stringResource
import se.idealvision.viska.voice.ui.resolve
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.StateFlow
import se.idealvision.viska.voice.diag.AppDiagnostics
import se.idealvision.viska.voice.net.ProofreadMode
import se.idealvision.viska.voice.session.HostPath
import se.idealvision.viska.voice.session.ConnState
import se.idealvision.viska.voice.session.DictationController
import se.idealvision.viska.voice.session.DictationLimits
import se.idealvision.viska.voice.session.SessionState
import se.idealvision.viska.voice.settings.SettingsActivity

fun partialTextTail(text: String, maxChars: Int = 110): String {
    if (text.length <= maxChars) return text
    val tail = text.takeLast(maxChars)
    val boundary = tail.indexOfFirst { it.isWhitespace() }
    return "…" + if (boundary in 0 until tail.lastIndex) tail.substring(boundary + 1) else tail
}

fun formatTimer(ms: Long): String {
    val s = ms / 1000
    return "%02d:%02d".format(s / 60, s % 60)
}

fun statusLine(conn: ConnState, healthLabel: String?, healthRtt: Long?, healthChecked: Boolean, offline: String): String = when (conn) {
    is ConnState.Connected ->
        if (healthLabel == conn.server.label && healthRtt != null) "${conn.server.label} · $healthRtt ms" else conn.server.label
    is ConnState.Connecting ->
        if (healthLabel == conn.server.label && healthRtt != null) "${conn.server.label} · $healthRtt ms" else "${conn.server.label} …"
    is ConnState.Failed -> offline
    ConnState.None -> if (healthChecked && healthLabel == null) offline else ""
}

/** Compact (~260 dp) dictation panel for the IME and the RECOGNIZE_SPEECH activity. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DictationPanel(
    controller: DictationController,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    /** Which host runs the dictation; a notice is shown while it is the IME-only fallback. */
    hostActive: StateFlow<HostPath?>? = null,
    /** Recent segments and how to insert one at the cursor (the IME only); null hides the button. */
    recent: StateFlow<List<se.idealvision.viska.voice.session.RecentSegment>>? = null,
    onInsertRecent: ((String) -> Unit)? = null,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val host by (hostActive ?: remember { kotlinx.coroutines.flow.MutableStateFlow<HostPath?>(null) }).collectAsState()
    val state by controller.session.state.collectAsState()
    val conn by controller.session.connection.collectAsState()
    val level by controller.session.level.collectAsState()
    val audioMs by controller.session.audioMs.collectAsState()
    val partialText by controller.session.partialText.collectAsState()
    val maxMs by controller.session.maxMs.collectAsState()
    val health by controller.health.collectAsState()
    val lang by controller.lang.collectAsState()
    val canTranscribeOnDevice by controller.session.canTranscribeOnDevice.collectAsState()
    val onPhone = controller.session.engineMode == "device"
    var mode by remember { mutableStateOf(controller.prefs.proofread) }
    val recentItems by (recent ?: remember { kotlinx.coroutines.flow.MutableStateFlow(emptyList<se.idealvision.viska.voice.session.RecentSegment>()) }).collectAsState()
    var showRecent by remember { mutableStateOf(false) }
    val canShowRecent = onInsertRecent != null && recentItems.isNotEmpty()

    // Edge-to-edge (target SDK 35) draws the IME behind a three-button navigation bar, so the
    // surface extends under it and the content keeps clear of it.
    Surface(modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().height(260.dp)
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                // On the phone there is no server to report; say where the speech is turned into text.
                val line = if (onPhone) stringResource(R.string.on_this_phone)
                    else statusLine(conn, health.label, health.rttMs, health.checked, stringResource(R.string.offline))
                Text(
                    line,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (!onPhone && line == stringResource(R.string.offline)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (controller.supportedLangs.size > 1 && lang in controller.supportedLangs) {
                    AssistChip(
                        onClick = controller::toggleLang,
                        label = { Text(lang.uppercase(), fontSize = 13.sp) },
                        modifier = Modifier.padding(end = 8.dp).semantics {
                            contentDescription = ctx.getString(R.string.panel_language_description, lang.uppercase())
                        },
                    )
                }
                SingleChoiceSegmentedButtonRow {
                    val modes = listOf(ProofreadMode.OFF to stringResource(R.string.raw_mode), ProofreadMode.INTUITIVE to stringResource(R.string.intuitive_mode))
                    modes.forEachIndexed { i, (m, label) ->
                        SegmentedButton(
                            selected = mode == m,
                            onClick = { mode = m; controller.setProofread(m) },
                            shape = SegmentedButtonDefaults.itemShape(i, modes.size),
                            modifier = Modifier.height(36.dp),
                        ) { Text(label, fontSize = 13.sp) }
                    }
                }
            }
            if (host == HostPath.IME_DIRECT && (state == SessionState.Recording || state == SessionState.Transcribing)) {
                Text(
                    stringResource(R.string.background_unavailable),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (showRecent && canShowRecent) {
                androidx.compose.foundation.lazy.LazyColumn(
                    Modifier.weight(1f).fillMaxWidth().padding(top = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(recentItems.size) { i ->
                        val segment = recentItems[i]
                        RecentSegmentRow(
                            segment,
                            primaryLabel = stringResource(R.string.recent_segments_insert),
                            onPrimary = { showRecent = false; onInsertRecent!!(segment.text) },
                            secondaryLabel = stringResource(R.string.recent_segments_copy),
                            onSecondary = { copySegment(ctx, segment.text) },
                            maxLines = 2,
                        )
                    }
                }
            } else Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                when (val s = state) {
                    SessionState.Recording -> RecordingContent(level, audioMs, DictationLimits.warnSeconds(audioMs, maxMs),
                        if (controller.prefs.showPartials) partialText else "", onStop = controller::stop)
                    SessionState.Transcribing -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(Modifier.size(48.dp))
                        Spacer(Modifier.height(10.dp))
                        Text(
                            stringResource(if (onPhone) R.string.transcribing_on_device else R.string.transcribing),
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    is SessionState.Error -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            s.message.resolve(ctx), color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium, maxLines = 4,
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            // The recording is still in memory: offer the phone's own model first.
                            if (canTranscribeOnDevice) Button(onClick = controller::transcribeOnDevice) {
                                Text(stringResource(R.string.transcribe_on_device))
                            }
                            if (s.retryable) {
                                if (canTranscribeOnDevice) OutlinedButton(onClick = controller::retry) { Text(stringResource(R.string.try_again)) }
                                else Button(onClick = controller::retry) { Text(stringResource(R.string.try_again)) }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (s.message == UiText.Res(R.string.no_server_selected) ||
                                s.message == UiText.Res(R.string.server_missing_token)
                            ) TextButton(onClick = {
                                ctx.startActivity(Intent(ctx, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }) { Text(stringResource(R.string.open_settings)) }
                            TextButton(onClick = { copyDiagnostics(ctx, s.message.resolve(ctx)) }) { Text(stringResource(R.string.copy_error_info)) }
                        }
                    }
                    is SessionState.Done -> Text(stringResource(R.string.completed), style = MaterialTheme.typography.titleMedium)
                    SessionState.Idle -> Text(stringResource(R.string.starting), style = MaterialTheme.typography.titleMedium)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
                if (canShowRecent) TextButton(onClick = { showRecent = !showRecent }) {
                    Text(stringResource(if (showRecent) R.string.recent_segments_back else R.string.recent_segments_heading))
                }
            }
        }
    }
}

/** Copies the error plus the recent host-start diagnostics (no token, no transcripts) to the clipboard. */
fun copyDiagnostics(ctx: android.content.Context, error: String? = null) {
    val cm = ctx.getSystemService(android.content.ClipboardManager::class.java) ?: return
    cm.setPrimaryClip(android.content.ClipData.newPlainText(ctx.getString(R.string.diagnostics_clip_label), AppDiagnostics.report(ctx, error)))
    android.widget.Toast.makeText(ctx, ctx.getString(R.string.error_info_copied), android.widget.Toast.LENGTH_SHORT).show()
}

@Composable
private fun RecordingContent(level: Float, audioMs: Long, remainingSeconds: Int?, partialText: String, onStop: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        LevelMeter(level, Modifier.fillMaxWidth(0.8f).height(10.dp))
        if (partialText.isNotEmpty()) {
            Text(
                partialTextTail(partialText),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        } else Spacer(Modifier.height(6.dp))
        Text(
            formatTimer(audioMs),
            fontSize = 20.sp, fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (remainingSeconds != null) {
            Text(
                stringResource(R.string.remaining, remainingSeconds / 60, remainingSeconds % 60),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Spacer(Modifier.height(if (partialText.isEmpty()) 8.dp else 2.dp))
        Button(
            onClick = onStop,
            modifier = Modifier.size(if (partialText.isEmpty()) 84.dp else 68.dp)
                .semantics { contentDescription = ctx.getString(R.string.stop) },
            shape = CircleShape,
            // The default horizontal padding squeezes the square in the smaller button.
            contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
            colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
        ) {
            Box(Modifier.size(28.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.onPrimary))
        }
    }
}

@Composable
fun LevelMeter(level: Float, modifier: Modifier = Modifier) {
    Box(modifier.clip(RoundedCornerShape(5.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
        Box(
            Modifier.fillMaxWidth(level.coerceIn(0f, 1f)).fillMaxSize()
                .background(MaterialTheme.colorScheme.primary)
        )
    }
}
