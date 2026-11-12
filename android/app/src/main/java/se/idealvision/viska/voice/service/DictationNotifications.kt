package se.idealvision.viska.voice.service

import se.idealvision.viska.voice.ui.resolve
import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import se.idealvision.viska.voice.R
import se.idealvision.viska.voice.session.DictationLimits

/** Notification channels and builders for the dictation foreground service. */
object DictationNotifications {
    const val CHANNEL_RECORDING = "recording"
    const val CHANNEL_RESULT = "result"
    const val ID_ONGOING = 1
    const val ID_RESULT = 2

    fun ensureChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_RECORDING, ctx.getString(R.string.channel_recording), NotificationManager.IMPORTANCE_LOW).apply {
                description = ctx.getString(R.string.channel_recording_desc)
                setShowBadge(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_RESULT, ctx.getString(R.string.channel_result), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = ctx.getString(R.string.channel_result_desc)
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
        )
    }

    private fun action(ctx: Context, act: String, label: String, req: Int): NotificationCompat.Action {
        val pi = PendingIntent.getService(
            ctx, req, Intent(ctx, DictationForegroundService::class.java).setAction(act),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Action.Builder(0, label, pi).build()
    }

    private fun base(ctx: Context, title: String, text: String? = null): NotificationCompat.Builder =
        NotificationCompat.Builder(ctx, CHANNEL_RECORDING)
            .setSmallIcon(R.drawable.ic_stat_viska)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)

    fun recording(ctx: Context, audioMs: Long, maxMs: Long): Notification =
        base(ctx, DictationLimits.recordingTitle(audioMs, maxMs).resolve(ctx))
            .addAction(action(ctx, DictationForegroundService.ACTION_STOP, ctx.getString(R.string.stop), 1))
            .addAction(action(ctx, DictationForegroundService.ACTION_CANCEL, ctx.getString(R.string.cancel), 2))
            .build()

    fun transcribing(ctx: Context): Notification =
        base(ctx, ctx.getString(R.string.transcribing_title))
            .addAction(action(ctx, DictationForegroundService.ACTION_CANCEL, ctx.getString(R.string.cancel), 2))
            .build()

    fun error(ctx: Context, message: String, retryable: Boolean): Notification =
        base(ctx, ctx.getString(R.string.app_name), message).apply {
            if (retryable) addAction(action(ctx, DictationForegroundService.ACTION_RETRY, ctx.getString(R.string.try_again), 3))
            addAction(action(ctx, DictationForegroundService.ACTION_CANCEL, ctx.getString(R.string.cancel), 2))
        }.build()

    fun canNotify(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** A normal (dismissable) notification: "Texten kopierad …" and similar. No-op without notification permission. */
    @SuppressLint("MissingPermission") // checked in canNotify
    fun postResult(ctx: Context, text: String) {
        if (!canNotify(ctx)) return
        ensureChannels(ctx)
        val n = NotificationCompat.Builder(ctx, CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_stat_viska)
            .setContentTitle(ctx.getString(R.string.app_name))
            .setContentText(text)
            .setAutoCancel(true)
            .setTimeoutAfter(120_000)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .build()
        NotificationManagerCompat.from(ctx).notify(ID_RESULT, n)
    }

    fun cancelOngoing(ctx: Context) = NotificationManagerCompat.from(ctx).cancel(ID_ONGOING)

    @SuppressLint("MissingPermission")
    fun update(ctx: Context, n: Notification) {
        if (canNotify(ctx)) NotificationManagerCompat.from(ctx).notify(ID_ONGOING, n)
    }
}
