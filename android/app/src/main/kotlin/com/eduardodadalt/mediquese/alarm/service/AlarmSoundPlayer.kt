package com.eduardodadalt.mediquese.alarm.service

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.eduardodadalt.mediquese.R
import com.eduardodadalt.mediquese.alarm.model.AlarmSettings
import com.eduardodadalt.mediquese.alarm.store.AlarmStore
import java.io.File
import kotlin.math.ceil

/**
 * Toca o alarme no stream de alarme (USAGE_ALARM): soa no modo silencioso/vibrar e sai pelo
 * alto-falante mesmo com fone conectado.
 *
 * Cadeia de reserva: som escolhido (cópia local) → som embutido → ToneGenerator.
 */
class AlarmSoundPlayer(private val context: Context) {
    private val am = context.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())

    private var player: MediaPlayer? = null
    private var tone: ToneGenerator? = null
    private var focusRequest: AudioFocusRequest? = null

    private var originalVolume = -1
    private var volumeWeSet = -1

    private var rampStartedAt = 0L
    private var gradualMs = 0L
    private var running = false

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            applyVolume()
            handler.postDelayed(this, TICK_MS)
        }
    }

    fun start(settings: AlarmSettings) {
        stop()
        running = true
        forceVolume(settings.forceVolumePct)
        requestFocus()
        gradualMs = settings.gradualSec * 1000L
        rampStartedAt = SystemClock.elapsedRealtime()

        val custom = AlarmStore.customSoundFile(context)
        val started = (custom.exists() && startPlayer(custom)) || startPlayer(null)
        if (!started) startTone()
        applyVolume()
        handler.postDelayed(tick, TICK_MS)
    }

    fun stop() {
        running = false
        handler.removeCallbacksAndMessages(null)
        player?.let {
            runCatching { it.stop() }
            runCatching { it.release() }
        }
        player = null
        tone?.let {
            runCatching { it.stopTone() }
            runCatching { it.release() }
        }
        tone = null
        abandonFocus()
        restoreVolume()
    }

    private fun startPlayer(file: File?): Boolean {
        val mp = MediaPlayer()
        return try {
            mp.setAudioAttributes(ALARM_ATTRS)
            if (file != null) {
                mp.setDataSource(file.absolutePath)
            } else {
                context.resources.openRawResourceFd(R.raw.alarm).use { afd ->
                    mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                }
            }
            mp.isLooping = true
            mp.setOnErrorListener { _, what, extra ->
                Log.e(TAG, "MediaPlayer erro $what/$extra (custom=${file != null})")
                handler.post { onPlayerError(file != null) }
                true
            }
            mp.prepare()
            mp.setVolume(0f, 0f)
            mp.start()
            player = mp
            true
        } catch (e: Exception) {
            Log.e(TAG, "Falha ao tocar ${file ?: "som embutido"}", e)
            runCatching { mp.release() }
            false
        }
    }

    private fun onPlayerError(wasCustom: Boolean) {
        if (!running) return
        player?.let { runCatching { it.release() } }
        player = null
        if (!(wasCustom && startPlayer(null))) startTone()
        applyVolume()
    }

    private fun startTone() {
        try {
            tone = ToneGenerator(AudioManager.STREAM_ALARM, ToneGenerator.MAX_VOLUME).also {
                it.startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Falha no ToneGenerator", e)
        }
    }

    /** Em ligação toca baixinho (como o relógio do Android); fora dela, sobe gradualmente. */
    private fun applyVolume() {
        val mp = player ?: return
        val inCall = am.mode == AudioManager.MODE_IN_CALL || am.mode == AudioManager.MODE_IN_COMMUNICATION
        val v = if (inCall) {
            IN_CALL_VOLUME
        } else if (gradualMs <= 0) {
            1f
        } else {
            val elapsed = SystemClock.elapsedRealtime() - rampStartedAt
            (MIN_RAMP_VOLUME + (1f - MIN_RAMP_VOLUME) * elapsed / gradualMs).coerceIn(MIN_RAMP_VOLUME, 1f)
        }
        runCatching { mp.setVolume(v, v) }
    }

    private fun forceVolume(pct: Int) {
        try {
            val max = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            val target = ceil(max * pct.coerceIn(30, 100) / 100.0).toInt().coerceIn(1, max)
            val current = am.getStreamVolume(AudioManager.STREAM_ALARM)
            if (current < target) {
                am.setStreamVolume(AudioManager.STREAM_ALARM, target, 0)
                originalVolume = current
                volumeWeSet = target
            }
        } catch (e: SecurityException) {
            // Alguns modos Não Perturbe bloqueiam a alteração de volume.
            Log.w(TAG, "Não foi possível ajustar o volume do alarme", e)
        }
    }

    private fun restoreVolume() {
        if (originalVolume < 0) return
        try {
            if (am.getStreamVolume(AudioManager.STREAM_ALARM) == volumeWeSet) {
                am.setStreamVolume(AudioManager.STREAM_ALARM, originalVolume, 0)
            }
        } catch (e: SecurityException) {
        }
        originalVolume = -1
        volumeWeSet = -1
    }

    private fun requestFocus() {
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(ALARM_ATTRS)
            // Perder o foco não interrompe o alarme.
            .setOnAudioFocusChangeListener { }
            .build()
        runCatching { am.requestAudioFocus(req) }
        focusRequest = req
    }

    private fun abandonFocus() {
        focusRequest?.let { runCatching { am.abandonAudioFocusRequest(it) } }
        focusRequest = null
    }

    companion object {
        private const val TAG = "AlarmSoundPlayer"
        private const val TICK_MS = 1_000L
        private const val MIN_RAMP_VOLUME = 0.25f
        private const val IN_CALL_VOLUME = 0.08f

        val ALARM_ATTRS: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
    }
}
