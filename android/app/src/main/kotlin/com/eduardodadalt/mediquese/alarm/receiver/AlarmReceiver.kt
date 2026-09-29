package com.eduardodadalt.mediquese.alarm.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.eduardodadalt.mediquese.alarm.engine.AlarmScheduler
import com.eduardodadalt.mediquese.alarm.notify.Notifications
import com.eduardodadalt.mediquese.alarm.service.AlarmService
import com.eduardodadalt.mediquese.alarm.util.WakeLocks

/** Recebe os disparos do AlarmManager. Não exportado; só o próprio app o aciona. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            AlarmScheduler.ACTION_FIRE_MAIN -> onMain(context)
            AlarmScheduler.ACTION_FIRE_PRE -> runCatching { AlarmScheduler.onPreFired(context) }
                .onFailure { Log.e(TAG, "Falha no aviso prévio", it) }
            AlarmScheduler.ACTION_TICK -> runCatching { AlarmScheduler.onTick(context) }
                .onFailure { Log.e(TAG, "Falha ao atualizar o contador", it) }
            AlarmScheduler.ACTION_WATCHDOG -> runCatching { AlarmScheduler.rescheduleAll(context, "watchdog") }
                .onFailure { Log.e(TAG, "Falha no watchdog", it) }
        }
    }

    private fun onMain(context: Context) {
        // Segura a CPU até o serviço assumir (o wake lock do AlarmManager acaba no retorno).
        WakeLocks.acquire(context, 60_000L)
        val request = try {
            AlarmScheduler.onMainFired(context)
        } catch (t: Throwable) {
            // Na dúvida, toca: um alarme a mais é melhor que um alarme perdido.
            Log.e(TAG, "Erro ao processar o alarme; tocando mesmo assim", t)
            runCatching { AlarmScheduler.rescheduleAll(context, "main_error") }
            AlarmScheduler.RingRequest(listOf("?"), test = false)
        }
        if (!request.shouldRing) {
            WakeLocks.release()
            return
        }
        if (!AlarmService.ring(context, request.test)) {
            Notifications.showFallbackRinging(context, AlarmScheduler.activeList(context), request.test)
            WakeLocks.release()
        }
    }

    companion object {
        private const val TAG = "AlarmReceiver"
    }
}
