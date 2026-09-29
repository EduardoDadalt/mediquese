package com.eduardodadalt.mediquese.alarm

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.eduardodadalt.mediquese.alarm.diag.Diagnostics
import com.eduardodadalt.mediquese.alarm.engine.AlarmScheduler
import com.eduardodadalt.mediquese.alarm.engine.AlarmState
import com.eduardodadalt.mediquese.alarm.notify.Notifications
import com.eduardodadalt.mediquese.alarm.service.AlarmService
import com.eduardodadalt.mediquese.alarm.store.AlarmStore
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.io.File
import java.util.concurrent.Executors

/** Ponte entre o Flutter e o motor de alarme nativo. */
class AlarmBridge(private val activity: Activity, messenger: BinaryMessenger) : MethodChannel.MethodCallHandler {
    private val main = Handler(Looper.getMainLooper())
    private val context = activity.applicationContext
    private val channel = MethodChannel(messenger, CHANNEL)
    private val events = EventChannel(messenger, "$CHANNEL/events")

    private var pendingPermission: MethodChannel.Result? = null
    private var pendingSound: MethodChannel.Result? = null

    @Volatile
    private var launchedFromAlarm = false

    init {
        channel.setMethodCallHandler(this)
        events.setStreamHandler(
            object : EventChannel.StreamHandler {
                override fun onListen(arguments: Any?, sink: EventChannel.EventSink) {
                    AlarmState.eventSink = { event -> sink.success(event) }
                }

                override fun onCancel(arguments: Any?) {
                    AlarmState.eventSink = null
                }
            },
        )
    }

    fun dispose() {
        channel.setMethodCallHandler(null)
        events.setStreamHandler(null)
        AlarmState.eventSink = null
    }

