package com.eduardodadalt.mediquese.alarm.engine

import com.eduardodadalt.mediquese.alarm.model.ActiveOccurrence
import com.eduardodadalt.mediquese.alarm.model.AlarmSettings
import com.eduardodadalt.mediquese.alarm.model.Occurrence
import com.eduardodadalt.mediquese.alarm.model.Snapshot
import java.time.ZoneId

/** Estado mutável do motor, carregado do [com.eduardodadalt.mediquese.alarm.store.AlarmStore]. */
class EngineState(
    var lastEvaluatedAt: Long,
    val active: MutableList<ActiveOccurrence>,
    val seen: MutableMap<String, Long>,
) {
    /** Eventos gerados nesta rodada, ainda sem id de journal. */
    val events = mutableListOf<Pair<String, ActiveOccurrence>>()
}

/**
 * Regras puras do motor de alarme (sem dependência de Android), testáveis em JVM.
 *
 * Fluxo: [claimDue] transforma ocorrências vencidas em doses ativas com toque imediato;
 * [selectRing] escolhe quais tocar agora e agenda a repetição; [nextMainAt] calcula o
 * próximo disparo do alarme principal (próxima dose, repetição ou teste).
 */
object AlarmPlanner {
    /** Margem para alarmes entregues alguns milissegundos antes do horário. */
    const val TOLERANCE_MS = 1_500L
    const val MINUTE_MS = 60_000L
    const val HOUR_MS = 60 * MINUTE_MS
    const val SEEN_RETENTION_MS = 72 * HOUR_MS
    const val ACTIVE_MAX_AGE_MS = 24 * HOUR_MS

    const val EVENT_FIRED = "fired"
    const val EVENT_MISSED = "missed"

    /**
     * Reivindica as ocorrências entre a última avaliação e agora (limitadas à janela de
     * recuperação) que ainda não foram tratadas. Cobre o caso normal (o alarme disparou) e
     * o celular desligado ou sem energia no horário. Retorna as novas doses ativas.
     */
    fun claimDue(snapshot: Snapshot, state: EngineState, now: Long, zone: ZoneId): List<ActiveOccurrence> {
        state.seen.entries.removeAll { it.value < now - SEEN_RETENTION_MS }

        if (state.lastEvaluatedAt <= 0) {
            // Primeira execução: nada do passado deve tocar.
            state.lastEvaluatedAt = now
            return emptyList()
        }

        val recoveryStart = now - snapshot.settings.missedRecoveryHours * HOUR_MS
        val from = maxOf(state.lastEvaluatedAt + 1, recoveryStart)
        val to = now + TOLERANCE_MS
        val claimed = mutableListOf<ActiveOccurrence>()
        if (from <= to) {
            for (occ in OccurrenceCalculator.between(snapshot.slots, from, to, zone)) {
                if (state.seen.containsKey(occ.key)) continue
                claimed.add(claim(state, occ, now))
            }
        }
        // Relógio adiantado ou atrasado: a próxima avaliação parte do horário atual; as
        // chaves em [EngineState.seen] impedem que a mesma dose toque duas vezes.
        state.lastEvaluatedAt = now
        return claimed
    }

    private fun claim(state: EngineState, occ: Occurrence, now: Long): ActiveOccurrence {
        // Uma dose nova do mesmo remédio substitui a anterior não confirmada, que vira
        // "perdida". Isso evita que ela tome duas doses juntas.
        val superseded = state.active.filter { it.medId == occ.slot.medId && it.scheduledAt < occ.at }
        superseded.forEach { state.events.add(EVENT_MISSED to it) }
        state.active.removeAll(superseded)

        val active = ActiveOccurrence(
            key = occ.key,
            slotId = occ.slot.id,
            medId = occ.slot.medId,
            medName = occ.slot.medName,
            dose = occ.slot.dose,
            scheduledAt = occ.at,
            firedAt = now,
            ringCount = 0,
            lastRangAt = 0,
            nextRingAt = now,
        )
        state.active.add(active)
        state.seen[occ.key] = occ.at
        state.events.add(EVENT_FIRED to active)
        return active
    }

    /** Remove doses de remédios excluídos/desativados e as muito antigas. */
    fun expire(snapshot: Snapshot, state: EngineState, now: Long) {
        // Sem snapshot válido (versão 0) não dá para saber quais remédios existem: mantém tudo.
        val medIds = if (snapshot.version > 0) snapshot.slots.map { it.medId }.toSet() else null
        val removed = state.active.filter {
            (medIds != null && it.medId !in medIds) || it.scheduledAt < now - ACTIVE_MAX_AGE_MS
        }
        removed.forEach { state.events.add(EVENT_MISSED to it) }
        state.active.removeAll(removed)
    }

    /**
     * Seleciona as doses que devem tocar agora e já agenda a próxima repetição de cada uma,
     * antes de o som começar: assim a repetição sobrevive a uma falha no toque.
     *
     * A repetição conta a partir do FIM do toque. Como aqui o toque ainda vai começar, a
     * reserva fica em "duração do toque + intervalo"; quando o toque termina de fato,
     * [onRingStopped] a antecipa para "agora + intervalo".
     */
    fun selectRing(state: EngineState, settings: AlarmSettings, now: Long): List<ActiveOccurrence> {
        val result = mutableListOf<ActiveOccurrence>()
        val updated = state.active.map { a ->
            val next = a.nextRingAt
            if (next != null && next <= now + TOLERANCE_MS) {
                val count = a.ringCount + 1
                val canRepeat = settings.reAlarmMaxCount == 0 || count <= settings.reAlarmMaxCount
                val u = a.copy(
                    ringCount = count,
                    lastRangAt = now,
                    nextRingAt = if (canRepeat) now + settings.ringDurationSec * 1000L + settings.reAlarmIntervalMin * MINUTE_MS else null,
                )
                result.add(u)
                u
            } else {
                a
            }
        }
        state.active.clear()
        state.active.addAll(updated)
        return result
    }

    /**
     * O toque terminou (silenciado ou por tempo): a próxima repetição passa a contar a partir de
     * agora. Só antecipa, nunca adia, então doses ainda não tocadas não são afetadas.
     */
    fun onRingStopped(state: EngineState, settings: AlarmSettings, now: Long) {
        val updated = state.active.map { a ->
            val next = a.nextRingAt ?: return@map a
            if (a.lastRangAt <= 0 || next <= now) return@map a
            a.copy(nextRingAt = minOf(next, now + settings.reAlarmIntervalMin * MINUTE_MS))
        }
        state.active.clear()
        state.active.addAll(updated)
    }

    /** Todas as ocorrências no primeiro horário futuro ainda não tratado. */
    fun nextGroup(snapshot: Snapshot, state: EngineState, now: Long, zone: ZoneId): List<Occurrence> {
        val first = OccurrenceCalculator.nextAfter(snapshot.slots, now, zone) { state.seen.containsKey(it) }
            ?: return emptyList()
        return OccurrenceCalculator.between(snapshot.slots, first.at, first.at, zone)
            .filter { !state.seen.containsKey(it.key) }
    }

    /** Próximo disparo do alarme principal, nunca no passado. */
    fun nextMainAt(snapshot: Snapshot, state: EngineState, testAt: Long, now: Long, zone: ZoneId): Long? {
        val candidates = mutableListOf<Long>()
        state.active.mapNotNullTo(candidates) { it.nextRingAt }
        nextGroup(snapshot, state, now, zone).firstOrNull()?.let { candidates.add(it.at) }
        if (testAt > 0) candidates.add(testAt)
        val min = candidates.minOrNull() ?: return null
        return maxOf(min, now + 1_000)
    }
}
