package se.idealvision.viska.voice.settings

/** Static Swedish texts shown in the app (privacy note and licenses). */
object LegalText {
    const val PRIVACY_TITLE = "Integritet"
    const val PRIVACY =
        "Ljudet skickas bara till din egen Viska-värd över ditt privata Tailscale-nätverk. " +
            "Det finns ingen molntjänst, ingen telemetri och ingen statistik. " +
            "Token sparas bara lokalt på den här telefonen."

    const val LICENSE_SUMMARY =
        "Viska Voice är fri programvara under GNU General Public License, version 3 eller senare " +
            "(GPL-3.0-or-later). Källkoden och licenstexten finns i projektets arkiv."

    val THIRD_PARTY = listOf(
        "AndroidX (Core, Activity, Lifecycle, Compose, Material 3): Apache-2.0",
        "AndroidX CameraX: Apache-2.0",
        "ZXing core: Apache-2.0",
        "OkHttp: Apache-2.0",
        "Kotlin, kotlinx.coroutines, kotlinx.serialization: Apache-2.0",
    )
}
