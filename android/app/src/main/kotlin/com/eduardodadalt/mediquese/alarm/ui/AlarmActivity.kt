package com.eduardodadalt.mediquese.alarm.ui

import android.app.Activity
import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.eduardodadalt.mediquese.MainActivity
import com.eduardodadalt.mediquese.R
import com.eduardodadalt.mediquese.alarm.engine.AlarmScheduler
import com.eduardodadalt.mediquese.alarm.engine.AlarmState
import com.eduardodadalt.mediquese.alarm.notify.Notifications
import com.eduardodadalt.mediquese.alarm.service.AlarmService
import com.eduardodadalt.mediquese.alarm.util.TimeText
import kotlin.math.max

/**
 * Tela cheia do alarme, exibida sobre a tela bloqueada. De propósito, NÃO tem botão para
 * marcar a dose como tomada: isso só pode ser feito dentro do app.
 */
class AlarmActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var clock: TextView
    private lateinit var meds: LinearLayout
    private lateinit var status: TextView
    private lateinit var silence: Button

    private val listener: () -> Unit = { render() }
    private val ticker = object : Runnable {
        override fun run() {
            render()
            handler.postDelayed(this, 15_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_alarm)

        val root = findViewById<View>(R.id.alarm_root)
        val basePadding = root.paddingLeft
        // Edge-to-edge (Android 15+): respeita as barras do sistema.
        root.setOnApplyWindowInsetsListener { v, insets ->
            @Suppress("DEPRECATION")
            v.setPadding(
                basePadding + insets.systemWindowInsetLeft,
                basePadding + insets.systemWindowInsetTop,
                basePadding + insets.systemWindowInsetRight,
                basePadding + insets.systemWindowInsetBottom,
            )
            insets
        }

        clock = findViewById(R.id.alarm_clock)
        meds = findViewById(R.id.alarm_meds)
        status = findViewById(R.id.alarm_status)
        silence = findViewById(R.id.alarm_silence)
        silence.setOnClickListener { AlarmService.silence(this) }
        findViewById<Button>(R.id.alarm_open_app).setOnClickListener { openApp() }
    }

    override fun onResume() {
        super.onResume()
        AlarmState.addListener(listener)
        handler.post(ticker)
    }

    override fun onPause() {
        super.onPause()
        // O som NÃO para ao sair da tela; só pelos botões ou pelo tempo configurado.
        AlarmState.removeListener(listener)
        handler.removeCallbacks(ticker)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val isVolume = event.keyCode == KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
        if (isVolume && AlarmState.ringing) {
            if (event.action == KeyEvent.ACTION_UP) AlarmService.silence(this)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun render() {
        val now = System.currentTimeMillis()
        clock.text = TimeText.format(now)

        val active = AlarmScheduler.activeList(this)
        val snapshot = AlarmScheduler.snapshot(this)
        meds.removeAllViews()
        if (AlarmState.testRinging) addLine("Teste do alarme", "Está tudo funcionando.")
        for (a in active.sortedBy { it.scheduledAt }) {
            val lateMin = max(0L, (now - a.scheduledAt) / 60_000)
            val timing = "Horário: ${TimeText.format(a.scheduledAt)}" +
                if (lateMin >= 1) " · atrasado $lateMin min" else ""
            val slot = snapshot.slot(a.slotId)
            val stock = if (slot?.stockLow == true && slot.stockLeft != null) {
                "\nAtenção: restam ${formatQty(slot.stockLeft)}"
            } else {
                ""
            }
            val title = if (a.dose.isBlank()) a.medName else "${a.medName}\n${a.dose}"
            addLine(title, timing + stock)
        }
        if (active.isEmpty() && !AlarmState.testRinging) {
            addLine("Nenhum remédio pendente", "")
        }

        silence.visibility = if (AlarmState.ringing) View.VISIBLE else View.GONE
        val nextRing = active.mapNotNull { it.nextRingAt }.minOrNull()
        status.text = when {
            AlarmState.ringing -> "Quando tomar, confirme no aplicativo."
            nextRing != null -> "Alarme silenciado. Se não confirmar no aplicativo, ele toca de novo às ${TimeText.format(nextRing)}."
            active.isNotEmpty() -> "Alarme silenciado. Confirme no aplicativo quando tomar."
            else -> ""
        }
    }

    private fun addLine(title: String, subtitle: String) {
        val t = TextView(this).apply {
            text = title
            setTextColor(getColor(R.color.alarm_text))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(12), 0, 0)
        }
        meds.addView(t)
        if (subtitle.isNotBlank()) {
            meds.addView(
                TextView(this).apply {
                    text = subtitle
                    setTextColor(getColor(R.color.alarm_text_secondary))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                },
            )
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun formatQty(v: Double): String =
        if (v == Math.floor(v)) "${v.toLong()}" else String.format(java.util.Locale("pt", "BR"), "%.1f", v)

    /** Silencia e abre o app na tela de confirmação. Não marca nada como tomado. */
    private fun openApp() {
        AlarmService.silence(this)
        val km = getSystemService(KeyguardManager::class.java)
        if (km != null && km.isKeyguardLocked) {
            km.requestDismissKeyguard(
                this,
                object : KeyguardManager.KeyguardDismissCallback() {
                    override fun onDismissSucceeded() {
                        startMain()
                    }
                },
            )
        } else {
            startMain()
        }
    }

    private fun startMain() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(Notifications.EXTRA_FROM_ALARM, true),
        )
        finish()
    }
}
