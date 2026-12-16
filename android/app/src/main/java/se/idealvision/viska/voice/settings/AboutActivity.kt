package se.idealvision.viska.voice.settings

import se.idealvision.viska.voice.R
import androidx.compose.ui.res.stringResource
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import se.idealvision.viska.voice.ui.ViskaTheme

/** Static "Om appen / Licenser" screen. */
class AboutActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val version = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        // Full MIT text for the bundled whisper.cpp and ggml (assets/licenses/whisper.cpp.txt).
        val whisperLicense = LegalText.readLicense(this, LegalText.WHISPER_LICENSE_ASSET)
        setContent {
            ViskaTheme {
                Scaffold { pad ->
                    Column(
                        Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(stringResource(R.string.about_licenses), style = MaterialTheme.typography.headlineMedium)
                        Text(stringResource(R.string.about_version, version))
                        Text(stringResource(R.string.privacy_title), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.privacy_text))
                        val ctx = LocalContext.current
                        OutlinedButton(onClick = { openUrl(ctx, PRIVACY_POLICY_URL) }) { Text(stringResource(R.string.privacy_policy)) }
                        Text(stringResource(R.string.license), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.license_summary))
                        OutlinedButton(onClick = { openUrl(ctx, SOURCE_CODE_URL) }) { Text(stringResource(R.string.source_code)) }
                        Text(stringResource(R.string.third_party), style = MaterialTheme.typography.titleMedium)
                        LegalText.THIRD_PARTY.forEach { Text(stringResource(R.string.third_party_item, stringResource(it))) }
                        if (whisperLicense.isNotBlank()) {
                            Text(stringResource(R.string.third_party_whisper), style = MaterialTheme.typography.titleSmall)
                            Text(whisperLicense, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

const val PRIVACY_POLICY_URL = "https://getviska.app/privacy/"
const val SOURCE_CODE_URL = "https://github.com/aeonmediagroup/viska-voice"

/** Opens [url] in the browser; does nothing if the phone has none. */
fun openUrl(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: android.content.ActivityNotFoundException) {
    }
}
