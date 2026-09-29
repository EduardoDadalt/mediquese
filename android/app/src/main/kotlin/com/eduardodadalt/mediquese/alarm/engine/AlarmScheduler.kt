package com.eduardodadalt.mediquese.alarm.engine

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.eduardodadalt.mediquese.MainActivity
import com.eduardodadalt.mediquese.alarm.model.ActiveOccurrence
import com.eduardodadalt.mediquese.alarm.model.AlarmSettings
import com.eduardodadalt.mediquese.alarm.model.JournalEntry
import com.eduardodadalt.mediquese.alarm.model.Occurrence
import com.eduardodadalt.mediquese.alarm.model.OccurrenceKeys
import com.eduardodadalt.mediquese.alarm.model.Snapshot
import com.eduardodadalt.mediquese.alarm.notify.Notifications
import com.eduardodadalt.mediquese.alarm.receiver.AlarmReceiver
import com.eduardodadalt.mediquese.alarm.store.AlarmStore
import java.time.ZoneId

/**
 * Agendador de "próximo evento". Mantém no AlarmManager só dois alarmes, com request codes
 * fixos:
 * - MAIN (setAlarmClock): a próxima dose, repetição ou teste. Isento do Doze e exibido
 *   como próximo alarme na barra de status.
 * - PRE (setExactAndAllowWhileIdle): o próximo aviso prévio com contagem regressiva.
 *
 * Toda operação é serializada por [lock] e recalcula tudo a partir do snapshot, então
 * alterações e exclusões de remédios nunca deixam alarmes órfãos.
 */
object AlarmScheduler {
    private const val TAG = "AlarmScheduler"

    const val ACTION_FIRE_MAIN = "com.eduardodadalt.mediquese.action.FIRE_MAIN"
    const val ACTION_FIRE_PRE = "com.eduardodadalt.mediquese.action.FIRE_PRE"
    const val ACTION_TICK = "com.eduardodadalt.mediquese.action.TICK"
    const val ACTION_WATCHDOG = "com.eduardodadalt.mediquese.action.WATCHDOG"

    private const val RC_MAIN = 100
    private const val RC_PRE = 101
    private const val RC_SHOW = 102
    private const val RC_TICK = 103

    /** Intervalo de atualização da barra de progresso das notificações com contador. */
    private const val TICK_MS = 20_000L

    private val lock = Any()

    data class Result(val nextMainAt: Long?, val nextPreAt: Long?, val exactFallback: Boolean) {
        fun toMap(): Map<String, Any?> = mapOf(
            "nextAlarmAt" to nextMainAt,
            "nextPreAlertAt" to nextPreAt,
            "exactFallback" to exactFallback,
        )
    }

    data class RingRequest(val keys: List<String>, val test: Boolean) {
        val shouldRing: Boolean get() = keys.isNotEmpty() || test
    }

    private fun now() = System.currentTimeMillis()

    private fun zone(): ZoneId = ZoneId.systemDefault()

    private fun load(store: AlarmStore) = EngineState(store.lastEvaluatedAt, store.active(), store.seen())

    private fun save(store: AlarmStore, state: EngineState) {
        store.saveActive(state.active)
        store.saveSeen(state.seen)
        store.lastEvaluatedAt = state.lastEvaluatedAt
        if (state.events.isNotEmpty()) {
            store.appendJournal(
                state.events.map { (type, a) ->
                    JournalEntry(
                        id = store.nextJournalId(),
                        type = type,
                        key = a.key,
                        slotId = a.slotId,
                        medId = a.medId,
                        medName = a.medName,
                        dose = a.dose,
                        scheduledAt = a.scheduledAt,
                        at = now(),
                    )
                },
            )
            state.events.clear()
            AlarmState.notifyChanged("journalAvailable")
        }
    }

    /** Recalcula tudo: doses perdidas, próximo alarme, aviso prévio e notificação de atraso. */
    fun rescheduleAll(context: Context, reason: String): Result = synchronized(lock) {
        val store = AlarmStore(context)
        val snapshot = store.snapshot()
        val now = now()
        val zone = zone()
        val state = load(store)
        AlarmPlanner.claimDue(snapshot, state, now, zone)
        AlarmPlanner.expire(snapshot, state, now)
        save(store, state)
        store.lastRescheduleAt = now
        store.lastRescheduleReason = reason
        val result = schedule(context, store, snapshot, state, now, zone)
        Notifications.refreshLate(context, state.active, snapshot)
        AlarmState.notifyChanged()
        Log.i(TAG, "rescheduleAll($reason): next=${result.nextMainAt} pre=${result.nextPreAt}")
        result
    }

    /** Recebe um novo snapshot do Flutter. Valida antes de gravar. */
    fun syncSnapshot(context: Context, json: String): Result = synchronized(lock) {
        val newSnapshot = Snapshot.parse(json) // lança exceção se o JSON for inválido
        val store = AlarmStore(context)
        val now = now()
        val zone = zone()
        val state = load(store)
        // Primeiro avalia com o snapshot antigo: doses vencidas até agora ainda tocam.
        AlarmPlanner.claimDue(store.snapshot(), state, now, zone)
        store.snapshotJson = json
        AlarmPlanner.expire(newSnapshot, state, now)
        save(store, state)
        val result = schedule(context, store, newSnapshot, state, now, zone)
        Notifications.refreshLate(context, state.active, newSnapshot)
        AlarmState.notifyChanged()
        result
    }

