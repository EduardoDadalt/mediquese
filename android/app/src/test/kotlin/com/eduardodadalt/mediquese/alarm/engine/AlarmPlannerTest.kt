package com.eduardodadalt.mediquese.alarm.engine

import com.eduardodadalt.mediquese.alarm.model.AlarmSettings
import com.eduardodadalt.mediquese.alarm.model.Slot
import com.eduardodadalt.mediquese.alarm.model.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

class AlarmPlannerTest {
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val min = AlarmPlanner.MINUTE_MS

    private fun at(s: String): Long = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()

    private fun slot(id: String, time: String, medId: Long) =
        Slot(id, medId, "Remédio $medId", "", LocalTime.parse(time), emptySet(), null, null, null, false)

    private fun snapshot(vararg slots: Slot, settings: AlarmSettings = AlarmSettings()) =
        Snapshot(1, settings, slots.toList())

    private fun state(lastEvaluatedAt: Long) = EngineState(lastEvaluatedAt, mutableListOf(), mutableMapOf())

    @Test
    fun firstRun_claimsNothingFromThePast() {
        val st = state(0)
        val claimed = AlarmPlanner.claimDue(snapshot(slot("a", "08:00", 1)), st, at("2026-09-25T09:00"), zone)
        assertTrue(claimed.isEmpty())
        assertEquals(at("2026-09-25T09:00"), st.lastEvaluatedAt)
    }

    @Test
    fun alarmFire_claimsAndRingsOnce() {
        val snap = snapshot(slot("a", "08:00", 1), slot("b", "08:00", 2))
        val st = state(at("2026-09-25T07:00"))
        val now = at("2026-09-25T08:00")
        val claimed = AlarmPlanner.claimDue(snap, st, now, zone)
        assertEquals(2, claimed.size) // dois remédios no mesmo minuto ficam agrupados
        val ring = AlarmPlanner.selectRing(st, snap.settings, now)
        assertEquals(2, ring.size)
        // Reserva: duração do toque (3 min) + intervalo (3 min), antecipada quando o toque parar.
        assertEquals(now + 6 * min, ring.first().nextRingAt)

        // Um segundo disparo no mesmo minuto não cria nada novo.
        assertTrue(AlarmPlanner.claimDue(snap, st, now + 500, zone).isEmpty())
        assertTrue(AlarmPlanner.selectRing(st, snap.settings, now + 500).isEmpty())
    }

    @Test
    fun phoneOffDuringDose_recoversWithinWindow() {
        val snap = snapshot(slot("a", "08:00", 1))
        val st = state(at("2026-09-25T07:50"))
        val claimed = AlarmPlanner.claimDue(snap, st, at("2026-09-25T10:00"), zone)
        assertEquals(listOf("a|2026-09-25|08:00"), claimed.map { it.key })
    }

    @Test
    fun phoneOffTooLong_ignoresOutsideRecoveryWindow() {
        val snap = snapshot(slot("a", "08:00", 1), settings = AlarmSettings(missedRecoveryHours = 2))
        val st = state(at("2026-09-25T07:50"))
        assertTrue(AlarmPlanner.claimDue(snap, st, at("2026-09-25T12:00"), zone).isEmpty())
    }

    @Test
    fun clockSetBackwards_doesNotRingTwice() {
        val snap = snapshot(slot("a", "08:00", 1))
        val st = state(at("2026-09-25T07:00"))
        AlarmPlanner.claimDue(snap, st, at("2026-09-25T08:00"), zone)
        // Relógio volta para 07:30 e depois chega às 08:00 de novo.
        AlarmPlanner.claimDue(snap, st, at("2026-09-25T07:30"), zone)
        assertTrue(AlarmPlanner.claimDue(snap, st, at("2026-09-25T08:00"), zone).isEmpty())
    }

    @Test
    fun newDoseOfSameMed_supersedesOldOne() {
        val snap = snapshot(slot("a", "08:00", 1), slot("b", "20:00", 1))
        val st = state(at("2026-09-25T07:00"))
        AlarmPlanner.claimDue(snap, st, at("2026-09-25T08:00"), zone)
        AlarmPlanner.claimDue(snap, st, at("2026-09-25T20:00"), zone)
        assertEquals(listOf("b|2026-09-25|20:00"), st.active.map { it.key })
        assertTrue(st.events.any { it.first == AlarmPlanner.EVENT_MISSED && it.second.key == "a|2026-09-25|08:00" })
    }

    @Test
    fun reAlarm_stopsAfterMaxCount() {
        val snap = snapshot(slot("a", "08:00", 1), settings = AlarmSettings(reAlarmMaxCount = 1, reAlarmIntervalMin = 10))
        val st = state(at("2026-09-25T07:00"))
        var now = at("2026-09-25T08:00")
        AlarmPlanner.claimDue(snap, st, now, zone)
        val first = AlarmPlanner.selectRing(st, snap.settings, now).single()
        assertEquals(now + 3 * min + 10 * min, first.nextRingAt)
        now += 13 * min
        val second = AlarmPlanner.selectRing(st, snap.settings, now).single()
        assertNull(second.nextRingAt)
    }

    @Test
    fun ringStopped_countsIntervalFromStop() {
        val snap = snapshot(slot("a", "08:00", 1), slot("b", "09:00", 2))
        val st = state(at("2026-09-25T07:00"))
        val now = at("2026-09-25T08:00")
        AlarmPlanner.claimDue(snap, st, now, zone)
        AlarmPlanner.selectRing(st, snap.settings, now)
        // Silenciada 1 minuto depois: toca de novo 3 minutos após silenciar.
        AlarmPlanner.onRingStopped(st, snap.settings, now + min)
        assertEquals(now + 4 * min, st.active.single().nextRingAt)
        // Parar de novo mais tarde nunca adia a repetição.
        AlarmPlanner.onRingStopped(st, snap.settings, now + 3 * min)
        assertEquals(now + 4 * min, st.active.single().nextRingAt)
    }

    @Test
    fun nextMain_prefersEarliestOfDoseAndReAlarm() {
        val snap = snapshot(slot("a", "08:00", 1), slot("b", "08:05", 2))
        val st = state(at("2026-09-25T07:00"))
        val now = at("2026-09-25T08:00")
        AlarmPlanner.claimDue(snap, st, now, zone)
        AlarmPlanner.selectRing(st, snap.settings, now)
        assertEquals(at("2026-09-25T08:05"), AlarmPlanner.nextMainAt(snap, st, 0, now, zone))
    }

    @Test
    fun nextMain_neverInThePast() {
        val snap = snapshot(slot("a", "08:00", 1))
        val st = state(at("2026-09-25T07:00"))
        val now = at("2026-09-25T09:00")
        AlarmPlanner.claimDue(snap, st, now, zone) // recuperada: toca imediatamente
        val next = AlarmPlanner.nextMainAt(snap, st, 0, now, zone)!!
        assertTrue(next > now)
        assertTrue(next <= now + 2_000)
    }

    @Test
    fun expire_removesDeletedMedsOnlyWithValidSnapshot() {
        val st = state(at("2026-09-25T07:00"))
        AlarmPlanner.claimDue(snapshot(slot("a", "08:00", 1)), st, at("2026-09-25T08:00"), zone)
        AlarmPlanner.expire(Snapshot.EMPTY, st, at("2026-09-25T08:01"))
        assertEquals(1, st.active.size)
        AlarmPlanner.expire(snapshot(), st, at("2026-09-25T08:01"))
        assertTrue(st.active.isEmpty())
    }
}
