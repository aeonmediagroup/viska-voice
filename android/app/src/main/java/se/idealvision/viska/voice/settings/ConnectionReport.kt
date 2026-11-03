package se.idealvision.viska.voice.settings

import se.idealvision.viska.voice.net.HealthChecker
import se.idealvision.viska.voice.net.HealthResult
import se.idealvision.viska.voice.net.ModelsInfo
import se.idealvision.viska.voice.net.ModelsResult
import se.idealvision.viska.voice.net.ServerConfig

/** Runs /health and (when reachable) /v1/models and formats the result in Swedish. */
suspend fun testConnection(s: ServerConfig, hc: HealthChecker = HealthChecker()): List<String> {
    val health = hc.check(s.url)
    val lines = mutableListOf(formatHealth(s, health))
    if (health.ok) {
        when (val m = hc.models(s.url, s.token)) {
            is ModelsResult.Ok -> lines += formatModels(m.info)
            ModelsResult.NotAvailable -> Unit // old standalone server: no /v1/models
            is ModelsResult.Failed -> lines += "Modeller: ${m.error}"
        }
    }
    return lines
}

fun formatHealth(s: ServerConfig, r: HealthResult): String {
    val name = s.label.ifBlank { s.url }
    return if (r.ok) {
        "$name: ${r.rttMs} ms · ${if (r.ready) "redo" else "startar (inte redo)"} · ${r.model ?: "?"} · ${r.device ?: "?"}" +
            (proofreadLine(r)?.let { " · $it" } ?: "")
    } else {
        "$name: fel – ${r.error ?: "okänt"}"
    }
}

/** e.g. "Modell per språk: sv: kb-whisper-large-ct2 · en: whisper-large-v3-turbo-ct2" plus loaded models. */
fun formatModels(info: ModelsInfo): List<String> {
    val perLang = info.effective.filterKeys { it != "auto" }.entries.joinToString(" · ") { "${it.key}: ${it.value}" }
    return listOf(
        "Modell per språk: ${perLang.ifEmpty { "ingen installerad" }}",
        "Laddade modeller: ${info.loaded.joinToString(", ").ifEmpty { "inga just nu" }}",
    )
}

/** Human-readable proofreading capability for a single host's server card. */
fun proofreadLine(health: HealthResult): String? = when (health.proofread) {
    true -> "Värden kan korrekturläsa"
    false -> when (health.proofreadReason) {
        null, "disabled" -> "Korrekturen är avstängd på värden"
        "no_api_key" -> "Värden saknar API-nyckel för korrekturen"
        "keyring_locked", "keyring_timeout" -> "Värdens nyckelring är låst, så korrekturen är avstängd"
        else -> "Värdens korrekturtjänst svarar inte"
    }
    null -> null
}
