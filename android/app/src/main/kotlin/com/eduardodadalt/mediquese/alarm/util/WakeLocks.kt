package com.eduardodadalt.mediquese.alarm.util

import android.content.Context
import android.os.PowerManager

/**
 * Wake lock passado do receiver para o serviço: o wake lock do AlarmManager termina quando
 * onReceive retorna, mas o serviço inicia de forma assíncrona.
 */
object WakeLocks {
    private const val TAG = "mediquese:alarm-handoff"
    private var lock: PowerManager.WakeLock? = null

    @Synchronized
    fun acquire(context: Context, timeoutMs: Long) {
        val pm = context.getSystemService(PowerManager::class.java)
        val wl = lock ?: pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, TAG).also {
            it.setReferenceCounted(false)
            lock = it
        }
        wl.acquire(timeoutMs)
    }

    @Synchronized
    fun release() {
        lock?.let { if (it.isHeld) it.release() }
    }
}