    /** Disparo do alarme principal: decide o que tocar e já agenda o próximo evento. */
    fun onMainFired(context: Context): RingRequest = synchronized(lock) {
        val store = AlarmStore(context)
        val snapshot = store.snapshot()
        val now = now()
        val zone = zone()
        val state = load(store)
        AlarmPlanner.claimDue(snapshot, state, now, zone)
        AlarmPlanner.expire(snapshot, state, now)
        val ring = AlarmPlanner.selectRing(state, snapshot.settings, now)
        val testAt = store.testAt
        val test = testAt in 1..(now + AlarmPlanner.TOLERANCE_MS)
        if (test) store.testAt = 0
        save(store, state)
        schedule(context, store, snapshot, state, now, zone)
        if (ring.isNotEmpty()) {
            Notifications.cancelPreAlert(context)
            store.preAlertedKey = null
        }
        AlarmState.notifyChanged()
        RingRequest(ring.map { it.key }, test)
    }

    /**
     * Atualiza a barra de progresso das notificações com contador. O número grande é um
     * Chronometer que o sistema atualiza sozinho; só a barra depende deste tick.
     */
    fun onTick(context: Context) = synchronized(lock) {
        val store = AlarmStore(context)
        val snapshot = store.snapshot()
        val now = now()
        val zone = zone()
        val state = load(store)
        val group = AlarmPlanner.nextGroup(snapshot, state, now, zone)
        val first = group.firstOrNull()
        if (first != null && store.preAlertedKey == first.key && first.at > now &&
            Notifications.isShowing(context, Notifications.ID_PRE)
        ) {
            val startAt = first.at - snapshot.settings.preAlertMin * AlarmPlanner.MINUTE_MS
            Notifications.showPreAlert(context, group, first.at, startAt)
        }
        Notifications.refreshLate(context, state.active, snapshot)
        scheduleTick(context, needsTick(store, state, group, now))
    }

    private fun needsTick(store: AlarmStore, state: EngineState, group: List<Occurrence>, now: Long): Boolean {
        val first = group.firstOrNull()
        val preAlertShowing = first != null && store.preAlertedKey == first.key && first.at > now
        return preAlertShowing || state.active.isNotEmpty()
    }

    /**
     * Alarme exato NÃO-despertador: só é entregue com o aparelho acordado (tela ligada), que é
     * quando alguém pode ver a barra. Com a tela apagada ele espera, sem gastar bateria.
     */
    private fun scheduleTick(context: Context, needed: Boolean) {
        val am = context.getSystemService(AlarmManager::class.java)
        val op = receiverIntent(context, RC_TICK, ACTION_TICK)
        if (!needed) {
            am.cancel(op)
            return
        }
        val at = now() + TICK_MS
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        try {
            if (canExact) am.setExact(AlarmManager.RTC, at, op) else am.set(AlarmManager.RTC, at, op)
        } catch (e: SecurityException) {
            am.set(AlarmManager.RTC, at, op)
        }
    }

    /** Disparo do aviso prévio: [schedule] publica a notificação quando está na janela. */
    fun onPreFired(context: Context) {
        rescheduleAll(context, "pre_alert")
    }

    /** Chamado pelo serviço quando o som para: recalcula a repetição a partir de agora. */
    fun onRingStopped(context: Context) = synchronized(lock) {
        val store = AlarmStore(context)
        val snapshot = store.snapshot()
        val now = now()
        val zone = zone()
        val state = load(store)
        AlarmPlanner.onRingStopped(state, snapshot.settings, now)
        save(store, state)
        schedule(context, store, snapshot, state, now, zone)
        Notifications.refreshLate(context, state.active, snapshot)
        AlarmState.notifyChanged()
    }

    fun markTaken(context: Context, keys: List<String>): Result = synchronized(lock) {
        val store = AlarmStore(context)
        val snapshot = store.snapshot()
        val now = now()
        val zone = zone()
        val state = load(store)
        for (key in keys) {
            state.active.removeAll { it.key == key }
            if (!state.seen.containsKey(key)) {
                // Dose tomada antes do horário: marca como tratada para não tocar.
                val parts = OccurrenceKeys.parse(key)
                val slot = parts?.let { snapshot.slot(it.slotId) }
                val at = if (parts != null && slot != null) {
                    OccurrenceCalculator.instantOf(slot.copy(time = parts.time), parts.date, zone)
                } else {
                    now
                }
                state.seen[key] = at
            }
        }
        save(store, state)
        Notifications.cancelPreAlert(context)
        store.preAlertedKey = null
        val result = schedule(context, store, snapshot, state, now, zone)
        Notifications.refreshLate(context, state.active, snapshot)
        Notifications.cancelFallback(context)
        AlarmState.notifyChanged()
        result
    }

