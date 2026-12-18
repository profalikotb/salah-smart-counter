package com.alikotb.salahcounter.sensors

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Delivers (t[s], gravity xyz [any unit], |linear acceleration| [g]) at ~50 Hz on a private HandlerThread.
 * Prefers the fused TYPE_GRAVITY + TYPE_LINEAR_ACCELERATION sensors; falls back to a low-passed accelerometer.
 */
class SensorSource(context: Context, private val onSample: (Double, Double, Double, Double, Double) -> Unit) : SensorEventListener {
    private val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val gravity = sm.getDefaultSensor(Sensor.TYPE_GRAVITY)
    private val linear = sm.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
    private val accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val fused = gravity != null && linear != null
    private var thread: HandlerThread? = null
    var handler: Handler? = null; private set

    private var lastLin = 0.0
    private val lp = DoubleArray(3); private var lpInit = false; private var lastT = 0.0

    val available get() = accel != null

    fun start() {
        val t = HandlerThread("salah-sensors", android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY).apply { start() }
        thread = t
        val h = Handler(t.looper); handler = h
        val period = 20_000 // µs = 50 Hz
        if (fused) {
            sm.registerListener(this, gravity, period, 0, h)
            sm.registerListener(this, linear, period, 0, h)
        } else {
            sm.registerListener(this, accel, period, 0, h)
        }
    }

    /** Unregisters, then runs [then] on the sensor thread after every already-queued sample was delivered. */
    fun stop(then: () -> Unit = {}) {
        sm.unregisterListener(this)
        val h = handler
        if (h == null) { then(); return }
        h.post {
            then()
            thread?.quitSafely(); thread = null; handler = null
        }
    }

    override fun onSensorChanged(e: SensorEvent) {
        val t = e.timestamp / 1e9
        when (e.sensor.type) {
            Sensor.TYPE_LINEAR_ACCELERATION -> {
                val x = e.values[0].toDouble(); val y = e.values[1].toDouble(); val z = e.values[2].toDouble()
                lastLin = sqrt(x * x + y * y + z * z) / SensorManager.GRAVITY_EARTH
            }
            Sensor.TYPE_GRAVITY -> onSample(t, e.values[0].toDouble(), e.values[1].toDouble(), e.values[2].toDouble(), lastLin)
            Sensor.TYPE_ACCELEROMETER -> {
                val v = doubleArrayOf(e.values[0].toDouble(), e.values[1].toDouble(), e.values[2].toDouble())
                val dt = if (lpInit) (t - lastT).coerceIn(0.001, 0.2) else 0.02
                lastT = t
                if (!lpInit) { v.copyInto(lp); lpInit = true }
                val a = 1 - exp(-dt / 0.3)
                for (i in 0..2) lp[i] += (v[i] - lp[i]) * a
                val d0 = v[0] - lp[0]; val d1 = v[1] - lp[1]; val d2 = v[2] - lp[2]
                onSample(t, lp[0], lp[1], lp[2], sqrt(d0 * d0 + d1 * d1 + d2 * d2) / SensorManager.GRAVITY_EARTH)
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
