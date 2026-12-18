package com.alikotb.salahcounter.engine

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** Replays the golden traces in shared/fixtures and checks the Kotlin port matches the JS reference exactly. */
class EngineFixtureTest {

    private fun fixturesDir(): File {
        val candidates = listOf("../../shared/fixtures", "../shared/fixtures", "shared/fixtures")
        return candidates.map { File(it) }.firstOrNull { File(it, "fixtures.json").exists() }
            ?: error("shared/fixtures not found from ${File(".").absolutePath}")
    }

    private fun vec(a: JSONArray?): DoubleArray? = a?.let { doubleArrayOf(it.getDouble(0), it.getDouble(1), it.getDouble(2)) }

    @Test
    fun goldenTracesMatchReference() {
        val dir = fixturesDir()
        val manifest = JSONArray(File(dir, "fixtures.json").readText())
        for (i in 0 until manifest.length()) {
            val f = manifest.getJSONObject(i)
            val profile = PocketProfile.fromId(f.getString("profile"))
            val calJson = f.optJSONObject("calibration")
            val cal = calJson?.let {
                Calibration(profile, vec(it.getJSONArray("stand"))!!, vec(it.optJSONArray("ruku")), vec(it.getJSONArray("sujood"))!!, vec(it.optJSONArray("sit")))
            }
            val engine = SalahEngine(profile, f.getInt("targetRakahs"), cal)
            File(dir, f.getString("file")).useLines { lines ->
                lines.drop(1).filter { it.isNotBlank() }.forEach { line ->
                    val p = line.split(',')
                    engine.push(p[0].toDouble(), p[1].toDouble(), p[2].toDouble(), p[3].toDouble(), p[4].toDouble())
                }
            }
            val r = engine.finish()
            val e = f.getJSONObject("expected")
            val name = f.getString("file")
            assertEquals("$name rakah", e.getInt("rakah"), r.rakah)
            assertEquals("$name sujood", e.getInt("sujood"), r.sujood)
            assertEquals("$name sahw", e.getInt("sahw"), r.sahw)
            assertEquals("$name tilawah", e.getInt("tilawah"), r.tilawah)
            println("$name -> rakah=${r.rakah} sujood=${r.sujood} sahw=${r.sahw} reliability=${r.reliability}")
        }
    }

    @Test
    fun calibrationQualityRatesThighAsGood() {
        val q = evaluateCalibration(Calibration(PocketProfile.RIGHT_THIGH,
            doubleArrayOf(0.0, -1.0, 0.0), doubleArrayOf(0.0, -0.997, -0.07), doubleArrayOf(0.0, -0.927, -0.375), doubleArrayOf(0.0, -0.087, -0.996)))
        assertEquals("good", q.rating)
        assertEquals(false, q.rukuDetectable)
    }
}
