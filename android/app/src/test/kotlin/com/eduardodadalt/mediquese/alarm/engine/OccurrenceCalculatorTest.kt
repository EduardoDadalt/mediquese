package com.eduardodadalt.mediquese.alarm.engine

import com.eduardodadalt.mediquese.alarm.model.Slot
import com.eduardodadalt.mediquese.alarm.model.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class OccurrenceCalculatorTest {
    private val sp = ZoneId.of("America/Sao_Paulo")

    private fun slot(
        id: String = "s1",
        time: String = "08:00",
        weekdays: Set<Int> = emptySet(),
        start: LocalDate? = null,
        end: LocalDate? = null,
        medId: Long = 1,
    ) = Slot(id, medId, "Remédio $id", "1 comprimido", LocalTime.parse(time), weekdays, start, end, null, false)

    private fun at(s: String, zone: ZoneId = sp): Long =
        LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun nextAfter_sameDayWhenBeforeTime() {
        val next = OccurrenceCalculator.nextAfter(listOf(slot()), at("2026-09-25T07:00"), sp)!!
        assertEquals(at("2026-09-25T08:00"), next.at)
        assertEquals("s1|2026-09-25|08:00", next.key)
    }

    @Test
    fun nextAfter_nextDayWhenPastTime() {
        val next = OccurrenceCalculator.nextAfter(listOf(slot()), at("2026-09-25T08:00"), sp)!!
        assertEquals(at("2026-09-26T08:00"), next.at)
    }

    @Test
    fun nextAfter_respectsWeekdays() {
        // 2026-09-25 é sexta-feira; só segundas (1).
        val next = OccurrenceCalculator.nextAfter(listOf(slot(weekdays = setOf(1))), at("2026-09-25T09:00"), sp)!!
        assertEquals(at("2026-09-28T08:00"), next.at)
    }

    @Test
    fun nextAfter_skipsHandledKeyAndFindsFollowingWeek() {
        val s = slot(weekdays = setOf(1))
        val next = OccurrenceCalculator.nextAfter(listOf(s), at("2026-09-25T09:00"), sp) { it == "s1|2026-09-28|08:00" }!!
        assertEquals(at("2026-10-05T08:00"), next.at)
    }

    @Test
    fun nextAfter_respectsStartAndEnd() {
        val future = slot(start = LocalDate.parse("2026-10-10"))
        assertEquals(at("2026-10-10T08:00"), OccurrenceCalculator.nextAfter(listOf(future), at("2026-09-25T09:00"), sp)!!.at)

        val ended = slot(end = LocalDate.parse("2026-09-25"))
        assertNull(OccurrenceCalculator.nextAfter(listOf(ended), at("2026-09-25T09:00"), sp))
    }

    @Test
    fun nextAfter_picksEarliestAcrossSlots() {
        val slots = listOf(slot("a", "20:00"), slot("b", "12:00"))
        assertEquals("b|2026-09-25|12:00", OccurrenceCalculator.nextAfter(slots, at("2026-09-25T09:00"), sp)!!.key)
    }

    @Test
    fun between_isInclusiveAndSorted() {
        val slots = listOf(slot("a", "20:00"), slot("b", "08:00"))
        val list = OccurrenceCalculator.between(slots, at("2026-09-25T08:00"), at("2026-09-26T08:00"), sp)
        assertEquals(listOf("b|2026-09-25|08:00", "a|2026-09-25|20:00", "b|2026-09-26|08:00"), list.map { it.key })
    }

    @Test
    fun dstGap_movesForward() {
        // Nova York: 2026-03-08 às 02:30 não existe (02:00 -> 03:00).
        val ny = ZoneId.of("America/New_York")
        val s = slot(time = "02:30")
        val next = OccurrenceCalculator.nextAfter(listOf(s), at("2026-03-08T00:00", ny), ny)!!
        assertEquals(ZonedDateTime.of(LocalDate.parse("2026-03-08"), LocalTime.parse("03:30"), ny).toInstant().toEpochMilli(), next.at)
        assertEquals("s1|2026-03-08|02:30", next.key)
    }

    @Test
    fun dstOverlap_singleOccurrence() {
        // Nova York: 2026-11-01 01:30 acontece duas vezes; deve gerar só uma ocorrência.
        val ny = ZoneId.of("America/New_York")
        val list = OccurrenceCalculator.between(listOf(slot(time = "01:30")), at("2026-11-01T00:00", ny), at("2026-11-01T04:00", ny), ny)
        assertEquals(1, list.size)
    }

    @Test
    fun snapshotParse_roundTrip() {
        val json = """
            {"version":7,"settings":{"preAlertMin":5,"reAlarmIntervalMin":10,"forceVolumePct":10},
             "slots":[{"id":"s1","medId":3,"medName":"Losartana","dose":"1 comp","time":"08:00",
               "weekdays":[1,2,3],"start":"2026-09-01","end":null,"stockLeft":8,"stockLow":true}]}
        """.trimIndent()
        val s = Snapshot.parse(json)
        assertEquals(7, s.version)
        assertEquals(30, s.settings.forceVolumePct) // limitado ao mínimo seguro
        assertEquals(setOf(1, 2, 3), s.slots.first().weekdays)
        assertNull(s.slots.first().end)
        assertTrue(s.slots.first().stockLow)
    }
}
