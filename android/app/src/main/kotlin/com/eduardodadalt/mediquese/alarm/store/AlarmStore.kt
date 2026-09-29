package com.eduardodadalt.mediquese.alarm.store

import android.content.Context
import android.content.SharedPreferences
import com.eduardodadalt.mediquese.alarm.model.ActiveOccurrence
import com.eduardodadalt.mediquese.alarm.model.JournalEntry
import com.eduardodadalt.mediquese.alarm.model.Snapshot
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Estado persistente do motor de alarme, em armazenamento *device-protected*: fica legível
 * logo após a reinicialização, antes do primeiro desbloqueio (direct boot).
 *
 * Não é thread-safe por si só; todo acesso passa pelo lock do [com.eduardodadalt.mediquese.alarm.engine.AlarmScheduler].
 * As gravações usam commit() para chegar ao disco antes de o processo poder morrer.
 */
class AlarmStore(context: Context) {

    private val storageContext: Context = deviceProtected(context)
    private val prefs: SharedPreferences =
        storageContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var snapshotJson: String?
        get() = prefs.getString(K_SNAPSHOT, null)
        set(value) {
            prefs.edit().putString(K_SNAPSHOT, value).commit()
        }

    fun snapshot(): Snapshot = try {
        Snapshot.parse(snapshotJson)
    } catch (e: Exception) {
        Snapshot.EMPTY
    }

    var lastEvaluatedAt: Long
        get() = prefs.getLong(K_LAST_EVALUATED, 0)
        set(value) {
            prefs.edit().putLong(K_LAST_EVALUATED, value).commit()
        }

    var testAt: Long
        get() = prefs.getLong(K_TEST_AT, 0)
        set(value) {
            prefs.edit().putLong(K_TEST_AT, value).commit()
        }

    var preAlertedKey: String?
        get() = prefs.getString(K_PRE_ALERTED, null)
        set(value) {
            prefs.edit().putString(K_PRE_ALERTED, value).commit()
        }

    var nextMainAt: Long
        get() = prefs.getLong(K_NEXT_MAIN, 0)
        set(value) {
            prefs.edit().putLong(K_NEXT_MAIN, value).commit()
        }

    var nextPreAt: Long
        get() = prefs.getLong(K_NEXT_PRE, 0)
        set(value) {
            prefs.edit().putLong(K_NEXT_PRE, value).commit()
        }

    /** Verdadeiro quando o último agendamento não conseguiu usar alarme exato. */
    var exactFallback: Boolean
        get() = prefs.getBoolean(K_EXACT_FALLBACK, false)
        set(value) {
            prefs.edit().putBoolean(K_EXACT_FALLBACK, value).commit()
        }

    var lastRescheduleAt: Long
        get() = prefs.getLong(K_LAST_RESCHEDULE, 0)
        set(value) {
            prefs.edit().putLong(K_LAST_RESCHEDULE, value).commit()
        }

    var lastRescheduleReason: String?
        get() = prefs.getString(K_LAST_RESCHEDULE_REASON, null)
        set(value) {
            prefs.edit().putString(K_LAST_RESCHEDULE_REASON, value).commit()
        }

    // ---- Doses ativas (disparadas e ainda não confirmadas) ----

    fun active(): MutableList<ActiveOccurrence> {
        val raw = prefs.getString(K_ACTIVE, null) ?: return mutableListOf()
        return try {
            val arr = JSONArray(raw)
            MutableList(arr.length()) { ActiveOccurrence.fromJson(arr.getJSONObject(it)) }
        } catch (e: Exception) {
            mutableListOf()
        }
    }

    fun saveActive(list: List<ActiveOccurrence>) {
        val arr = JSONArray()
        list.sortedBy { it.scheduledAt }.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(K_ACTIVE, arr.toString()).commit()
    }

    // ---- Chaves já tratadas (disparadas ou tomadas): evitam tocar duas vezes ----

    fun seen(): MutableMap<String, Long> {
        val raw = prefs.getString(K_SEEN, null) ?: return mutableMapOf()
        return try {
            val o = JSONObject(raw)
            val map = mutableMapOf<String, Long>()
            o.keys().forEach { k -> map[k] = o.getLong(k) }
            map
        } catch (e: Exception) {
            mutableMapOf()
        }
    }

    fun saveSeen(map: Map<String, Long>) {
        val o = JSONObject()
        map.forEach { (k, v) -> o.put(k, v) }
        prefs.edit().putString(K_SEEN, o.toString()).commit()
    }

    // ---- Journal para o histórico do Flutter ----

    fun journal(): List<JournalEntry> {
        val raw = prefs.getString(K_JOURNAL, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            List(arr.length()) { JournalEntry.fromJson(arr.getJSONObject(it)) }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun appendJournal(entries: List<JournalEntry>) {
        if (entries.isEmpty()) return
        val all = journal() + entries
        // Limite de segurança caso o app fique muito tempo sem ser aberto.
        val trimmed = if (all.size > MAX_JOURNAL) all.takeLast(MAX_JOURNAL) else all
        val arr = JSONArray()
        trimmed.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(K_JOURNAL, arr.toString()).commit()
    }

    fun nextJournalId(): Long {
        val id = prefs.getLong(K_JOURNAL_SEQ, 0) + 1
        prefs.edit().putLong(K_JOURNAL_SEQ, id).commit()
        return id
    }

    fun ackJournal(upToId: Long) {
        val remaining = journal().filter { it.id > upToId }
        val arr = JSONArray()
        remaining.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(K_JOURNAL, arr.toString()).commit()
    }

    companion object {
        private const val PREFS = "mediquese_alarm"
        private const val K_SNAPSHOT = "snapshot"
        private const val K_LAST_EVALUATED = "last_evaluated_at"
        private const val K_TEST_AT = "test_at"
        private const val K_PRE_ALERTED = "pre_alerted_key"
        private const val K_NEXT_MAIN = "next_main_at"
        private const val K_NEXT_PRE = "next_pre_at"
        private const val K_EXACT_FALLBACK = "exact_fallback"
        private const val K_LAST_RESCHEDULE = "last_reschedule_at"
        private const val K_LAST_RESCHEDULE_REASON = "last_reschedule_reason"
        private const val K_ACTIVE = "active"
        private const val K_SEEN = "seen"
        private const val K_JOURNAL = "journal"
        private const val K_JOURNAL_SEQ = "journal_seq"
        private const val MAX_JOURNAL = 2000

        private const val SOUND_FILE = "alarm_sound"

        fun deviceProtected(context: Context): Context =
            context.createDeviceProtectedStorageContext()

        /** Cópia local do som escolhido, legível antes do primeiro desbloqueio. */
        fun customSoundFile(context: Context): File =
            File(deviceProtected(context).filesDir, SOUND_FILE)
    }
}
