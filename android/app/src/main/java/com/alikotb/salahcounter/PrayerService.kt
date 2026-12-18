package com.alikotb.salahcounter

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.content.ContextCompat
import com.alikotb.salahcounter.data.PrayerRecord
import com.alikotb.salahcounter.data.PrayerType
import com.alikotb.salahcounter.data.Settings
import com.alikotb.salahcounter.data.TraceRecorder
import com.alikotb.salahcounter.data.CalibrationStore
import com.alikotb.salahcounter.engine.EngineConfig
import com.alikotb.salahcounter.engine.EngineSnapshot
import com.alikotb.salahcounter.engine.SalahEngine
import com.alikotb.salahcounter.sensors.SensorSource
import kotlinx.coroutines.flow.MutableStateFlow

/** Process-wide session state observed by the UI. */
object SessionHub {
    val running = MutableStateFlow(false)
    val snapshot = MutableStateFlow<EngineSnapshot?>(null)
    val prayer = MutableStateFlow(PrayerType.FAJR)
    val draft = MutableStateFlow<PrayerRecord?>(null)
    val serviceError = MutableStateFlow<String?>(null)
    @Volatile var startedAt = 0L
}

/**
 * Foreground service (type "health") + partial wake lock: sensor processing continues with the screen
 * locked and the phone in a pocket. The engine is touched only on the sensor HandlerThread.
 */
class PrayerService : Service() {
    companion object {
        private const val ACTION_START = "start"; private const val ACTION_STOP = "stop"
        private const val EXTRA_PRAYER = "prayer"; private const val EXTRA_RAKAHS = "rakahs"
        private const val CHANNEL = "prayer"; private const val NOTIF_ID = 7

        fun start(ctx: Context, prayer: PrayerType, rakahs: Int) {
            val i = Intent(ctx, PrayerService::class.java).setAction(ACTION_START).putExtra(EXTRA_PRAYER, prayer.name).putExtra(EXTRA_RAKAHS, rakahs)
            ContextCompat.startForegroundService(ctx, i)
        }
        fun stop(ctx: Context) { ctx.startService(Intent(ctx, PrayerService::class.java).setAction(ACTION_STOP)) }
    }

    private var source: SensorSource? = null
    private var engine: SalahEngine? = null
    private var recorder: TraceRecorder? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var count = 0
    private var target = 0
    private var calibrated = false
    private lateinit var settings: Settings

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> begin(PrayerType.valueOf(intent.getStringExtra(EXTRA_PRAYER) ?: "FAJR"), intent.getIntExtra(EXTRA_RAKAHS, 2))
            ACTION_STOP -> end()
            else -> stopSelf()
        }
        return START_NOT_STICKY   // never silently restart a prayer count with lost state
    }

    private fun begin(prayer: PrayerType, rakahs: Int) {
        if (SessionHub.running.value) return
        settings = Settings(this)
        target = rakahs
        createChannel()
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIF_ID, notification(0, 0), ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH)
            else startForeground(NOTIF_ID, notification(0, 0))
        } catch (e: Exception) {
            SessionHub.serviceError.value = e.message ?: e.javaClass.simpleName
            stopSelf(); return
        }
        wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SalahCounter:prayer").apply { acquire(2 * 60 * 60 * 1000L) }

        val profile = settings.profile
        val cal = CalibrationStore(this).get(profile)
        calibrated = cal != null
        val haptics = settings.haptics
        val eng = SalahEngine(profile, rakahs, cal, EngineConfig(motionTolerance = settings.tolerance.toDouble())) { e ->
            if (e.type == "rakah") { updateNotification(); if (haptics) vibrate() }
            if (e.type == "sujood") updateNotification()
        }
        engine = eng
        recorder = if (settings.recordTraces) TraceRecorder(this, prayer.name.lowercase()) else null
        count = 0

        SessionHub.prayer.value = prayer
        SessionHub.startedAt = System.currentTimeMillis()
        SessionHub.snapshot.value = eng.snapshot()
        SessionHub.draft.value = null
        SessionHub.running.value = true

        val rec = recorder
        source = SensorSource(this) { t, gx, gy, gz, lin ->
            eng.push(t, gx, gy, gz, lin)
            rec?.append(t, gx, gy, gz, lin)
            if (++count % 10 == 0) SessionHub.snapshot.value = eng.snapshot()
        }.also { it.start() }
    }

    private fun end() {
        val src = source
        val eng = engine
        if (src == null || eng == null) { finishService(); return }
        source = null
        src.stop {
            // Runs on the sensor thread after all queued samples were processed.
            val r = eng.finish()
            recorder?.close()
            val started = SessionHub.startedAt
            SessionHub.snapshot.value = r
            SessionHub.draft.value = PrayerRecord(
                prayer = SessionHub.prayer.value, date = started, durationSec = (System.currentTimeMillis() - started) / 1000.0,
                targetRakahs = r.target, detectedRakahs = r.rakah, detectedSujood = r.sujood, sahw = r.sahw, tilawah = r.tilawah,
                inferredSujood = r.inferred, reliability = r.reliability, warnings = r.warnings.map { it.code }.distinct().sorted(),
                profile = settings.profile, calibrated = calibrated, interrupted = false, traceFile = recorder?.fileName
            )
            SessionHub.running.value = false
            finishService()
        }
    }

    private fun finishService() {
        wakeLock?.let { if (it.isHeld) it.release() }; wakeLock = null
        engine = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        // Process/system teardown while counting: release resources; UI shows the last snapshot.
        source?.stop(); source = null
        wakeLock?.let { if (it.isHeld) it.release() }
        if (SessionHub.running.value && SessionHub.draft.value == null) SessionHub.running.value = false
        super.onDestroy()
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW).apply {
            setSound(null, null); enableVibration(false); setShowBadge(false)
        })
    }

    private fun notification(rakah: Int, sujood: Int): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.notif_text, rakah.toString(), target.toString(), sujood.toString()))
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open)
            .setCategory(Notification.CATEGORY_SERVICE)
            .build()
    }

    private fun updateNotification() {
        val s = engine?.snapshot() ?: return
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification(s.rakah, s.sujood))
    }

    @Suppress("DEPRECATION")
    private fun vibrate() {
        val v: Vibrator = if (Build.VERSION.SDK_INT >= 31) getSystemService(VibratorManager::class.java).defaultVibrator
        else getSystemService(VIBRATOR_SERVICE) as Vibrator
        v.vibrate(VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE))
    }
}