    fun scheduleTest(context: Context, delaySeconds: Int): Result = synchronized(lock) {
        val store = AlarmStore(context)
        store.testAt = now() + delaySeconds.coerceAtLeast(1) * 1000L
        val state = load(store)
        schedule(context, store, store.snapshot(), state, now(), zone())
    }

    fun activeList(context: Context): List<ActiveOccurrence> = synchronized(lock) {
        AlarmStore(context).active()
    }

    fun snapshot(context: Context): Snapshot = synchronized(lock) { AlarmStore(context).snapshot() }

    fun settings(context: Context): AlarmSettings = snapshot(context).settings

    fun nextInfo(context: Context): Result = synchronized(lock) {
        val store = AlarmStore(context)
        Result(store.nextMainAt.takeIf { it > 0 }, store.nextPreAt.takeIf { it > 0 }, store.exactFallback)
    }

    /** Ocorrências no intervalo, com o estado conhecido pelo motor. */
    fun listOccurrences(context: Context, from: Long, to: Long): List<Map<String, Any?>> = synchronized(lock) {
        val store = AlarmStore(context)
        val snapshot = store.snapshot()
        val active = store.active().associateBy { it.key }
        val seen = store.seen()
        val now = now()
        OccurrenceCalculator.between(snapshot.slots, from, to, zone()).map { occ ->
            val state = when {
                active.containsKey(occ.key) -> "active"
                seen.containsKey(occ.key) -> "handled"
                occ.at > now -> "upcoming"
                else -> "past"
            }
            mapOf(
                "key" to occ.key,
                "slotId" to occ.slot.id,
                "medId" to occ.slot.medId,
                "medName" to occ.slot.medName,
                "dose" to occ.slot.dose,
                "scheduledAt" to occ.at,
                "state" to state,
            )
        }
    }

    fun drainJournal(context: Context): List<Map<String, Any>> = synchronized(lock) {
        AlarmStore(context).journal().map { it.toMap() }
    }

    fun ackJournal(context: Context, upToId: Long) = synchronized(lock) {
        AlarmStore(context).ackJournal(upToId)
    }

    // ---- AlarmManager ----

    private fun schedule(
        context: Context,
        store: AlarmStore,
        snapshot: Snapshot,
        state: EngineState,
        now: Long,
        zone: ZoneId,
    ): Result {
        val mainAt = AlarmPlanner.nextMainAt(snapshot, state, store.testAt, now, zone)
        var fallback = false
        if (mainAt != null) {
            fallback = !setMain(context, mainAt)
            store.nextMainAt = mainAt
        } else {
            cancel(context, RC_MAIN, ACTION_FIRE_MAIN)
            store.nextMainAt = 0
        }
        store.exactFallback = fallback

        var preAt: Long? = null
        val group = AlarmPlanner.nextGroup(snapshot, state, now, zone)
        val preMin = snapshot.settings.preAlertMin
        if (preMin > 0 && group.isNotEmpty()) {
            val at = group.first().at
            val candidate = at - preMin * AlarmPlanner.MINUTE_MS
            if (candidate > now + AlarmPlanner.TOLERANCE_MS) {
                setPre(context, candidate)
                preAt = candidate
            } else {
                cancel(context, RC_PRE, ACTION_FIRE_PRE)
                val key = group.first().key
                if (store.preAlertedKey != key) {
                    Notifications.showPreAlert(context, group, at, candidate)
                    store.preAlertedKey = key
                }
            }
        } else {
            cancel(context, RC_PRE, ACTION_FIRE_PRE)
        }
        store.nextPreAt = preAt ?: 0
        scheduleTick(context, needsTick(store, state, group, now))
        return Result(mainAt, preAt, fallback)
    }

    private fun receiverIntent(context: Context, requestCode: Int, action: String): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            requestCode,
            Intent(context, AlarmReceiver::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    /** Retorna true se conseguiu agendar como alarme exato. */
    private fun setMain(context: Context, at: Long): Boolean {
        val am = context.getSystemService(AlarmManager::class.java)
        val op = receiverIntent(context, RC_MAIN, ACTION_FIRE_MAIN)
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        if (canExact) {
            try {
                val show = PendingIntent.getActivity(
                    context,
                    RC_SHOW,
                    Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                am.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), op)
                return true
            } catch (e: SecurityException) {
                Log.e(TAG, "setAlarmClock negado", e)
            }
        }
        // Degradado: pode atrasar alguns minutos no Doze. O Diagnóstico mostra alerta vermelho.
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, op)
        return false
    }

    private fun setPre(context: Context, at: Long) {
        val am = context.getSystemService(AlarmManager::class.java)
        val op = receiverIntent(context, RC_PRE, ACTION_FIRE_PRE)
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        try {
            if (canExact) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, op)
                return
            }
        } catch (e: SecurityException) {
            Log.e(TAG, "setExactAndAllowWhileIdle negado", e)
        }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, op)
    }

    private fun cancel(context: Context, requestCode: Int, action: String) {
        context.getSystemService(AlarmManager::class.java).cancel(receiverIntent(context, requestCode, action))
    }
}
