package com.eduardodadalt.mediquese.alarm.engine

import com.eduardodadalt.mediquese.alarm.model.Occurrence
import com.eduardodadalt.mediquese.alarm.model.OccurrenceKeys
import com.eduardodadalt.mediquese.alarm.model.Slot
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Cálculo puro das ocorrências dos horários. É a única implementação desta regra no app:
 * o Flutter consulta as ocorrências por aqui, via canal nativo.
 */
object OccurrenceCalculator {

    fun isActiveOn(slot: Slot, date: LocalDate): Boolean {
        if (slot.start != null && date.isBefore(slot.start)) return false
        if (slot.end != null && date.isAfter(slot.end)) return false
        return slot.weekdays.isEmpty() || date.dayOfWeek.value in slot.weekdays
    }

    /**
     * Instante do horário na data. No horário de verão, um horário inexistente (lacuna)
     * é empurrado para frente e um horário repetido usa o primeiro deslocamento.
     */
    fun instantOf(slot: Slot, date: LocalDate, zone: ZoneId): Long =
        ZonedDateTime.of(date, slot.time, zone).toInstant().toEpochMilli()

    fun occurrence(slot: Slot, date: LocalDate, zone: ZoneId): Occurrence =
        Occurrence(OccurrenceKeys.of(slot.id, date, slot.time), slot, date, instantOf(slot, date, zone))

    /** Ocorrências com instante em [fromMs, toMs], ordenadas por horário. */
    fun between(slots: List<Slot>, fromMs: Long, toMs: Long, zone: ZoneId): List<Occurrence> {
        if (toMs < fromMs) return emptyList()
        val fromDate = Instant.ofEpochMilli(fromMs).atZone(zone).toLocalDate().minusDays(1)
        val toDate = Instant.ofEpochMilli(toMs).atZone(zone).toLocalDate().plusDays(1)
        val result = mutableListOf<Occurrence>()
        for (slot in slots) {
            var d = fromDate
            while (!d.isAfter(toDate)) {
                if (isActiveOn(slot, d)) {
                    val occ = occurrence(slot, d, zone)
                    if (occ.at in fromMs..toMs) result.add(occ)
                }
                d = d.plusDays(1)
            }
        }
        return result.sortedWith(compareBy({ it.at }, { it.key }))
    }

    /** Primeira ocorrência com instante > afterMs cuja chave não é ignorada por [skip]. */
    fun nextAfter(
        slots: List<Slot>,
        afterMs: Long,
        zone: ZoneId,
        skip: (String) -> Boolean = { false },
    ): Occurrence? {
        var best: Occurrence? = null
        val afterDate = Instant.ofEpochMilli(afterMs).atZone(zone).toLocalDate().minusDays(1)
        for (slot in slots) {
            var d = if (slot.start != null && slot.start.isAfter(afterDate)) slot.start else afterDate
            // Dias da semana repetem a cada 7 dias; 16 dias cobrem duas semanas completas,
            // mesmo quando a ocorrência da primeira semana é ignorada (dose tomada antes).
            var remaining = 16
            while (remaining-- > 0) {
                if (slot.end != null && d.isAfter(slot.end)) break
                if (isActiveOn(slot, d)) {
                    val occ = occurrence(slot, d, zone)
                    if (occ.at > afterMs && !skip(occ.key)) {
                        val b = best
                        if (b == null || occ.at < b.at || (occ.at == b.at && occ.key < b.key)) best = occ
                        break
                    }
                }
                d = d.plusDays(1)
            }
        }
        return best
    }
}
