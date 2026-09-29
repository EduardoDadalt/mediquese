package com.eduardodadalt.mediquese.alarm.watchdog

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import com.eduardodadalt.mediquese.alarm.engine.AlarmScheduler
import com.eduardodadalt.mediquese.alarm.receiver.AlarmReceiver

/**
 * Revalida os alarmes de hora em hora, como defesa extra caso algum tenha sido perdido.
 *
 * Usa o próprio AlarmManager (inexato, não desperta o aparelho) em vez do WorkManager: não
 * adiciona nada que rode na inicialização do processo e funciona antes do primeiro desbloqueio.
 * Idempotente: o mesmo PendingIntent substitui o agendamento anterior.
 */
object Watchdog {
    private const val RC_WATCHDOG = 104

    fun ensureScheduled(context: Context) {
        try {
            val am = context.getSystemService(AlarmManager::class.java)
            val op = PendingIntent.getBroadcast(
                context,
                RC_WATCHDOG,
                Intent(context, AlarmReceiver::class.java).setAction(AlarmScheduler.ACTION_WATCHDOG),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            am.setInexactRepeating(
                AlarmManager.RTC,
                System.currentTimeMillis() + AlarmManager.INTERVAL_HOUR,
                AlarmManager.INTERVAL_HOUR,
                op,
            )
        } catch (t: Throwable) {
            Log.e("Watchdog", "Não foi possível agendar o watchdog", t)
        }
    }
}
