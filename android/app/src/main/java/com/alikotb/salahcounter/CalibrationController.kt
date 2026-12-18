package com.alikotb.salahcounter

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.alikotb.salahcounter.engine.Calibration
import com.alikotb.salahcounter.engine.CalibrationQuality
import com.alikotb.salahcounter.engine.CalibrationStep
import com.alikotb.salahcounter.engine.PocketProfile
import com.alikotb.salahcounter.engine.evaluateCalibration
import com.alikotb.salahcounter.sensors.SensorSource
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Guided calibration with the phone in the pocket: prepare countdown -> beep + vibration -> hold 4 s -> strong vibration.
 * The Activity keeps the screen on (FLAG_KEEP_SCREEN_ON) while this runs. Sound is allowed here (not prayer).
 */
class CalibrationController(private val context: Context) {
    enum class Phase { IDLE, PREPARE, HOLD, DONE, FAILED }
    data class State(val phase: Phase = Phase.IDLE, val step: Int = 0, val secondsLeft: Int = 0,
                     val quality: CalibrationQuality? = null, val pending: Calibration? = null)

    companion object { val STEPS = listOf("stand", "ruku", "sujood", "sit") }

    val state = MutableStateFlow(State())
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var current: CalibrationStep? = null
    private var source: SensorSource? = null
    private val results = HashMap<String, DoubleArray>()
    private var profile = PocketProfile.RIGHT_THIGH
    private var tick: Runnable? = null
    private val tone by lazy { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80) }

    fun begin(p: PocketProfile) {
        profile = p; results.clear()
        source = SensorSource(context) { t, gx, gy, gz, lin -> current?.push(t, gx, gy, gz, lin) }.also { it.start() }
        prepare(0, 8)
    }

    fun cancel() { teardown(); state.value = State() }

    private fun prepare(step: Int, seconds: Int) {
        state.value = State(Phase.PREPARE, step, seconds)
        countdown { hold(step) }
    }

    private fun hold(step: Int) {
        val s = CalibrationStep()
        current = s
        tone.startTone(ToneGenerator.TONE_PROP_BEEP, 150); vibrate(80)
        state.value = State(Phase.HOLD, step, 4)
        countdown {
            // Collect the result on the sensor thread so no queued sample is lost.
            val h = source?.handler
            val collect = Runnable {
                val r = s.result(); current = null
                main.post { stepDone(step, r?.vector) }
            }
            if (h != null) h.post(collect) else collect.run()
            Unit
        }
    }

    private fun stepDone(step: Int, v: DoubleArray?) {
        if (state.value.phase != Phase.HOLD) return
        if (v == null) { teardown(); state.value = State(Phase.FAILED, step); return }
        results[STEPS[step]] = v
        vibrate(300)
        if (step + 1 < STEPS.size) { prepare(step + 1, 5); return }
        val cal = Calibration(profile, results["stand"]!!, results["ruku"], results["sujood"]!!, results["sit"])
        teardown()
        state.value = State(Phase.DONE, step, 0, evaluateCalibration(cal), cal)
    }

    private fun countdown(then: () -> Unit) {
        tick?.let { main.removeCallbacks(it) }
        val r = object : Runnable {
            override fun run() {
                val st = state.value
                val left = st.secondsLeft - 1
                if (left <= 0) { tick = null; then(); return }
                state.value = st.copy(secondsLeft = left)
                main.postDelayed(this, 1000)
            }
        }
        tick = r
        main.postDelayed(r, 1000)
    }

    private fun teardown() {
        tick?.let { main.removeCallbacks(it) }; tick = null
        current = null
        source?.stop(); source = null
    }

    @Suppress("DEPRECATION")
    private fun vibrate(ms: Long) {
        val v: Vibrator = if (Build.VERSION.SDK_INT >= 31) context.getSystemService(VibratorManager::class.java).defaultVibrator
        else context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
    }
}
