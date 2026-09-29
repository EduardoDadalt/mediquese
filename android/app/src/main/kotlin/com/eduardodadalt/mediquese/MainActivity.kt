package com.eduardodadalt.mediquese

import android.content.Intent
import android.os.Bundle
import com.eduardodadalt.mediquese.alarm.AlarmBridge
import com.eduardodadalt.mediquese.alarm.engine.AlarmScheduler
import com.eduardodadalt.mediquese.alarm.notify.Notifications
import com.eduardodadalt.mediquese.alarm.watchdog.Watchdog
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import java.util.concurrent.Executors

class MainActivity : FlutterActivity() {
    private var bridge: AlarmBridge? = null

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        bridge = AlarmBridge(this, flutterEngine.dartExecutor.binaryMessenger).also {
            it.handleIntent(intent)
        }
    }

    override fun cleanUpFlutterEngine(flutterEngine: FlutterEngine) {
        bridge?.dispose()
        bridge = null
        super.cleanUpFlutterEngine(flutterEngine)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Notifications.ensureChannels(this)
        // Cada abertura do app revalida os alarmes (ex.: depois de um "forçar parada").
        val app = applicationContext
        startupExecutor.execute {
            runCatching { AlarmScheduler.rescheduleAll(app, "app_open") }
            Watchdog.ensureScheduled(app)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        bridge?.handleIntent(intent)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (bridge?.onActivityResult(requestCode, resultCode, data) == true) return
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (bridge?.onRequestPermissionsResult(requestCode, grantResults) == true) return
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
    }

    companion object {
        private val startupExecutor = Executors.newSingleThreadExecutor()
    }
}
