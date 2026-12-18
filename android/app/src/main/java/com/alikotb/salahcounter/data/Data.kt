package com.alikotb.salahcounter.data

import android.content.Context
import com.alikotb.salahcounter.engine.Calibration
import com.alikotb.salahcounter.engine.PocketProfile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

enum class PrayerType(val arabic: String, val english: String, val defaultRakahs: Int, val isFard: Boolean) {
    FAJR("الفجر", "Fajr", 2, true), DHUHR("الظهر", "Dhuhr", 4, true), ASR("العصر", "Asr", 4, true),
    MAGHRIB("المغرب", "Maghrib", 3, true), ISHA("العشاء", "Isha", 4, true),
    SUNNAH("سنة", "Sunnah", 2, false), WITR("الوتر", "Witr", 3, false), TAHAJJUD("التهجد", "Tahajjud", 2, false), CUSTOM("نافلة", "Nafl", 2, false);
    val bilingual get() = "$arabic — $english"
}

data class PrayerRecord(
    val id: String = UUID.randomUUID().toString(),
    val prayer: PrayerType,
    val date: Long,
    val durationSec: Double,
    val targetRakahs: Int,
    val detectedRakahs: Int,
    val detectedSujood: Int,
    val sahw: Int,
    val tilawah: Int,
    val inferredSujood: Int,
    val correctedRakahs: Int? = null,
    val correctedSujood: Int? = null,
    val reliability: Double,
    val warnings: List<String>,
    val notes: String = "",
    val profile: PocketProfile,
    val calibrated: Boolean,
    val interrupted: Boolean,
    val traceFile: String? = null
) {
    val finalRakahs get() = correctedRakahs ?: detectedRakahs
    val finalSujood get() = correctedSujood ?: detectedSujood
    val wasCorrected get() = correctedRakahs != null || correctedSujood != null

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("prayer", prayer.name); put("date", date); put("durationSec", durationSec)
        put("targetRakahs", targetRakahs); put("detectedRakahs", detectedRakahs); put("detectedSujood", detectedSujood)
        put("sahw", sahw); put("tilawah", tilawah); put("inferredSujood", inferredSujood)
        correctedRakahs?.let { put("correctedRakahs", it) }; correctedSujood?.let { put("correctedSujood", it) }
        put("reliability", reliability); put("warnings", JSONArray(warnings)); put("notes", notes)
        put("profile", profile.name); put("calibrated", calibrated); put("interrupted", interrupted)
        traceFile?.let { put("traceFile", it) }
    }

    companion object {
        fun fromJson(o: JSONObject) = PrayerRecord(
            id = o.getString("id"), prayer = PrayerType.valueOf(o.getString("prayer")), date = o.getLong("date"),
            durationSec = o.optDouble("durationSec", 0.0), targetRakahs = o.getInt("targetRakahs"),
            detectedRakahs = o.getInt("detectedRakahs"), detectedSujood = o.getInt("detectedSujood"),
            sahw = o.optInt("sahw"), tilawah = o.optInt("tilawah"), inferredSujood = o.optInt("inferredSujood"),
            correctedRakahs = if (o.has("correctedRakahs")) o.getInt("correctedRakahs") else null,
            correctedSujood = if (o.has("correctedSujood")) o.getInt("correctedSujood") else null,
            reliability = o.optDouble("reliability", 0.0),
            warnings = o.optJSONArray("warnings")?.let { a -> List(a.length()) { a.getString(it) } } ?: emptyList(),
            notes = o.optString("notes"), profile = PocketProfile.valueOf(o.optString("profile", "RIGHT_THIGH")),
            calibrated = o.optBoolean("calibrated"), interrupted = o.optBoolean("interrupted"),
            traceFile = if (o.has("traceFile")) o.getString("traceFile") else null
        )
    }
}

object Fmt {
    private fun isArabic() = Locale.getDefault().language == "ar"
    /** dd/MM/yyyy h:mm AM/PM with Western digits 0-9 in both languages. */
    fun dateTime(ms: Long): String {
        val base = SimpleDateFormat("dd/MM/yyyy  h:mm", Locale.US).format(Date(ms))
        val pm = Calendar.getInstance().apply { timeInMillis = ms }.get(Calendar.AM_PM) == Calendar.PM
        return "$base " + if (isArabic()) (if (pm) "م" else "ص") else (if (pm) "PM" else "AM")
    }
    fun duration(s: Double) = "${s.toInt() / 60}:${(s.toInt() % 60).toString().padStart(2, '0')}"
    fun percent(x: Double) = "${Math.round(x * 100)}%"
}

