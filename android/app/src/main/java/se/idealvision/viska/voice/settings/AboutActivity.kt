package se.idealvision.viska.voice.settings

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import se.idealvision.viska.voice.ui.ViskaTheme

/** Static "Om appen / Licenser" screen. */
class AboutActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val version = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        setContent {
            ViskaTheme {
                Scaffold { pad ->
                    Column(
                        Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("Om appen / Licenser", style = MaterialTheme.typography.headlineMedium)
                        Text("Viska Voice, version $version")
                        Text(LegalText.PRIVACY_TITLE, style = MaterialTheme.typography.titleMedium)
                        Text(LegalText.PRIVACY)
                        Text("Licens", style = MaterialTheme.typography.titleMedium)
                        Text(LegalText.LICENSE_SUMMARY)
                        Text("Tredjepartskomponenter", style = MaterialTheme.typography.titleMedium)
                        LegalText.THIRD_PARTY.forEach { Text("• $it") }
                    }
                }
            }
        }
    }
}
