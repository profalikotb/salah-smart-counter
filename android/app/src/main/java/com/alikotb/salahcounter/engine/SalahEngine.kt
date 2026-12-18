package com.alikotb.salahcounter.engine

// Salah Smart Counter — Motion Engine (Kotlin port of web-prototype/engine.js, v1.0).
// Pure Kotlin, no Android imports: unit-testable on the JVM against shared/fixtures.

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

enum class Posture { STAND, RUKU, SUJOOD, SIT }
enum class LivePosture { CALIBRATING, TRANSITION, QIYAM, RUKU, SUJOOD, JALSAH, TASHAHHUD }

enum class PocketProfile(val model: String) { RIGHT_THIGH("thigh"), LEFT_THIGH("thigh"), SHIRT("shirt"), LOOSE("loose");
    companion object {
        fun fromId(id: String?): PocketProfile = when (id) {
            "leftThigh", "LEFT_THIGH" -> LEFT_THIGH; "shirt", "SHIRT" -> SHIRT; "loose", "LOOSE" -> LOOSE; else -> RIGHT_THIGH
        }
    }
}

data class EngineConfig(
    val gravityTau: Double = 0.20,
    val energyTau: Double = 0.20,
    val stillEnter: Double = 0.05,
    val stillExit: Double = 0.08,
    val motionTolerance: Double = 1.0,
    val minDwell: Map<Posture, Double> = mapOf(Posture.STAND to 1.0, Posture.RUKU to 0.6, Posture.SUJOOD to 0.6, Posture.SIT to 0.5),
    val transitionHold: Double = 0.30,
    val mergeGap: Double = 0.5,
    val anchorGrace: Double = 2.0,
    val anchorWindow: Double = 1.5,
    val anchorMaxSpread: Double = 5.0,
    val anchorMaxCalibDiff: Double = 40.0,
    val inferMaxSec: Double = 6.0,
    val floorEntryPeak: Double = 0.18,
    val inferEntryPeak: Double = 0.10,
    val minStandForRakah: Double = 2.0,
    val maxSujoodSec: Double = 90.0,
    val maxCentroidDist: Double = 30.0,
    val minCentroidSep: Double = 15.0,
    val minRukuSep: Double = 20.0,
    val reanchorSec: Double = 8.0,
    val reanchorMaxSpread: Double = 6.0
)

private class Band(val label: Posture, val lo: Double, val hi: Double)
private class ProfileModel(val id: String, val bands: List<Band>, val motionScale: Double, val confScale: Double)

private val MODELS = mapOf(
    "thigh" to ProfileModel("thigh", listOf(Band(Posture.STAND, 0.0, 11.0), Band(Posture.SUJOOD, 11.0, 60.0), Band(Posture.SIT, 60.0, 181.0)), 1.0, 1.0),
    "shirt" to ProfileModel("shirt", listOf(Band(Posture.STAND, 0.0, 45.0), Band(Posture.RUKU, 45.0, 105.0), Band(Posture.SUJOOD, 105.0, 181.0)), 1.2, 0.9),
    "loose" to ProfileModel("loose", listOf(Band(Posture.STAND, 0.0, 12.0), Band(Posture.SUJOOD, 12.0, 60.0), Band(Posture.SIT, 60.0, 181.0)), 1.5, 0.75)
)

data class Calibration(
    val profile: PocketProfile,
    val stand: DoubleArray,
    val ruku: DoubleArray?,
    val sujood: DoubleArray,
    val sit: DoubleArray?,
    val createdAt: Long = System.currentTimeMillis()
)

data class EngineEvent(val type: String, val t: Double, val index: Int? = null, val code: String? = null)
data class EngineWarning(val code: String, val t: Double)
data class SegmentRecord(val label: String, val raw: String, val start: Double, val end: Double, val conf: Double, val inferred: Boolean)

data class EngineSnapshot(
    val anchored: Boolean, val calibrated: Boolean, val profile: String,
    val posture: LivePosture, val confidence: Double, val angle: Double, val moving: Boolean,
    val rakah: Int, val sujood: Int, val sahw: Int, val tilawah: Int, val inferred: Int,
    val target: Int, val expectedSujood: Int, val complete: Boolean, val warnings: List<EngineWarning>,
    val reliability: Double = 0.0, val segments: List<SegmentRecord> = emptyList(), val reanchors: Int = 0
)

data class CalibrationQuality(
    val standSujood: Double, val sujoodSit: Double?, val standSit: Double?, val standRuku: Double?, val rukuSujood: Double?,
    val rating: String, val rukuDetectable: Boolean
)