class HistoryStore(private val context: Context) {
    private val file get() = File(context.filesDir, "history.json")
    fun load(): List<PrayerRecord> = try {
        val a = JSONArray(file.readText()); List(a.length()) { PrayerRecord.fromJson(a.getJSONObject(it)) }
    } catch (_: Exception) { emptyList() }
    fun save(list: List<PrayerRecord>) {
        val tmp = File(context.filesDir, "history.json.tmp")
        tmp.writeText(JSONArray().apply { list.forEach { put(it.toJson()) } }.toString())
        tmp.renameTo(file)
    }
    fun exportCsv(list: List<PrayerRecord>): File {
        val sb = StringBuilder("\uFEFFdate,prayer,target,detected_rakahs,detected_sujood,corrected_rakahs,corrected_sujood,sahw,tilawah,reliability,profile,calibrated,interrupted,notes\n")
        for (r in list) sb.append("${Fmt.dateTime(r.date)},${r.prayer.english},${r.targetRakahs},${r.detectedRakahs},${r.detectedSujood},${r.correctedRakahs ?: ""},${r.correctedSujood ?: ""},${r.sahw},${r.tilawah},${Fmt.percent(r.reliability)},${r.profile.name},${r.calibrated},${r.interrupted},\"${r.notes.replace("\"", "\"\"")}\"\n")
        return File(context.cacheDir, "salah_history.csv").apply { writeText(sb.toString()) }
    }
}

class CalibrationStore(context: Context) {
    private val prefs = context.getSharedPreferences("calibrations", Context.MODE_PRIVATE)
    private fun arr(a: DoubleArray?) = a?.let { JSONArray(it.toList()) }
    private fun vec(a: JSONArray?) = a?.let { doubleArrayOf(it.getDouble(0), it.getDouble(1), it.getDouble(2)) }
    fun get(p: PocketProfile): Calibration? = prefs.getString(p.name, null)?.let {
        try {
            val o = JSONObject(it)
            Calibration(p, vec(o.getJSONArray("stand"))!!, vec(o.optJSONArray("ruku")), vec(o.getJSONArray("sujood"))!!, vec(o.optJSONArray("sit")), o.optLong("createdAt"))
        } catch (_: Exception) { null }
    }
    fun set(c: Calibration) {
        val o = JSONObject().put("stand", arr(c.stand)).put("sujood", arr(c.sujood)).put("createdAt", c.createdAt)
        arr(c.ruku)?.let { o.put("ruku", it) }; arr(c.sit)?.let { o.put("sit", it) }
        prefs.edit().putString(c.profile.name, o.toString()).apply()
    }
    fun clear(p: PocketProfile) = prefs.edit().remove(p.name).apply()
}

class Settings(context: Context) {
    private val p = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    var profile: PocketProfile
        get() = PocketProfile.valueOf(p.getString("profile", PocketProfile.RIGHT_THIGH.name)!!)
        set(v) = p.edit().putString("profile", v.name).apply()
    var haptics: Boolean
        get() = p.getBoolean("haptics", false)
        set(v) = p.edit().putBoolean("haptics", v).apply()
    var tolerance: Float
        get() = p.getFloat("tolerance", 1.0f)
        set(v) = p.edit().putFloat("tolerance", v).apply()
    var recordTraces: Boolean
        get() = p.getBoolean("traces", false)
        set(v) = p.edit().putBoolean("traces", v).apply()
}

/** Raw sensor CSV (same format as shared/fixtures) for real-pocket accuracy measurement and tuning. */
class TraceRecorder(context: Context, label: String) {
    val fileName = "trace_${label}_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.csv"
    private val writer = File(File(context.filesDir, "traces").apply { mkdirs() }, fileName).bufferedWriter().apply { write("t,gx,gy,gz,lin\n") }
    fun append(t: Double, gx: Double, gy: Double, gz: Double, lin: Double) {
        writer.write(String.format(Locale.US, "%.3f,%.5f,%.5f,%.5f,%.5f\n", t, gx, gy, gz, lin))
    }
    fun close() = try { writer.close() } catch (_: Exception) { }
}
