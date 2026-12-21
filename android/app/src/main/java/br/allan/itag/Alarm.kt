package br.allan.itag

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat

/** Toca o alarme do celular (volume de alarme, ignora o modo silencioso do toque) e vibra. */
object Alarm {
    private const val NOTIF_ID = 2
    private const val MAX_MS = 30_000L
    private var ringtone: Ringtone? = null
    private val handler = Handler(Looper.getMainLooper())
    private val autoStop = Runnable { stopInternal() }
    private lateinit var appCtx: Context

    val ringing get() = Repo.alarm.value != null

    fun start(ctx: Context, reason: String) {
        appCtx = ctx.applicationContext
        handler.post {
            stopSound()
            Repo.setAlarm(reason)
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ringtone = RingtoneManager.getRingtone(appCtx, uri)?.apply {
                audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                if (Build.VERSION.SDK_INT >= 28) isLooping = true
                play()
            }
            vibrator().vibrate(VibrationEffect.createWaveform(longArrayOf(0, 500, 300, 500, 300), 0))
            showNotification(reason)
            handler.removeCallbacks(autoStop)
            handler.postDelayed(autoStop, MAX_MS)
        }
    }

    fun stop() = handler.post { stopInternal() }

    private fun stopInternal() {
        handler.removeCallbacks(autoStop)
        stopSound()
        Repo.setAlarm(null)
        if (::appCtx.isInitialized) {
            appCtx.getSystemService(NotificationManager::class.java).cancel(NOTIF_ID)
        }
    }

    private fun stopSound() {
        ringtone?.stop(); ringtone = null
        if (::appCtx.isInitialized) vibrator().cancel()
    }

    private fun vibrator(): Vibrator =
        if (Build.VERSION.SDK_INT >= 31)
            appCtx.getSystemService(VibratorManager::class.java).defaultVibrator
        else @Suppress("DEPRECATION") appCtx.getSystemService(Vibrator::class.java)

    private fun showNotification(reason: String) {
        val stop = PendingIntent.getService(
            appCtx, 10,
            Intent(appCtx, TagService::class.java).setAction(TagService.ACTION_STOP_ALARM),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val open = PendingIntent.getActivity(
            appCtx, 11, Intent(appCtx, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(appCtx, App.CH_ALARM)
            .setSmallIcon(R.drawable.ic_stat_tag)
            .setContentTitle("iTag: alarme")
            .setContentText(reason)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setContentIntent(open)
            .setDeleteIntent(stop)
            .addAction(0, "Parar", stop)
            .setOngoing(true)
            .build()
        runCatching { appCtx.getSystemService(NotificationManager::class.java).notify(NOTIF_ID, n) }
    }
}
