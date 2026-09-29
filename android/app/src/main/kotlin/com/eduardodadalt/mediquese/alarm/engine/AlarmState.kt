package com.eduardodadalt.mediquese.alarm.engine

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArrayList

/** Estado em memória compartilhado entre o serviço, a tela do alarme e o Flutter. */
object AlarmState {
    @Volatile
    var ringing: Boolean = false

    @Volatile
    var testRinging: Boolean = false

    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    /** Recebe eventos para o Flutter ("activeChanged", "journalAvailable", ...). */
    @Volatile
    var eventSink: ((String) -> Unit)? = null

    fun addListener(l: () -> Unit) {
        listeners.add(l)
    }

    fun removeListener(l: () -> Unit) {
        listeners.remove(l)
    }

    fun notifyChanged(event: String = "activeChanged") {
        main.post {
            listeners.forEach { runCatching { it() } }
            eventSink?.let { sink -> runCatching { sink(event) } }
        }
    }
}
