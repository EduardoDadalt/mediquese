package com.eduardodadalt.mediquese.alarm.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.eduardodadalt.mediquese.alarm.engine.AlarmScheduler
import com.eduardodadalt.mediquese.alarm.engine.AlarmState
import com.eduardodadalt.mediquese.alarm.notify.Notifications
import com.eduardodadalt.mediquese.alarm.ui.AlarmActivity
import com.eduardodadalt.mediquese.alarm.util.WakeLocks

/**
 * Serviço em primeiro plano que toca o alarme. Tipo systemExempted: é o tipo documentado
 * para apps de alarme com USE_EXACT_ALARM e não tem limite de tempo no Android 15/16.
 *
 * Um novo disparo durante o toque é mesclado na sessão atual (vários remédios no mesmo
 * horário, ou uma repetição enquanto outro remédio toca).
 */
class AlarmService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var player: AlarmSoundPlayer
    private lateinit var vibrator: AlarmVibrator
    private var wakeLock: PowerManager.WakeLock? = null
    private var ringing = false
    private var inForeground = false

    private val autoStop = Runnable { stopRinging() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        player = AlarmSoundPlayer(this)
        vibrator = AlarmVibrator(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val test = intent?.getBooleanExtra(EXTRA_TEST, false) == true
        if (test) AlarmState.testRinging = true

        // startForeground deve ser a primeira coisa a acontecer.
        if (!goForeground()) {
            Notifications.showFallbackRinging(this, AlarmScheduler.activeList(this), test)
            WakeLocks.release()
            stopSelf()
            return START_NOT_STICKY
        }

        when (intent?.action) {
            ACTION_RING -> startRinging()
            else -> stopRinging()
        }
        return START_NOT_STICKY
    }

    private fun goForeground(): Boolean {
        val notification = Notifications.buildRinging(this, AlarmScheduler.activeList(this), AlarmState.testRinging)
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    Notifications.ID_RING,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED,
                )
            } else {
                startForeground(Notifications.ID_RING, notification)
            }
            inForeground = true
            true
        } catch (e: Exception) {
            Log.e(TAG, "startForeground falhou", e)
            false
        }
    }

    private fun startRinging() {
        val settings = AlarmScheduler.settings(this)
        if (!ringing) {
            ringing = true
            AlarmState.ringing = true
            acquireWakeLock(settings.ringDurationSec * 1000L + 60_000L)
            player.start(settings)
            if (settings.vibrate) vibrator.start()
            showAlarmScreen()
        }
        // O wake lock do receiver pode ser liberado: o serviço já segura o próprio.
        WakeLocks.release()
        handler.removeCallbacks(autoStop)
        handler.postDelayed(autoStop, settings.ringDurationSec * 1000L)
        Notifications.refreshLate(this, emptyList(), AlarmScheduler.snapshot(this))
        AlarmState.notifyChanged()
    }

    /**
     * Com o celular desbloqueado e em uso, o Android mostra a tela cheia só como notificação.
     * Se o app estiver visível, ele pode abrir a tela do alarme diretamente; caso contrário o
     * sistema ignora o pedido e a notificação continua valendo.
     */
    private fun showAlarmScreen() {
        try {
            startActivity(
                Intent(this, AlarmActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION),
            )
        } catch (e: Exception) {
            Log.w(TAG, "Tela do alarme não pôde ser aberta diretamente", e)
        }
    }

    /** Para o som. As doses continuam ativas e a repetição continua agendada. */
    fun stopRinging() {
        handler.removeCallbacks(autoStop)
        if (ringing) {
            player.stop()
            vibrator.stop()
        }
        ringing = false
        AlarmState.ringing = false
        AlarmState.testRinging = false
        if (inForeground) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            inForeground = false
        }
        releaseWakeLock()
        WakeLocks.release()
        Notifications.cancelFallback(this)
        // Reagenda a repetição para "agora + intervalo" e posta a notificação de atraso.
        runCatching { AlarmScheduler.onRingStopped(this) }.onFailure {
            Log.e(TAG, "Falha ao reagendar após o toque", it)
            Notifications.refreshLate(this, AlarmScheduler.activeList(this), AlarmScheduler.snapshot(this))
        }
        AlarmState.notifyChanged()
        stopSelf()
    }

    /** Chamado quando doses foram confirmadas no app. */
    fun onActiveChanged() {
        val active = AlarmScheduler.activeList(this)
        if (ringing && active.isEmpty() && !AlarmState.testRinging) {
            stopRinging()
        } else if (ringing) {
            Notifications.buildRinging(this, active, AlarmState.testRinging).let {
                getSystemService(android.app.NotificationManager::class.java).notify(Notifications.ID_RING, it)
            }
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // systemExempted não tem timeout, mas se o sistema pedir, encerra sem travar o app.
        stopRinging()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (ringing) {
            player.stop()
            vibrator.stop()
            ringing = false
        }
        AlarmState.ringing = false
        AlarmState.testRinging = false
        releaseWakeLock()
        instance = null
        // Garante que a dose pendente continua visível mesmo se o serviço morrer.
        Notifications.refreshLate(this, AlarmScheduler.activeList(this), AlarmScheduler.snapshot(this))
        AlarmState.notifyChanged()
        super.onDestroy()
    }

    private fun acquireWakeLock(timeoutMs: Long) {
        val pm = getSystemService(PowerManager::class.java)
        val wl = wakeLock ?: pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mediquese:ringing").also {
            it.setReferenceCounted(false)
            wakeLock = it
        }
        wl.acquire(timeoutMs)
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
    }

    companion object {
        private const val TAG = "AlarmService"
        const val ACTION_RING = "com.eduardodadalt.mediquese.action.RING"
        const val EXTRA_TEST = "test"

        @Volatile
        var instance: AlarmService? = null
            private set

        /** Inicia o toque. Retorna false se o sistema recusar o serviço em primeiro plano. */
        fun ring(context: Context, test: Boolean): Boolean = try {
            val intent = Intent(context, AlarmService::class.java)
                .setAction(ACTION_RING)
                .putExtra(EXTRA_TEST, test)
            ContextCompat.startForegroundService(context, intent)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Não foi possível iniciar o serviço do alarme", e)
            false
        }

        /** Silencia o toque atual, se houver. */
        fun silence(context: Context) {
            val svc = instance
            if (svc != null) {
                Handler(Looper.getMainLooper()).post { svc.stopRinging() }
            } else {
                Notifications.cancelFallback(context)
                AlarmState.ringing = false
                AlarmState.notifyChanged()
            }
        }

        fun sync() {
            val svc = instance ?: return
            Handler(Looper.getMainLooper()).post { svc.onActiveChanged() }
        }
    }
}
