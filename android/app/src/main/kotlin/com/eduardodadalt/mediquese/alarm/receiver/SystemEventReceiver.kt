package com.eduardodadalt.mediquese.alarm.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.eduardodadalt.mediquese.alarm.engine.AlarmScheduler
import com.eduardodadalt.mediquese.alarm.watchdog.Watchdog

/**
 * Reagenda tudo em eventos do sistema: reinicialização (inclusive antes do primeiro
 * desbloqueio), atualização do app, mudança de hora/fuso e mudança da permissão de alarme exato.
 */
class SystemEventReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val reason = intent.action?.substringAfterLast('.') ?: "system"
        try {
            AlarmScheduler.rescheduleAll(context, reason)
        } catch (t: Throwable) {
            Log.e(TAG, "Falha ao reagendar ($reason)", t)
        }
        Watchdog.ensureScheduled(context)
    }

    companion object {
        private const val TAG = "SystemEventReceiver"
    }
}
