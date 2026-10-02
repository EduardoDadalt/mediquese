package com.eduardodadalt.mediquese.alarm.notify

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.media.AudioAttributes
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.eduardodadalt.mediquese.MainActivity
import com.eduardodadalt.mediquese.R
import com.eduardodadalt.mediquese.alarm.engine.AlarmState
import com.eduardodadalt.mediquese.alarm.model.ActiveOccurrence
import com.eduardodadalt.mediquese.alarm.model.Occurrence
import com.eduardodadalt.mediquese.alarm.model.Snapshot
import com.eduardodadalt.mediquese.alarm.receiver.NotificationActionReceiver
import com.eduardodadalt.mediquese.alarm.ui.AlarmActivity
import com.eduardodadalt.mediquese.alarm.util.TimeText

object Notifications {
    private const val TAG = "Notifications"

    // Canais versionados: a importância de um canal não pode ser alterada depois de criado.
    const val CH_ALARM = "alarm_v1"
    const val CH_ALARM_FALLBACK = "alarm_fallback_v1"
    const val CH_PRE = "prealert_v1"
    const val CH_LATE = "late_v2"
    const val CH_STOCK = "stock_v2"

    // Versões antigas, com importância abaixo da máxima; apagadas em ensureChannels.
    private val LEGACY_CHANNELS = listOf("late_v1", "stock_v1")

    const val ID_RING = 1001
    const val ID_PRE = 1002
    const val ID_LATE = 1003
    const val ID_FALLBACK = 1004
    const val ID_STOCK_BASE = 2000

    const val EXTRA_FROM_ALARM = "fromAlarm"

    private const val PROGRESS_MAX = 1000

    private val ALARM_ATTRS: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        LEGACY_CHANNELS.forEach { nm.deleteNotificationChannel(it) }

        // Todos os canais usam IMPORTANCE_HIGH, a maior importância que o Android aplica
        // (IMPORTANCE_MAX não é usada pelo sistema).

        // O som do alarme vem do serviço (MediaPlayer em USAGE_ALARM), não do canal.
        nm.createNotificationChannel(
            NotificationChannel(CH_ALARM, "Alarme do remédio", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Tela de alarme no horário do remédio"
                setSound(null, null)
                enableVibration(false)
                setBypassDnd(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_ALARM_FALLBACK, "Alarme do remédio (reserva)", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Usado se o alarme principal não conseguir iniciar"
                setSound(rawAlarmUri(context), ALARM_ATTRS)
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 800, 600, 800, 600, 800)
                setBypassDnd(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_PRE, "Aviso antes do remédio", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Contagem regressiva alguns minutos antes do horário"
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_LATE, "Remédio atrasado", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Contador de atraso até confirmar no app"
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_STOCK, "Estoque de remédios", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Aviso quando o remédio está acabando"
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            },
        )
    }

    fun rawAlarmUri(context: Context): Uri =
        Uri.parse("${ContentResolver.SCHEME_ANDROID_RESOURCE}://${context.packageName}/${R.raw.alarm}")

    @Suppress("UNUSED_PARAMETER")
    private fun formatTime(context: Context, millis: Long): String = TimeText.format(millis)