// ---------- vector helpers ----------
internal object V {
    fun norm(a: DoubleArray): DoubleArray? { val n = sqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2]); return if (n > 1e-9) doubleArrayOf(a[0] / n, a[1] / n, a[2] / n) else null }
    fun dot(a: DoubleArray, b: DoubleArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
    fun cross(a: DoubleArray, b: DoubleArray) = doubleArrayOf(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])
    fun angle(a: DoubleArray, b: DoubleArray) = acos(dot(a, b).coerceIn(-1.0, 1.0)) * 180.0 / Math.PI
    fun meanDir(list: List<DoubleArray>): DoubleArray? { val s = DoubleArray(3); for (v in list) { s[0] += v[0]; s[1] += v[1]; s[2] += v[2] }; return norm(s) }
    fun rotateMinimal(from: DoubleArray, to: DoubleArray, x: DoubleArray): DoubleArray {
        val c = dot(from, to); val k0 = cross(from, to); val s = sqrt(dot(k0, k0))
        if (s < 1e-6) return if (c > 0) x.copyOf() else doubleArrayOf(-x[0], -x[1], -x[2])
        val k = doubleArrayOf(k0[0] / s, k0[1] / s, k0[2] / s); val kx = cross(k, x); val kd = dot(k, x)
        return DoubleArray(3) { i -> x[i] * c + kx[i] * s + k[i] * kd * (1 - c) }
    }
}

fun evaluateCalibration(cal: Calibration, cfg: EngineConfig = EngineConfig()): CalibrationQuality {
    val st = V.norm(cal.stand)!!; val sj = V.norm(cal.sujood)!!
    val si = cal.sit?.let { V.norm(it) }; val rk = cal.ruku?.let { V.norm(it) }
    val standSujood = V.angle(st, sj)
    val sujoodSit = si?.let { V.angle(sj, it) }
    val key = max(standSujood, sujoodSit ?: 0.0)
    val minNeighbour = min(standSujood, sujoodSit ?: 999.0)
    val rating = if (minNeighbour >= 15) "good" else if (key >= 25) "fair" else "poor"
    val standRuku = rk?.let { V.angle(st, it) }
    return CalibrationQuality(standSujood, sujoodSit, si?.let { V.angle(st, it) }, standRuku, rk?.let { V.angle(it, sj) },
        rating, standRuku != null && standRuku >= cfg.minRukuSep)
}

private class Segment(val label: Posture, val start: Double, var end: Double, var confSum: Double, var n: Int, val entryPeak: Double) {
    var resolved = false; var eff: Posture? = null; var inferred = false; var conf = 0.0
}

private class Centroid(val label: Posture, val vec: DoubleArray, val out: Posture)
private class Classified(val label: Posture?, val conf: Double, val angle: Double)

