package com.eduardodadalt.mediquese.alarm.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.eduardodadalt.mediquese.alarm.engine.AlarmScheduler
import com.eduardodadalt.mediquese.alarm.notify.Notifications
import com.eduardodadalt.mediquese.alarm.service.AlarmService

/** Ações das notificações. Nenhuma delas marca a dose como tomada. */
class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_SILENCE -> AlarmService.silence(context)
            // O Android 14+ deixa arrastar notificações "ongoing"; a de atraso volta enquanto
            // a dose não for confirmada no app.
            ACTION_LATE_DELETED -> Notifications.refreshLate(
                context,
                AlarmScheduler.activeList(context),
                AlarmScheduler.snapshot(context),
            )
        }
    }

    companion object {
        const val ACTION_SILENCE = "com.eduardodadalt.mediquese.action.SILENCE"
        const val ACTION_LATE_DELETED = "com.eduardodadalt.mediquese.action.LATE_DELETED"
    }
}