    private fun alarmActivityIntent(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        10,
        Intent(context, AlarmActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    fun openAppIntent(context: Context, requestCode: Int = 11): PendingIntent = PendingIntent.getActivity(
        context,
        requestCode,
        Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_FROM_ALARM, true),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun actionIntent(context: Context, action: String, requestCode: Int): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            requestCode,
            Intent(context, NotificationActionReceiver::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun notify(context: Context, id: Int, notification: Notification) {
        try {
            NotificationManagerCompat.from(context).notify(id, notification)
        } catch (e: SecurityException) {
            // Sem permissão de notificação: o Diagnóstico mostra alerta vermelho.
            Log.e(TAG, "Sem permissão para notificar", e)
        }
    }

    private fun cancel(context: Context, id: Int) {
        NotificationManagerCompat.from(context).cancel(id)
    }

    private fun describe(active: List<ActiveOccurrence>, test: Boolean): Pair<String, String> {
        val names = active.map { if (it.dose.isBlank()) it.medName else "${it.medName} — ${it.dose}" }
        val lines = if (test) listOf("Teste do alarme") + names else names
        val title = when {
            test -> "Teste do alarme"
            active.size == 1 -> "Hora do remédio: ${active.first().medName}"
            else -> "Hora dos remédios (${active.size})"
        }
        return title to lines.joinToString("\n")
    }

    /** Notificação do serviço enquanto o alarme toca; abre a tela cheia do alarme. */
    fun buildRinging(context: Context, active: List<ActiveOccurrence>, test: Boolean): Notification {
        ensureChannels(context)
        val (title, text) = describe(active, test)
        val fullScreen = alarmActivityIntent(context)
        return NotificationCompat.Builder(context, CH_ALARM)
            .setSmallIcon(R.drawable.ic_stat_alarm)
            .setColor(context.getColor(R.color.notification_accent))
            .setContentTitle(title)
            .setContentText(text.lineSequence().firstOrNull() ?: "")
            .setStyle(NotificationCompat.BigTextStyle().bigText("$text\n\nConfirme no aplicativo quando tomar."))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setFullScreenIntent(fullScreen, true)
            .setContentIntent(fullScreen)
            .addAction(0, "Silenciar", actionIntent(context, NotificationActionReceiver.ACTION_SILENCE, 20))
            .setShowWhen(true)
            .setWhen(active.minOfOrNull { it.scheduledAt } ?: System.currentTimeMillis())
            .build()
    }

    /**
     * Reserva quando o serviço em primeiro plano não pode iniciar: toca pelo próprio canal,
     * com FLAG_INSISTENT (o som repete até a notificação ser tocada ou removida).
     */
    fun showFallbackRinging(context: Context, active: List<ActiveOccurrence>, test: Boolean) {
        ensureChannels(context)
        val (title, text) = describe(active, test)
        val fullScreen = alarmActivityIntent(context)
        val n = NotificationCompat.Builder(context, CH_ALARM_FALLBACK)
            .setSmallIcon(R.drawable.ic_stat_alarm)
            .setContentTitle(title)
            .setContentText(text.lineSequence().firstOrNull() ?: "")
            .setStyle(NotificationCompat.BigTextStyle().bigText("$text\n\nConfirme no aplicativo quando tomar."))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setSound(rawAlarmUri(context), AudioManager.STREAM_ALARM)
            .setFullScreenIntent(fullScreen, true)
            .setContentIntent(fullScreen)
            .setDeleteIntent(actionIntent(context, NotificationActionReceiver.ACTION_SILENCE, 21))
            .setAutoCancel(true)
            .build()
        n.flags = n.flags or Notification.FLAG_INSISTENT
        notify(context, ID_FALLBACK, n)
    }

    fun cancelFallback(context: Context) = cancel(context, ID_FALLBACK)

    /**
     * Conteúdo próprio das notificações com contador: número grande (Chronometer, atualizado
     * pelo próprio sistema a cada segundo) e barra de progresso (atualizada pelo tick).
     *
     * @param whenMillis instante de referência do contador (horário da dose).
     * @param progress fração de 0 a 1, ou nulo para esconder a barra.
     */
    private fun timerViews(
        context: Context,
        layout: Int,
        title: String,
        text: String,
        caption: String,
        whenMillis: Long,
        countDown: Boolean,
        progress: Float?,
        colorRes: Int,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, layout)
        views.setTextViewText(R.id.timer_title, title)
        if (layout == R.layout.notification_timer_big) {
            views.setTextViewText(R.id.timer_text, text)
            views.setTextViewText(R.id.timer_caption, caption)
        }
        // O Chronometer usa o relógio desde o boot; converte o horário de parede.
        val base = SystemClock.elapsedRealtime() + (whenMillis - System.currentTimeMillis())
        views.setChronometer(R.id.timer_chrono, base, null, true)
        views.setChronometerCountDown(R.id.timer_chrono, countDown)
        if (progress == null) {
            views.setViewVisibility(R.id.timer_progress, View.GONE)
        } else {
            views.setViewVisibility(R.id.timer_progress, View.VISIBLE)
            views.setProgressBar(R.id.timer_progress, PROGRESS_MAX, (progress.coerceIn(0f, 1f) * PROGRESS_MAX).toInt(), false)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                views.setColorStateList(R.id.timer_progress, "setProgressTintList", ColorStateList.valueOf(context.getColor(colorRes)))
            }
        }
        return views
    }

    private fun NotificationCompat.Builder.setTimerContent(
        context: Context,
        title: String,
        text: String,
        caption: String,
        whenMillis: Long,
        countDown: Boolean,
        progress: Float?,
        colorRes: Int,
    ): NotificationCompat.Builder {
        val small = timerViews(context, R.layout.notification_timer_small, title, text, caption, whenMillis, countDown, progress, colorRes)
        val big = timerViews(context, R.layout.notification_timer_big, title, text, caption, whenMillis, countDown, progress, colorRes)
        return setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomContentView(small)
            .setCustomHeadsUpContentView(small)
            .setCustomBigContentView(big)
            // Título e texto continuam definidos para acessibilidade e leitores de tela.
            .setContentTitle(title)
            .setContentText(caption)
            .setShowWhen(false)
    }

    fun isShowing(context: Context, id: Int): Boolean = try {
        context.getSystemService(NotificationManager::class.java).activeNotifications.any { it.id == id }
    } catch (e: Exception) {
        false
    }

    /**
     * Aviso prévio: contagem regressiva grande até o horário e barra que enche de
     * [startAt] (início do aviso) até [at] (hora do remédio).
     */
    fun showPreAlert(context: Context, group: List<Occurrence>, at: Long, startAt: Long) {
        if (group.isEmpty()) return
        ensureChannels(context)
        val now = System.currentTimeMillis()
        val time = formatTime(context, at)
        val title = if (group.size == 1) "${group.first().slot.medName} às $time" else "${group.size} remédios às $time"
        val text = group.joinToString("\n") {
            if (it.slot.dose.isBlank()) it.slot.medName else "${it.slot.medName} — ${it.slot.dose}"
        }
        val total = (at - startAt).coerceAtLeast(1)
        val progress = (now - startAt).toFloat() / total
        val n = NotificationCompat.Builder(context, CH_PRE)
            .setSmallIcon(R.drawable.ic_stat_alarm)
            .setColor(context.getColor(R.color.notification_accent))
            .setTimerContent(context, title, text, "O alarme vai tocar às $time", at, true, progress, R.color.notification_accent)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent(context, 12))
            .setTimeoutAfter((at - now).coerceAtLeast(0) + 2 * 60_000L)
            .build()
        notify(context, ID_PRE, n)
    }

