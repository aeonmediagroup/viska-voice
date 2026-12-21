package se.idealvision.viska.voice.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import se.idealvision.viska.voice.R
import se.idealvision.viska.voice.session.RecentSegment
import se.idealvision.viska.voice.session.RecentSegments
import se.idealvision.viska.voice.settings.ViskaPrefs
import java.util.Date

/** "Viska Server · 14:05", or with the date when the segment is not from today. */
fun recentSegmentMeta(ctx: Context, segment: RecentSegment): String {
    val source = if (segment.source == RecentSegments.SOURCE_PHONE) ctx.getString(R.string.on_this_phone) else segment.source
    val date = Date(segment.timeMillis)
    val time = DateFormat.getTimeFormat(ctx).format(date)
    val whenText = if (DateUtils.isToday(segment.timeMillis)) time else DateFormat.getDateFormat(ctx).format(date) + " " + time
    return if (source.isBlank()) whenText else "$source · $whenText"
}

fun copySegment(ctx: Context, text: String) {
    val cm = ctx.getSystemService(ClipboardManager::class.java) ?: return
    cm.setPrimaryClip(ClipData.newPlainText(ctx.getString(R.string.recent_segments_heading), text))
    Toast.makeText(ctx, ctx.getString(R.string.recent_segments_copied), Toast.LENGTH_SHORT).show()
}

/** One segment: the text (a few lines), where and when it was dictated, and its actions. */
@Composable
fun RecentSegmentRow(
    segment: RecentSegment,
    primaryLabel: String,
    onPrimary: () -> Unit,
    secondaryLabel: String? = null,
    onSecondary: (() -> Unit)? = null,
    maxLines: Int = 3,
) {
    val ctx = LocalContext.current
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onPrimary),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 2.dp)) {
            Text(segment.text, style = MaterialTheme.typography.bodyMedium, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    recentSegmentMeta(ctx, segment),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (secondaryLabel != null && onSecondary != null) TextButton(onClick = onSecondary) { Text(secondaryLabel) }
                TextButton(onClick = onPrimary) { Text(primaryLabel) }
            }
        }
    }
}

/** Settings section: keep or not (and across restarts), how many, and the list itself with copy and remove. */
@Composable
fun RecentSegmentsSettings(prefs: ViskaPrefs, segments: RecentSegments) {
    val ctx = LocalContext.current
    val items by segments.segments.collectAsState()
    var enabled by remember { mutableStateOf(prefs.recentSegmentsEnabled) }
    var persist by remember { mutableStateOf(prefs.recentSegmentsPersist) }
    var limit by remember { mutableFloatStateOf(prefs.recentSegmentsLimit.toFloat()) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.recent_segments_heading), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.recent_segments_desc), style = MaterialTheme.typography.bodySmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.recent_segments_enabled), Modifier.weight(1f))
            Switch(checked = enabled, onCheckedChange = {
                enabled = it; prefs.recentSegmentsEnabled = it; segments.applySettings()
            })
        }
        if (enabled) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.recent_segments_persist), Modifier.weight(1f))
                    Switch(checked = persist, onCheckedChange = {
                        persist = it; prefs.recentSegmentsPersist = it; segments.applySettings()
                    })
                }
                Text(stringResource(R.string.recent_segments_persist_desc), style = MaterialTheme.typography.bodySmall)
            }
            Text(stringResource(R.string.recent_segments_limit, limit.toInt()))
            Slider(
                value = limit,
                onValueChange = { limit = kotlin.math.round(it) },
                onValueChangeFinished = { prefs.recentSegmentsLimit = limit.toInt(); segments.applySettings() },
                valueRange = ViskaPrefs.MIN_RECENT_LIMIT.toFloat()..ViskaPrefs.MAX_RECENT_LIMIT.toFloat(),
            )
            if (items.isEmpty()) {
                Text(
                    stringResource(R.string.recent_segments_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                items.forEachIndexed { i, segment ->
                    RecentSegmentRow(
                        segment,
                        primaryLabel = stringResource(R.string.recent_segments_copy),
                        onPrimary = { copySegment(ctx, segment.text) },
                        secondaryLabel = stringResource(R.string.remove),
                        onSecondary = { segments.remove(i) },
                    )
                }
                OutlinedButton(onClick = { segments.clear() }) { Text(stringResource(R.string.recent_segments_clear)) }
            }
        }
    }
}
