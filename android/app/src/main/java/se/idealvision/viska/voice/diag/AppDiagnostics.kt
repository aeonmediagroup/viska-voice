package se.idealvision.viska.voice.diag

import android.content.Context
import android.os.Build
import se.idealvision.viska.voice.R
import se.idealvision.viska.voice.settings.ViskaPrefs

/** Process-wide diagnostics log backed by the app's prefs (last 3 start sequences). */
object AppDiagnostics {
    @Volatile private var log: DiagnosticsLog? = null

    fun get(context: Context): DiagnosticsLog = log ?: synchronized(this) {
        log ?: run {
            val prefs = ViskaPrefs(context)
            DiagnosticsLog(load = { prefs.diagnosticsJson }, save = { prefs.diagnosticsJson = it }).also { log = it }
        }
    }

    fun deviceInfo(context: Context): DeviceInfo {
        val app = context.applicationContext
        val version = try {
            app.packageManager.getPackageInfo(app.packageName, 0).versionName
        } catch (e: Exception) { null }
        return DeviceInfo(Build.VERSION.SDK_INT, Build.FINGERPRINT, app.applicationInfo.targetSdkVersion, version ?: "?")
    }

    fun report(context: Context, currentError: String? = null): String =
        get(context).report(deviceInfo(context), DiagnosticsLabels(
            context.getString(R.string.diag_title), context.getString(R.string.diag_error),
            context.getString(R.string.diag_empty), context.getString(R.string.diag_selected),
            context.getString(R.string.diag_none), context.getString(R.string.diag_attempt),
            context.getString(R.string.diag_failed), context.getString(R.string.diag_cause),
        ), currentError)
}