    fun cancelPreAlert(context: Context) = cancel(context, ID_PRE)

    /**
     * Notificação de atraso: contador grande desde o horário da dose e barra que enche até o
     * próximo toque do alarme. É repostada por todos os caminhos (repetição, reagendamento,
     * watchdog, tick, app aberto e ao ser arrastada).
     */
    fun refreshLate(context: Context, active: List<ActiveOccurrence>, snapshot: Snapshot) {
        if (active.isEmpty()) {
            cancel(context, ID_LATE)
            return
        }
        if (AlarmState.ringing) {
            // Enquanto toca, a notificação do alarme já está visível.
            cancel(context, ID_LATE)
            return
        }
        ensureChannels(context)
        val now = System.currentTimeMillis()
        val sorted = active.sortedBy { it.scheduledAt }
        val first = sorted.first()
        val since = formatTime(context, first.scheduledAt)
        val title = if (sorted.size == 1) "Atrasado: ${first.medName}" else "${sorted.size} remédios atrasados"
        val text = sorted.joinToString("\n") {
            val dose = if (it.dose.isBlank()) "" else " — ${it.dose}"
            "${it.medName}$dose (${formatTime(context, it.scheduledAt)})"
        }
        // Barra do fim do último toque (próximo toque - intervalo) até o próximo toque.
        val next = sorted.filter { it.nextRingAt != null }.minByOrNull { it.nextRingAt!! }
        val progress: Float?
        val caption: String
        if (next != null) {
            val nextAt = next.nextRingAt!!
            val from = maxOf(nextAt - snapshot.settings.reAlarmIntervalMin * 60_000L, next.scheduledAt)
            progress = (now - from).toFloat() / (nextAt - from).coerceAtLeast(1)
            caption = "Era às $since · toca de novo às ${formatTime(context, nextAt)}"
        } else {
            progress = null
            caption = "Era às $since · abra o app e toque em TOMEI"
        }
        val builder = NotificationCompat.Builder(context, CH_LATE)
            .setSmallIcon(R.drawable.ic_stat_alarm)
            .setColor(context.getColor(R.color.notification_late))
            .setTimerContent(context, title, text, caption, first.scheduledAt, false, progress, R.color.notification_late)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent(context, 13))
            .setDeleteIntent(actionIntent(context, NotificationActionReceiver.ACTION_LATE_DELETED, 22))
        notify(context, ID_LATE, builder.build())
    }

    fun showLowStock(context: Context, medId: Long, medName: String, left: String) {
        ensureChannels(context)
        val n = NotificationCompat.Builder(context, CH_STOCK)
            .setSmallIcon(R.drawable.ic_stat_alarm)
            .setColor(context.getColor(R.color.notification_accent))
            .setContentTitle("$medName está acabando")
            .setContentText("Restam $left. Providencie mais.")
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openAppIntent(context, 14))
            .setAutoCancel(true)
            .build()
        notify(context, ID_STOCK_BASE + (medId % 1000).toInt(), n)
    }
}
