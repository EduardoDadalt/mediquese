package com.eduardodadalt.mediquese.alarm.model

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** Configurações do alarme enviadas pelo Flutter. */
data class AlarmSettings(
    val preAlertMin: Int = 5,
    val ringDurationSec: Int = 180,
    /** Minutos entre o fim de um toque (silenciado ou encerrado) e o próximo. */
    val reAlarmIntervalMin: Int = 3,
    /** Quantidade máxima de repetições após o primeiro toque; 0 = sem limite. */
    val reAlarmMaxCount: Int = 0,
    val missedRecoveryHours: Int = 12,
    val forceVolumePct: Int = 80,
    val gradualSec: Int = 30,
    val vibrate: Boolean = true,
) {
    companion object {
        fun fromJson(o: JSONObject?): AlarmSettings {
            if (o == null) return AlarmSettings()
            val d = AlarmSettings()
            return AlarmSettings(
                preAlertMin = o.optInt("preAlertMin", d.preAlertMin).coerceIn(0, 120),
                ringDurationSec = o.optInt("ringDurationSec", d.ringDurationSec).coerceIn(30, 1800),
                reAlarmIntervalMin = o.optInt("reAlarmIntervalMin", d.reAlarmIntervalMin).coerceIn(1, 240),
                reAlarmMaxCount = o.optInt("reAlarmMaxCount", d.reAlarmMaxCount).coerceAtLeast(0),
                missedRecoveryHours = o.optInt("missedRecoveryHours", d.missedRecoveryHours).coerceIn(1, 48),
                forceVolumePct = o.optInt("forceVolumePct", d.forceVolumePct).coerceIn(30, 100),
                gradualSec = o.optInt("gradualSec", d.gradualSec).coerceIn(0, 300),
                vibrate = o.optBoolean("vibrate", d.vibrate),
            )
        }
    }
}

/** Um horário de um remédio (ex.: Losartana às 08:00, todos os dias). */
data class Slot(
    val id: String,
    val medId: Long,
    val medName: String,
    val dose: String,
    val time: LocalTime,
    /** Dias da semana ISO (1 = segunda ... 7 = domingo). Vazio = todos os dias. */
    val weekdays: Set<Int>,
    val start: LocalDate?,
    val end: LocalDate?,
    val stockLeft: Double?,
    val stockLow: Boolean,
)

data class Snapshot(
    val version: Long,
    val settings: AlarmSettings,
    val slots: List<Slot>,
) {
    fun slot(id: String): Slot? = slots.firstOrNull { it.id == id }

    companion object {
        val EMPTY = Snapshot(0, AlarmSettings(), emptyList())

        private val TIME = DateTimeFormatter.ofPattern("HH:mm")

        fun parse(json: String?): Snapshot {
            if (json.isNullOrBlank()) return EMPTY
            val root = JSONObject(json)
            val slots = mutableListOf<Slot>()
            val arr = root.optJSONArray("slots") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val s = arr.getJSONObject(i)
                val weekdays = mutableSetOf<Int>()
                s.optJSONArray("weekdays")?.let { w ->
                    for (j in 0 until w.length()) weekdays.add(w.getInt(j))
                }
                slots.add(
                    Slot(
                        id = s.getString("id"),
                        medId = s.getLong("medId"),
                        medName = s.getString("medName"),
                        dose = s.optString("dose", ""),
                        time = LocalTime.parse(s.getString("time"), TIME),
                        weekdays = weekdays,
                        start = s.optDateOrNull("start"),
                        end = s.optDateOrNull("end"),
                        stockLeft = if (s.isNull("stockLeft") || !s.has("stockLeft")) null else s.getDouble("stockLeft"),
                        stockLow = s.optBoolean("stockLow", false),
                    ),
                )
            }
            return Snapshot(
                version = root.optLong("version", 0),
                settings = AlarmSettings.fromJson(root.optJSONObject("settings")),
                slots = slots,
            )
        }

        private fun JSONObject.optDateOrNull(name: String): LocalDate? {
            if (!has(name) || isNull(name)) return null
            val v = optString(name, "")
            return if (v.isBlank()) null else LocalDate.parse(v)
        }
    }
}