class SalahEngine(
    profile: PocketProfile = PocketProfile.RIGHT_THIGH,
    private val target: Int = 0,
    private val calibration: Calibration? = null,
    private val cfg: EngineConfig = EngineConfig(),
    private val onEvent: (EngineEvent) -> Unit = {}
) {
    private val model = MODELS.getValue(profile.model)
    val profileId: String = model.id

    private var t0: Double? = null; private var lastT = 0.0
    private var g: DoubleArray? = null; private var energy = 0.2; private var moving = true
    private var anchor: DoubleArray? = null; private var anchorStart: Double? = null; private val anchorBuf = ArrayList<DoubleArray>()
    private var centroids: List<Centroid>? = null
    private var rukuDetectable = model.bands.any { it.label == Posture.RUKU }
    private var cand: Posture? = null; private var candSince = 0.0; private var candConfSum = 0.0; private var candN = 0
    private var cur: Segment? = null; private var moveSince: Double? = null
    private val segs = ArrayList<Segment>(); private var prevEff: Posture? = null; private var gapPeak = 0.0
    private var liveAngle = 0.0
    private var reBuf: ArrayList<DoubleArray>? = null; private var reSince = 0.0; private var reanchors = 0
    // counting state
    private var rakah = 0; private var sujood = 0; private var pair = 0; private var jalsahSeen = false
    private var standSeen = true; private var rukuSeen = true
    private var sahw = 0; private var tilawah = 0; private var inferredCount = 0
    private var confSum = 0.0; private var confN = 0
    private val warnings = ArrayList<EngineWarning>()

    fun push(t: Double, gx: Double, gy: Double, gz: Double, lin: Double) {
        if (t0 == null) { t0 = t; lastT = t }
        var dt = t - lastT; lastT = t
        if (!(dt > 0) || dt > 0.5) dt = 0.02
        val gv = V.norm(doubleArrayOf(gx, gy, gz)) ?: return
        val a = 1 - exp(-dt / cfg.gravityTau)
        val pg = g
        g = if (pg != null) (V.norm(doubleArrayOf(pg[0] + (gv[0] - pg[0]) * a, pg[1] + (gv[1] - pg[1]) * a, pg[2] + (gv[2] - pg[2]) * a)) ?: gv) else gv
        val b = 1 - exp(-dt / cfg.energyTau)
        energy += (abs(lin) - energy) * b
        val tol = cfg.motionTolerance * model.motionScale
        if (moving) { if (energy < cfg.stillEnter * tol) moving = false }
        else if (energy > cfg.stillExit * tol) moving = true

        if (anchor == null) { anchorStep(t); return }
        val r = classify(g!!)
        liveAngle = r.angle
        // Early re-anchor: before the first sujood, nothing but Qiyam stays still this long.
        if (sujood == 0 && !moving && r.label != Posture.STAND) {
            val buf = reBuf ?: ArrayList<DoubleArray>().also { reBuf = it; reSince = t }
            buf.add(g!!.copyOf())
            if (t - reSince >= cfg.reanchorSec && reanchor(t)) return
        } else reBuf = null
        segmentStep(t, if (moving) null else r.label, r.conf)
    }

    private fun reanchor(t: Double): Boolean {
        val buf = reBuf ?: return false
        val tail = ArrayList(buf.subList((buf.size * 0.4).toInt(), buf.size))
        val m = V.meanDir(tail) ?: return false
        var spread = 0.0
        for (v in tail) spread = max(spread, V.angle(v, m))
        if (spread > cfg.reanchorMaxSpread) { reBuf = tail; reSince = t - cfg.reanchorSec / 2; return false }
        anchor = m; centroids = null
        rukuDetectable = model.bands.any { it.label == Posture.RUKU }
        warnings.removeAll { it.code == "calibrationMismatch" }
        buildCentroids()
        cur = Segment(Posture.STAND, reSince, t, tail.size * 0.8, tail.size, 0.0)
        cand = null; moveSince = null; gapPeak = 0.0
        standSeen = true; rukuSeen = true
        reBuf = null; reanchors++
        emit("reanchored", t)
        return true
    }

    private fun anchorStep(t: Double) {
        if (t - t0!! < cfg.anchorGrace || moving) { anchorBuf.clear(); anchorStart = null; return }
        if (anchorStart == null) anchorStart = t
        anchorBuf.add(g!!.copyOf())
        if (t - anchorStart!! < cfg.anchorWindow) return
        val m = V.meanDir(anchorBuf) ?: return
        var spread = 0.0
        for (v in anchorBuf) spread = max(spread, V.angle(v, m))
        if (spread > cfg.anchorMaxSpread) { anchorBuf.clear(); anchorStart = null; return }
        anchor = m
        buildCentroids()
        cur = Segment(Posture.STAND, anchorStart!!, t, anchorBuf.size * 0.8, anchorBuf.size, 0.0)
        anchorBuf.clear()
        emit("anchored", t)
    }

    private fun buildCentroids() {
        val cal = calibration ?: return
        val cs = V.norm(cal.stand) ?: return
        val anc = anchor!!
        if (V.angle(cs, anc) > cfg.anchorMaxCalibDiff) { warn("calibrationMismatch", lastT); return }
        fun map(v: DoubleArray) = V.rotateMinimal(cs, anc, V.norm(v)!!)
        val list = ArrayList<Centroid>()
        list.add(Centroid(Posture.STAND, anc.copyOf(), Posture.STAND))
        val sj = map(cal.sujood); val si = cal.sit?.let { map(it) }; val rk = cal.ruku?.let { map(it) }
        list.add(Centroid(Posture.SUJOOD, sj, if (V.angle(sj, anc) >= cfg.minCentroidSep) Posture.SUJOOD else Posture.STAND))
        if (si != null) list.add(Centroid(Posture.SIT, si, if (V.angle(si, anc) >= cfg.minCentroidSep) Posture.SIT else Posture.STAND))
        var rukuOk = false
        if (rk != null) {
            rukuOk = V.angle(rk, anc) >= cfg.minRukuSep && V.angle(rk, sj) >= cfg.minCentroidSep
            list.add(Centroid(Posture.RUKU, rk, if (rukuOk) Posture.RUKU else Posture.STAND))
        }
        centroids = list
        rukuDetectable = rukuOk
    }

    private fun classify(gv: DoubleArray): Classified {
        val angle = V.angle(gv, anchor!!)
        val scale = model.confScale
        val cents = centroids
        if (cents != null) {
            var best: Posture? = null; var d1 = 1e9; var d2 = 1e9
            for (c in cents) { val d = V.angle(gv, c.vec); if (d < d1) { d1 = d; best = c.out } }
            for (c in cents) { if (c.out == best) continue; val d = V.angle(gv, c.vec); if (d < d2) d2 = d }
            if (d1 > cfg.maxCentroidDist) return Classified(null, 0.0, angle)
            val conf = if (d2 >= 1e8) 1.0 else ((d2 - d1) / (d2 + d1 + 1e-9) * 2).coerceIn(0.0, 1.0)
            return Classified(best, conf * scale, angle)
        }
        for (b in model.bands) {
            if (angle >= b.lo && angle < b.hi) {
                val dist = min(if (b.lo > 0) angle - b.lo else 1e9, if (b.hi < 180) b.hi - angle else 1e9)
                return Classified(b.label, (0.55 + 0.45 * (dist / 6).coerceIn(0.0, 1.0)) * scale, angle)
            }
        }
        return Classified(null, 0.0, angle)
    }

    private fun segmentStep(t: Double, label: Posture?, conf: Double) {
        if (label == null) {
            if (energy > gapPeak) gapPeak = energy
            if (moveSince == null) moveSince = t
            cand = null
            if (cur != null && t - moveSince!! >= cfg.transitionHold) closeCurrent()
            return
        }
        moveSince = null
        val c = cur
        if (c != null && label == c.label) { c.end = t; c.confSum += conf; c.n++; cand = null; return }
        if (cand != label) { cand = label; candSince = t; candConfSum = 0.0; candN = 0 }
        candConfSum += conf; candN++
        if (t - candSince >= (cfg.minDwell[label] ?: 0.6)) {
            closeCurrent()
            openSegment(label, candSince, t, candConfSum, candN)
            cand = null
        }
    }

    private fun closeCurrent() { cur?.let { segs.add(it) }; cur = null }

    private fun openSegment(label: Posture, start: Double, t: Double, cs: Double, n: Int) {
        val last = segs.lastOrNull()
        if (last != null && !last.resolved && last.label == label && start - last.end <= cfg.mergeGap) {
            segs.removeAt(segs.size - 1); last.end = t; last.confSum += cs; last.n += n; cur = last; gapPeak = 0.0; return
        }
        if (last != null && !last.resolved) resolve(last, label, gapPeak)
        cur = Segment(label, start, t, cs, n, gapPeak)
        gapPeak = 0.0
    }

    private fun onFeet(l: Posture?) = l == Posture.STAND || l == Posture.RUKU
    private fun floor(l: Posture?) = l == Posture.SUJOOD || l == Posture.SIT

    private fun resolve(seg: Segment, nextLabel: Posture?, nextEntryPeak: Double) {
        seg.resolved = true
        var eff = seg.label; var inferred = false
        val dur = seg.end - seg.start; val prev = prevEff
        if (floor(eff) && onFeet(prev) && seg.entryPeak < cfg.floorEntryPeak) eff = Posture.STAND
        var next = nextLabel
        if (floor(next) && onFeet(seg.label) && nextEntryPeak < cfg.floorEntryPeak) next = Posture.STAND
        if (eff == Posture.STAND && seg.label == Posture.STAND && dur <= cfg.inferMaxSec && seg.entryPeak >= cfg.inferEntryPeak) {
            if (prev == Posture.SUJOOD && next == Posture.SUJOOD) { eff = Posture.SIT; inferred = true }
            else if (next == Posture.SIT && (prev == Posture.SIT || pair == 0)) { eff = Posture.SUJOOD; inferred = true }
            else if (prev == Posture.SIT && pair == 1) { eff = Posture.SUJOOD; inferred = true }
        }
        seg.eff = eff; seg.inferred = inferred
        seg.conf = if (seg.n > 0) seg.confSum / seg.n else 0.0
        count(seg, dur)
        prevEff = eff
    }

    private fun count(seg: Segment, dur: Double) {
        val t = seg.end
        when (seg.eff) {
            Posture.STAND -> if (dur >= cfg.minStandForRakah) {
                standSeen = true
                if (pair == 1) { tilawah++; pair = 0; emit("tilawah", t) }
            }
            Posture.RUKU -> { rukuSeen = true; standSeen = true }
            Posture.SUJOOD -> {
                sujood++
                if (seg.inferred) inferredCount++
                confSum += seg.conf * (if (seg.inferred) 0.6 else 1.0); confN++
                if (dur > cfg.maxSujoodSec) warn("longSujood", t)
                if (pair == 0) {
                    pair = 1; jalsahSeen = false
                    emit("sujood", t, index = sujood)
                } else {
                    if (!jalsahSeen) warn("noJalsah", t)
                    val gate = if (rukuDetectable) rukuSeen else standSeen
                    if (gate) {
                        rakah++; standSeen = false; rukuSeen = false
                        emit("rakah", t, index = rakah)
                        if (target > 0 && rakah > target) warn("overTarget", t)
                    } else {
                        sahw++
                        emit("sahw", t)
                    }
                    pair = 0
                }
            }
            Posture.SIT -> if (pair == 1) jalsahSeen = true
            null -> {}
        }
    }

    private fun rel(t: Double) = Math.round((t - (t0 ?: 0.0)) * 100) / 100.0
    private fun warn(code: String, t: Double) { warnings.add(EngineWarning(code, rel(t))); emit("warning", t, code = code) }
    private fun emit(type: String, t: Double, index: Int? = null, code: String? = null) {
        try { onEvent(EngineEvent(type, rel(t), index, code)) } catch (_: Throwable) { }
    }

    fun livePosture(): LivePosture {
        if (anchor == null) return LivePosture.CALIBRATING
        val c = cur ?: return LivePosture.TRANSITION
        return when (c.label) {
            Posture.STAND -> LivePosture.QIYAM
            Posture.RUKU -> LivePosture.RUKU
            Posture.SUJOOD -> LivePosture.SUJOOD
            Posture.SIT -> if (pair == 1) LivePosture.JALSAH else if (rakah > 0) LivePosture.TASHAHHUD else LivePosture.JALSAH
        }
    }

    fun snapshot(): EngineSnapshot {
        val c = cur
        return EngineSnapshot(anchor != null, centroids != null, profileId, livePosture(),
            if (c != null && c.n > 0) c.confSum / c.n else 0.0, liveAngle, moving,
            rakah, sujood, sahw, tilawah, inferredCount, target, target * 2, target > 0 && rakah >= target, warnings.toList(), reanchors = reanchors)
    }

    fun finish(): EngineSnapshot {
        closeCurrent()
        val last = segs.lastOrNull()
        if (last != null && !last.resolved) resolve(last, null, 0.0)
        if (anchor == null) warn("noAnchor", lastT)
        if (pair == 1) warn("unpairedSujood", lastT)
        if (target > 0 && rakah != target) warn("targetMismatch", lastT)
        val nCodes = warnings.map { it.code }.toSet().size
        val base = if (confN > 0) confSum / confN else 0.0
        val reliability = (base * 0.85.pow(nCodes)).coerceIn(0.0, 1.0)
        val t00 = t0 ?: 0.0
        return snapshot().copy(
            reliability = Math.round(reliability * 1000) / 1000.0,
            segments = segs.map { SegmentRecord((it.eff ?: it.label).name, it.label.name, Math.round((it.start - t00) * 100) / 100.0,
                Math.round((it.end - t00) * 100) / 100.0, Math.round(it.conf * 100) / 100.0, it.inferred) }
        )
    }
}

/** Collects the mean gravity direction of still samples during one guided calibration step. */
class CalibrationStep {
    private val buf = ArrayList<DoubleArray>(); private var energy = 0.2; private var lastT: Double? = null
    fun push(t: Double, gx: Double, gy: Double, gz: Double, lin: Double) {
        var dt = lastT?.let { t - it } ?: 0.02; lastT = t
        if (!(dt > 0) || dt > 0.5) dt = 0.02
        energy += (abs(lin) - energy) * (1 - exp(-dt / 0.20))
        val v = V.norm(doubleArrayOf(gx, gy, gz))
        if (v != null && energy < 0.08) buf.add(v)
    }
    data class Result(val vector: DoubleArray, val spread: Double, val samples: Int)
    fun result(): Result? {
        if (buf.size < 25) return null
        val m = V.meanDir(buf) ?: return null
        var spread = 0.0; for (v in buf) spread = max(spread, V.angle(v, m))
        return Result(m, spread, buf.size)
    }
}
