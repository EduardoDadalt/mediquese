package com.eduardodadalt.mediquese.alarm.ui

import android.animation.Keyframe
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.app.Activity
import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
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
    private lateinit var icon: ImageView
    private lateinit var halo: View
    private lateinit var scroll: ScrollView
    private lateinit var content: View
    private lateinit var title: View
    private var compactLevel = 0
    private var swing: ObjectAnimator? = null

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
        icon = findViewById(R.id.alarm_icon)
        halo = findViewById(R.id.alarm_halo)
        scroll = findViewById(R.id.alarm_scroll)
        content = findViewById(R.id.alarm_content)
        title = findViewById(R.id.alarm_title)
        // A área útil muda com as barras do sistema e quando o botão "Silenciar" some.
        scroll.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) scroll.post { fitToScreen() }
        }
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
        updateSwing(false)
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
        if (AlarmState.testRinging) addMed("Teste do alarme", "", "Está tudo funcionando.", late = false, stock = "")
        for (a in active.sortedBy { it.scheduledAt }) {
            val lateMin = max(0L, (now - a.scheduledAt) / 60_000)
            val timing = "Horário: ${TimeText.format(a.scheduledAt)}" +
                if (lateMin >= 1) ", atrasado $lateMin min" else ""
            val slot = snapshot.slot(a.slotId)
            val stock = if (slot?.stockLow == true && slot.stockLeft != null) {
                "Atenção: restam ${formatQty(slot.stockLeft)}"
            } else {
                ""
            }
            addMed(a.medName, a.dose, timing, late = lateMin >= 1, stock = stock)
        }
        if (active.isEmpty() && !AlarmState.testRinging) {
            meds.addView(
                TextView(this).apply {
                    text = "Nenhum remédio pendente"
                    gravity = Gravity.CENTER
                    setTextColor(getColor(R.color.alarm_text_secondary))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
                },
            )
        }

        silence.visibility = if (AlarmState.ringing) View.VISIBLE else View.GONE
        updateSwing(AlarmState.ringing)
        scroll.post { fitToScreen() }
        val nextRing = active.mapNotNull { it.nextRingAt }.minOrNull()
        status.text = when {
            AlarmState.ringing -> "Quando tomar, confirme no aplicativo."
            nextRing != null -> "Alarme silenciado. Se não confirmar no aplicativo, ele toca de novo às ${TimeText.format(nextRing)}."
            active.isNotEmpty() -> "Alarme silenciado. Confirme no aplicativo quando tomar."
            else -> ""
        }
    }

    private fun addMed(name: String, dose: String, timing: String, late: Boolean, stock: String) {
        val item = layoutInflater.inflate(R.layout.alarm_med_item, meds, false)
        item.findViewById<TextView>(R.id.med_name).text = name
        item.findViewById<TextView>(R.id.med_dose).showOrHide(dose)
        item.findViewById<TextView>(R.id.med_timing).apply {
            showOrHide(timing)
            if (late) setTextColor(getColor(R.color.alarm_late))
        }
        item.findViewById<TextView>(R.id.med_stock).showOrHide(stock)
        meds.addView(item)
    }

    /**
     * Garante espaço para os remédios: se o conteúdo não couber sem rolar, esconde o despertador,
     * depois diminui o relógio (a hora também está na barra de status) e por fim esconde o título.
     * Se ainda não couber, o conteúdo rola, com a barra de rolagem sempre visível ao lado.
     */
    private fun fitToScreen() {
        val available = scroll.height - scroll.paddingTop - scroll.paddingBottom
        val width = scroll.width - scroll.paddingLeft - scroll.paddingRight
        if (available <= 0 || width <= 0) return
        val widthSpec = View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY)
        val heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        for (level in 0..MAX_COMPACT) {
            applyCompact(level)
            content.measure(widthSpec, heightSpec)
            if (content.measuredHeight <= available) break
        }
        // Só reserva espaço para a barra de rolagem quando há o que rolar.
        val barSpace = if (content.measuredHeight > available) dp(12) else 0
        if (content.paddingRight != barSpace) content.setPadding(0, 0, barSpace, 0)
    }

    /** 0 = completo, 1 = sem o despertador, 2 = relógio menor, 3 = sem o título. */
    private fun applyCompact(level: Int) {
        if (level == compactLevel) return
        compactLevel = level
        halo.visibility = if (level >= 1) View.GONE else View.VISIBLE
        clock.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (level >= 2) 56f else 88f)
        title.visibility = if (level >= 3) View.GONE else View.VISIBLE
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun TextView.showOrHide(value: String) {
        text = value
        visibility = if (value.isBlank()) View.GONE else View.VISIBLE
    }

    /** Balança o despertador enquanto toca, como um relógio de sino. Respeita "remover animações". */
    private fun updateSwing(ringing: Boolean) {
        val shouldSwing = ringing && ValueAnimator.areAnimatorsEnabled()
        if (shouldSwing == (swing != null)) return
        if (!shouldSwing) {
            swing?.cancel()
            swing = null
            icon.rotation = 0f
            return
        }
        // Chacoalha por ~0,6 s e descansa até completar 1,4 s.
        val angles = floatArrayOf(0f, -12f, 12f, -12f, 12f, -10f, 10f, -6f, 6f, 0f)
        val frames = angles.mapIndexed { i, deg -> Keyframe.ofFloat(i * 0.05f, deg) } + Keyframe.ofFloat(1f, 0f)
        swing = ObjectAnimator.ofPropertyValuesHolder(
            icon,
            PropertyValuesHolder.ofKeyframe(View.ROTATION, *frames.toTypedArray()),
        ).apply {
            duration = 1_400
            repeatCount = ValueAnimator.INFINITE
            start()
        }
    }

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

    private companion object {
        /** Último nível de [applyCompact]. */
        const val MAX_COMPACT = 3
    }
}
