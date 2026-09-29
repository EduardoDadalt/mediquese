package com.eduardodadalt.mediquese.alarm.diag

import android.app.ActivityManager
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import com.eduardodadalt.mediquese.alarm.engine.AlarmScheduler
import com.eduardodadalt.mediquese.alarm.notify.Notifications

/** Verifica tudo o que pode impedir o alarme de tocar e abre as telas de correção. */
object Diagnostics {
    private const val TAG = "Diagnostics"

    fun collect(context: Context): Map<String, Any?> {
        Notifications.ensureChannels(context)
        val nm = context.getSystemService(NotificationManager::class.java)
        val am = context.getSystemService(AlarmManager::class.java)
        val pm = context.getSystemService(PowerManager::class.java)
        val audio = context.getSystemService(AudioManager::class.java)
        val activityManager = context.getSystemService(ActivityManager::class.java)

        fun channelOk(id: String) = (nm.getNotificationChannel(id)?.importance ?: 0) != NotificationManager.IMPORTANCE_NONE

        val next = AlarmScheduler.nextInfo(context)
        val map = mutableMapOf<String, Any?>(
            "sdkInt" to Build.VERSION.SDK_INT,
            "manufacturer" to Build.MANUFACTURER,
            "model" to Build.MODEL,
            "notificationsEnabled" to NotificationManagerCompat.from(context).areNotificationsEnabled(),
            "alarmChannelEnabled" to channelOk(Notifications.CH_ALARM),
            "lateChannelEnabled" to channelOk(Notifications.CH_LATE),
            "preChannelEnabled" to channelOk(Notifications.CH_PRE),
            "exactAlarm" to (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()),
            "fullScreenIntent" to (Build.VERSION.SDK_INT < 34 || nm.canUseFullScreenIntent()),
            "batteryOptIgnored" to pm.isIgnoringBatteryOptimizations(context.packageName),
            "backgroundRestricted" to (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && activityManager.isBackgroundRestricted),
            "alarmVolume" to audio.getStreamVolume(AudioManager.STREAM_ALARM),
            "alarmVolumeMax" to audio.getStreamMaxVolume(AudioManager.STREAM_ALARM),
            "dndAllowsAlarms" to dndAllowsAlarms(nm),
            "nextAlarmAt" to next.nextMainAt,
            "nextPreAlertAt" to next.nextPreAt,
            "exactFallback" to next.exactFallback,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            map["standbyBucket"] = context.getSystemService(UsageStatsManager::class.java)?.appStandbyBucket
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // "Pausar atividade se não usado": sem a isenção, o app pode ser hibernado.
            map["hibernationExempt"] = runCatching { context.packageManager.isAutoRevokeWhitelisted }.getOrNull()
        }
        return map
    }

    /** null = não foi possível determinar. */
    private fun dndAllowsAlarms(nm: NotificationManager): Boolean? = try {
        when (nm.currentInterruptionFilter) {
            NotificationManager.INTERRUPTION_FILTER_NONE -> false
            NotificationManager.INTERRUPTION_FILTER_PRIORITY -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    (nm.notificationPolicy.priorityCategories and NotificationManager.Policy.PRIORITY_CATEGORY_ALARMS) != 0
                } else {
                    true
                }
            }
            else -> true
        }
    } catch (e: Exception) {
        null
    }

    /** Abre a tela do sistema correspondente. Retorna false se nenhuma opção funcionou. */
    fun openSettings(context: Context, target: String): Boolean {
        val pkg = context.packageName
        val pkgUri = Uri.parse("package:$pkg")
        val candidates = mutableListOf<Intent>()
        when {
            target == "notifications" -> candidates += Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, pkg)
            target.startsWith("channel:") -> candidates += Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, pkg)
                .putExtra(Settings.EXTRA_CHANNEL_ID, target.removePrefix("channel:"))
            target == "exactAlarm" && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                candidates += Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkgUri)
            target == "fullScreen" && Build.VERSION.SDK_INT >= 34 ->
                candidates += Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pkgUri)
            target == "batteryOpt" -> {
                @Suppress("BatteryLife")
                candidates += Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkgUri)
                candidates += Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            }
            target == "samsungBattery" -> {
                // Samsung One UI: "Bateria" > "Limites de uso em segundo plano" / "Apps que nunca entram em suspensão".
                candidates += Intent().setComponent(
                    ComponentName("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity"),
                )
                candidates += Intent().setComponent(
                    ComponentName("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"),
                )
            }
            target == "dnd" -> {
                candidates += Intent("android.settings.ZEN_MODE_SETTINGS")
                candidates += Intent(Settings.ACTION_SOUND_SETTINGS)
            }
            target == "sound" -> candidates += Intent(Settings.ACTION_SOUND_SETTINGS)
            target == "dateTime" -> candidates += Intent(Settings.ACTION_DATE_SETTINGS)
        }
        // Tela de detalhes do app: dali se chega em Bateria > "Sem restrições" em qualquer marca.
        candidates += Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri)

        for (intent in candidates) {
            try {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return true
            } catch (e: Exception) {
                Log.w(TAG, "Não abriu ${intent.action ?: intent.component}", e)
            }
        }
        return false
    }
}
