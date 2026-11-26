package se.idealvision.viska.voice.settings

import se.idealvision.viska.voice.R
import se.idealvision.viska.voice.net.HealthChecker
import se.idealvision.viska.voice.net.HealthResult
import se.idealvision.viska.voice.net.ModelsInfo
import se.idealvision.viska.voice.net.ModelsResult
import se.idealvision.viska.voice.net.ServerConfig
import se.idealvision.viska.voice.ui.UiText

/** Runs /health and (when reachable) /v1/models without requiring Android Context. */
suspend fun testConnection(s: ServerConfig, hc: HealthChecker = HealthChecker()): List<UiText> {
    val health = hc.check(s.url, s.pin)
    val lines = mutableListOf(formatHealth(s, health))
    if (health.ok) {
        when (val m = hc.models(s.url, s.token, s.pin)) {
            is ModelsResult.Ok -> lines += formatModels(m.info)
            ModelsResult.NotAvailable -> Unit
            is ModelsResult.Failed -> lines += UiText.Res(R.string.models_failed, listOf(m.error))
        }
    }
    return lines
}

fun formatHealth(s: ServerConfig, r: HealthResult): UiText {
    val name = s.label.ifBlank { s.url }
    return if (r.ok) {
        UiText.Res(R.string.health_line, listOf(name, r.rttMs ?: 0L, UiText.Res(if (r.ready) R.string.host_ready else R.string.host_starting),
            r.model ?: "?", r.device ?: "?", proofreadLine(r)?.let { UiText.Res(R.string.health_proofread_suffix, listOf(it)) } ?: ""))
    } else {
        UiText.Res(R.string.host_error, listOf(name, r.error ?: UiText.Res(R.string.unknown)))
    }
}

fun formatModels(info: ModelsInfo): List<UiText> {
    val perLang = info.effective.filterKeys { it != "auto" }.entries.joinToString(" · ") { "${it.key}: ${it.value}" }
    return listOf(
        UiText.Res(R.string.models_per_language, listOf(if (perLang.isEmpty()) UiText.Res(R.string.none_installed) else perLang)),
        UiText.Res(R.string.loaded_models, listOf(info.loaded.joinToString(", ").let { if (it.isEmpty()) UiText.Res(R.string.none_now) else it })),
    )
}

fun proofreadLine(health: HealthResult): UiText? = when (health.proofread) {
    true -> UiText.Res(R.string.host_can_proofread)
    false -> when (health.proofreadReason) {
        null, "disabled" -> UiText.Res(R.string.proofread_disabled)
        "no_api_key" -> UiText.Res(R.string.proofread_no_key)
        "keyring_locked", "keyring_timeout" -> UiText.Res(R.string.proofread_locked)
        else -> UiText.Res(R.string.proofread_unavailable)
    }
    null -> null
}
