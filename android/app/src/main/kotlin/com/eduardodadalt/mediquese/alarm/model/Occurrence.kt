package com.eduardodadalt.mediquese.alarm.model

import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** Uma ocorrência calculada de um horário: o slot em uma data específica. */
data class Occurrence(
    val key: String,
    val slot: Slot,
    val date: LocalDate,
    /** Instante do horário em epoch millis. */
    val at: Long,
)

object OccurrenceKeys {
    private val TIME = DateTimeFormatter.ofPattern("HH:mm")

    /** Chave determinística baseada em data e hora locais: "slotId|2026-09-25|08:00". */
    fun of(slotId: String, date: LocalDate, time: LocalTime): String =
        "$slotId|$date|${time.format(TIME)}"

    data class Parts(val slotId: String, val date: LocalDate, val time: LocalTime)

    fun parse(key: String): Parts? {
        val p = key.split('|')
        if (p.size != 3) return null
        return try {
            Parts(p[0], LocalDate.parse(p[1]), LocalTime.parse(p[2], TIME))
        } catch (e: Exception) {
            null
        }
    }
}

/** Dose que já disparou e ainda não foi confirmada como tomada no app. */
data class ActiveOccurrence(
    val key: String,
    val slotId: String,
    val medId: Long,
    val medName: String,
    val dose: String,
    val scheduledAt: Long,
    val firedAt: Long,
    val ringCount: Int,
    val lastRangAt: Long,
    /** Próximo toque (primeiro ou repetição). Nulo quando as repetições acabaram. */
    val nextRingAt: Long?,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("key", key)
        .put("slotId", slotId)
        .put("medId", medId)
        .put("medName", medName)
        .put("dose", dose)
        .put("scheduledAt", scheduledAt)
        .put("firedAt", firedAt)
        .put("ringCount", ringCount)
        .put("lastRangAt", lastRangAt)
        .put("nextRingAt", nextRingAt ?: JSONObject.NULL)

    companion object {
        fun fromJson(o: JSONObject) = ActiveOccurrence(
            key = o.getString("key"),
            slotId = o.getString("slotId"),
            medId = o.getLong("medId"),
            medName = o.getString("medName"),
            dose = o.optString("dose", ""),
            scheduledAt = o.getLong("scheduledAt"),
            firedAt = o.optLong("firedAt", 0),
            ringCount = o.optInt("ringCount", 0),
            lastRangAt = o.optLong("lastRangAt", 0),
            nextRingAt = if (o.isNull("nextRingAt")) null else o.getLong("nextRingAt"),
        )
    }
}

/** Evento registrado pelo lado nativo para o Flutter copiar para o histórico. */
data class JournalEntry(
    val id: Long,
    /** "fired" (disparou) ou "missed" (expirou sem confirmação). */
    val type: String,
    val key: String,
    val slotId: String,
    val medId: Long,
    val medName: String,
    val dose: String,
    val scheduledAt: Long,
    val at: Long,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("type", type)
        .put("key", key)
        .put("slotId", slotId)
        .put("medId", medId)
        .put("medName", medName)
        .put("dose", dose)
        .put("scheduledAt", scheduledAt)
        .put("at", at)

    fun toMap(): Map<String, Any> = mapOf(
        "id" to id,
        "type" to type,
        "key" to key,
        "slotId" to slotId,
        "medId" to medId,
        "medName" to medName,
        "dose" to dose,
        "scheduledAt" to scheduledAt,
        "at" to at,
    )

    companion object {
        fun fromJson(o: JSONObject) = JournalEntry(
            id = o.getLong("id"),
            type = o.getString("type"),
            key = o.getString("key"),
            slotId = o.optString("slotId", ""),
            medId = o.optLong("medId", 0),
            medName = o.optString("medName", ""),
            dose = o.optString("dose", ""),
            scheduledAt = o.getLong("scheduledAt"),
            at = o.getLong("at"),
        )
    }
}