    fun handleIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(Notifications.EXTRA_FROM_ALARM, false) == true) {
            launchedFromAlarm = true
            intent.removeExtra(Notifications.EXTRA_FROM_ALARM)
            AlarmState.notifyChanged("launchFromAlarm")
        }
    }

    /** Executa fora da thread principal e responde nela. */
    private fun background(result: MethodChannel.Result, block: () -> Any?) {
        executor.execute {
            try {
                val value = block()
                main.post { result.success(value) }
            } catch (t: Throwable) {
                Log.e(TAG, "Erro no canal", t)
                main.post { result.error("native_error", t.message, t.stackTraceToString()) }
            }
        }
    }

    override fun onMethodCall(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "syncSnapshot" -> {
                val json = call.argument<String>("json") ?: return result.error("bad_args", "json", null)
                background(result) { AlarmScheduler.syncSnapshot(context, json).toMap() }
            }
            "rescheduleAll" -> background(result) { AlarmScheduler.rescheduleAll(context, "flutter").toMap() }
            "listOccurrences" -> {
                val from = call.argument<Number>("from")!!.toLong()
                val to = call.argument<Number>("to")!!.toLong()
                background(result) { AlarmScheduler.listOccurrences(context, from, to) }
            }
            "getActiveOccurrences" -> background(result) {
                AlarmScheduler.activeList(context).map {
                    mapOf(
                        "key" to it.key,
                        "slotId" to it.slotId,
                        "medId" to it.medId,
                        "medName" to it.medName,
                        "dose" to it.dose,
                        "scheduledAt" to it.scheduledAt,
                        "firedAt" to it.firedAt,
                        "ringCount" to it.ringCount,
                        "nextRingAt" to it.nextRingAt,
                    )
                }
            }
            "markTaken" -> {
                val keys = call.argument<List<String>>("keys") ?: emptyList()
                background(result) {
                    val r = AlarmScheduler.markTaken(context, keys).toMap()
                    AlarmService.sync()
                    r
                }
            }
            "silenceRinging" -> {
                AlarmService.silence(context)
                result.success(null)
            }
            "isRinging" -> result.success(AlarmState.ringing)
            "drainJournal" -> background(result) { AlarmScheduler.drainJournal(context) }
            "ackJournal" -> {
                val upTo = call.argument<Number>("upToId")!!.toLong()
                background(result) { AlarmScheduler.ackJournal(context, upTo); null }
            }
            "getDiagnostics" -> background(result) { Diagnostics.collect(context) }
            "openSettings" -> result.success(Diagnostics.openSettings(activity, call.argument<String>("target") ?: ""))
            "requestNotificationPermission" -> requestNotificationPermission(result)
            "pickAlarmSound" -> pickAlarmSound(result)
            "resetAlarmSound" -> {
                AlarmStore.customSoundFile(context).delete()
                result.success(null)
            }
            "testAlarm" -> {
                val delay = call.argument<Number>("delaySeconds")?.toInt() ?: 10
                background(result) { AlarmScheduler.scheduleTest(context, delay).toMap() }
            }
            "getLaunchAction" -> {
                val from = launchedFromAlarm
                launchedFromAlarm = false
                result.success(mapOf("fromAlarm" to from))
            }
            "notifyLowStock" -> {
                Notifications.showLowStock(
                    context,
                    call.argument<Number>("medId")!!.toLong(),
                    call.argument<String>("medName") ?: "",
                    call.argument<String>("left") ?: "",
                )
                result.success(null)
            }
            else -> result.notImplemented()
        }
    }

    // ---- Permissão de notificação (Android 13+) ----

    private fun requestNotificationPermission(result: MethodChannel.Result) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        ) {
            result.success(true)
            return
        }
        pendingPermission?.success(false)
        pendingPermission = result
        ActivityCompat.requestPermissions(activity, arrayOf(Manifest.permission.POST_NOTIFICATIONS), RC_NOTIFICATIONS)
    }

    fun onRequestPermissionsResult(requestCode: Int, grantResults: IntArray): Boolean {
        if (requestCode != RC_NOTIFICATIONS) return false
        val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
        pendingPermission?.success(granted)
        pendingPermission = null
        return true
    }

    // ---- Escolha do som do alarme ----

    private fun pickAlarmSound(result: MethodChannel.Result) {
        pendingSound?.success(null)
        pendingSound = result
        val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "Som do alarme")
        try {
            activity.startActivityForResult(intent, RC_SOUND)
        } catch (e: Exception) {
            pendingSound = null
            result.error("no_picker", "Seletor de sons indisponível", null)
        }
    }

    fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != RC_SOUND) return false
        val result = pendingSound ?: return true
        pendingSound = null
        if (resultCode != Activity.RESULT_OK) {
            result.success(null)
            return true
        }
        @Suppress("DEPRECATION")
        var uri: Uri? = data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
        if (uri == null) {
            result.success(null)
            return true
        }
        if (uri == Settings.System.DEFAULT_ALARM_ALERT_URI) {
            uri = RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_ALARM) ?: uri
        }
        val picked = uri
        background(result) { storeSound(picked) }
        return true
    }

    /**
     * Copia o som para o armazenamento device-protected, para tocar mesmo antes do primeiro
     * desbloqueio e sem depender de permissões de URI. Valida antes de substituir.
     */
    private fun storeSound(uri: Uri): Map<String, Any?> {
        val target = AlarmStore.customSoundFile(context)
        val tmp = File(target.parentFile, "${target.name}.tmp")
        context.contentResolver.openInputStream(uri).use { input ->
            requireNotNull(input) { "Não foi possível ler o som" }
            tmp.outputStream().use { input.copyTo(it) }
        }
        val mp = MediaPlayer()
        try {
            mp.setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build(),
            )
            mp.setDataSource(tmp.absolutePath)
            mp.prepare()
        } catch (e: Exception) {
            tmp.delete()
            throw IllegalStateException("O som escolhido não pode ser tocado", e)
        } finally {
            mp.release()
        }
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
        val title = runCatching { RingtoneManager.getRingtone(context, uri)?.getTitle(context) }.getOrNull()
        return mapOf("name" to (title ?: "Som personalizado"))
    }

    companion object {
        private const val TAG = "AlarmBridge"
        const val CHANNEL = "com.eduardodadalt.mediquese/alarm"
        private const val RC_NOTIFICATIONS = 7001
        private const val RC_SOUND = 7002
        private val executor = Executors.newSingleThreadExecutor()
    }
}
