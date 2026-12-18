// Salah Smart Counter — Motion Engine (Swift port of web-prototype/engine.js, v1.0).
// Pure Foundation + simd: unit-tested against shared/fixtures (see SalahCounterTests).

import Foundation
import simd

public typealias Vec3 = SIMD3<Double>

public enum Posture: String, Codable { case stand = "STAND", ruku = "RUKU", sujood = "SUJOOD", sit = "SIT" }
public enum LivePosture: String { case calibrating, transition, qiyam, ruku, sujood, jalsah, tashahhud }

public enum PocketProfile: String, Codable, CaseIterable, Identifiable {
    case rightThigh, leftThigh, shirt, loose
    public var id: String { rawValue }
    var model: String { switch self { case .rightThigh, .leftThigh: return "thigh"; case .shirt: return "shirt"; case .loose: return "loose" } }
}

public struct EngineConfig {
    public var gravityTau = 0.20
    public var energyTau = 0.20
    public var stillEnter = 0.05
    public var stillExit = 0.08
    public var motionTolerance = 1.0
    public var minDwell: [Posture: Double] = [.stand: 1.0, .ruku: 0.6, .sujood: 0.6, .sit: 0.5]
    public var transitionHold = 0.30
    public var mergeGap = 0.5
    public var anchorGrace = 2.0
    public var anchorWindow = 1.5
    public var anchorMaxSpread = 5.0
    public var anchorMaxCalibDiff = 40.0
    public var inferMaxSec = 6.0
    public var floorEntryPeak = 0.18
    public var inferEntryPeak = 0.10
    public var minStandForRakah = 2.0
    public var maxSujoodSec = 90.0
    public var maxCentroidDist = 30.0
    public var minCentroidSep = 15.0
    public var minRukuSep = 20.0
    public var reanchorSec = 8.0
    public var reanchorMaxSpread = 6.0
    public init() {}
}

private struct Band { let label: Posture; let lo: Double; let hi: Double }
private struct ProfileModel { let id: String; let bands: [Band]; let motionScale: Double; let confScale: Double }

private let MODELS: [String: ProfileModel] = [
    "thigh": ProfileModel(id: "thigh", bands: [Band(label: .stand, lo: 0, hi: 11), Band(label: .sujood, lo: 11, hi: 60), Band(label: .sit, lo: 60, hi: 181)], motionScale: 1.0, confScale: 1.0),
    "shirt": ProfileModel(id: "shirt", bands: [Band(label: .stand, lo: 0, hi: 45), Band(label: .ruku, lo: 45, hi: 105), Band(label: .sujood, lo: 105, hi: 181)], motionScale: 1.2, confScale: 0.9),
    "loose": ProfileModel(id: "loose", bands: [Band(label: .stand, lo: 0, hi: 12), Band(label: .sujood, lo: 12, hi: 60), Band(label: .sit, lo: 60, hi: 181)], motionScale: 1.5, confScale: 0.75)
]

public struct Calibration: Codable, Equatable {
    public var profile: PocketProfile
    public var stand: [Double]
    public var ruku: [Double]?
    public var sujood: [Double]
    public var sit: [Double]?
    public var createdAt: Date = Date()
    public init(profile: PocketProfile, stand: [Double], ruku: [Double]?, sujood: [Double], sit: [Double]?) {
        self.profile = profile; self.stand = stand; self.ruku = ruku; self.sujood = sujood; self.sit = sit
    }
}

public struct EngineEvent { public let type: String; public let t: Double; public var index: Int? = nil; public var code: String? = nil }
public struct EngineWarning: Codable, Hashable { public let code: String; public let t: Double }
public struct SegmentRecord: Codable, Hashable { public let label: String; public let raw: String; public let start: Double; public let end: Double; public let conf: Double; public let inferred: Bool }

public struct EngineSnapshot {
    public var anchored = false, calibrated = false
    public var profile = "thigh"
    public var posture: LivePosture = .calibrating
    public var confidence = 0.0, angle = 0.0
    public var moving = true
    public var rakah = 0, sujood = 0, sahw = 0, tilawah = 0, inferred = 0
    public var target = 0, expectedSujood = 0
    public var complete = false
    public var warnings: [EngineWarning] = []
    public var reliability = 0.0
    public var segments: [SegmentRecord] = []
    public var reanchors = 0
    public init() {}
}

public struct CalibrationQuality {
    public let standSujood: Double; public let sujoodSit: Double?; public let standSit: Double?
    public let standRuku: Double?; public let rukuSujood: Double?
    public let rating: String; public let rukuDetectable: Bool
}

// MARK: - vector helpers
@inline(__always) func vnorm(_ a: Vec3) -> Vec3? { let n = simd_length(a); return n > 1e-9 ? a / n : nil }
@inline(__always) func vangle(_ a: Vec3, _ b: Vec3) -> Double { acos(max(-1, min(1, simd_dot(a, b)))) * 180.0 / .pi }
func vec(_ a: [Double]) -> Vec3 { Vec3(a[0], a[1], a[2]) }
func meanDir(_ list: [Vec3]) -> Vec3? { vnorm(list.reduce(Vec3.zero, +)) }
func rotateMinimal(_ from: Vec3, _ to: Vec3, _ x: Vec3) -> Vec3 {
    let c = simd_dot(from, to), k0 = simd_cross(from, to), s = simd_length(k0)
    if s < 1e-6 { return c > 0 ? x : -x }
    let k = k0 / s
    return x * c + simd_cross(k, x) * s + k * simd_dot(k, x) * (1 - c)
}

public func evaluateCalibration(_ cal: Calibration, config: EngineConfig = EngineConfig()) -> CalibrationQuality {
    let st = vnorm(vec(cal.stand))!, sj = vnorm(vec(cal.sujood))!
    let si = cal.sit.flatMap { vnorm(vec($0)) }, rk = cal.ruku.flatMap { vnorm(vec($0)) }
    let standSujood = vangle(st, sj)
    let sujoodSit = si.map { vangle(sj, $0) }
    let key = max(standSujood, sujoodSit ?? 0), minNeighbour = min(standSujood, sujoodSit ?? 999)
    let rating = minNeighbour >= 15 ? "good" : (key >= 25 ? "fair" : "poor")
    let standRuku = rk.map { vangle(st, $0) }
    return CalibrationQuality(standSujood: standSujood, sujoodSit: sujoodSit, standSit: si.map { vangle(st, $0) },
                              standRuku: standRuku, rukuSujood: rk.map { vangle($0, sj) },
                              rating: rating, rukuDetectable: (standRuku ?? 0) >= config.minRukuSep)
}

private final class Segment {
    let label: Posture; let start: Double; var end: Double; var confSum: Double; var n: Int; let entryPeak: Double
    var resolved = false; var eff: Posture?; var inferred = false; var conf = 0.0
    init(label: Posture, start: Double, end: Double, confSum: Double, n: Int, entryPeak: Double) {
        self.label = label; self.start = start; self.end = end; self.confSum = confSum; self.n = n; self.entryPeak = entryPeak
    }
}
private struct Centroid { let label: Posture; let vec: Vec3; let out: Posture }

// MARK: - engine
public final class SalahEngine {
    private let cfg: EngineConfig
    private let model: ProfileModel
    private let target: Int
    private let calibration: Calibration?
    public var onEvent: ((EngineEvent) -> Void)?
    public var profileId: String { model.id }

    private var t0: Double?; private var lastT = 0.0
    private var g: Vec3?; private var energy = 0.2; private var moving = true
    private var anchor: Vec3?; private var anchorStart: Double?; private var anchorBuf: [Vec3] = []
    private var centroids: [Centroid]?
    private var rukuDetectable: Bool
    private var cand: Posture?; private var candSince = 0.0; private var candConfSum = 0.0; private var candN = 0
    private var cur: Segment?; private var moveSince: Double?
    private var segs: [Segment] = []; private var prevEff: Posture?; private var gapPeak = 0.0
    private var liveAngle = 0.0
    private var reBuf: [Vec3]?; private var reSince = 0.0; private var reanchors = 0
    private var rakah = 0, sujood = 0, pair = 0
    private var jalsahSeen = false, standSeen = true, rukuSeen = true
    private var sahw = 0, tilawah = 0, inferredCount = 0
    private var confSum = 0.0, confN = 0
    private var warnings: [EngineWarning] = []

    public init(profile: PocketProfile = .rightThigh, targetRakahs: Int = 0, calibration: Calibration? = nil,
                config: EngineConfig = EngineConfig(), onEvent: ((EngineEvent) -> Void)? = nil) {
        self.cfg = config
        self.model = MODELS[profile.model]!
        self.target = targetRakahs
        self.calibration = calibration
        self.onEvent = onEvent
        self.rukuDetectable = model.bands.contains { $0.label == .ruku }
    }

    public func push(t: Double, gx: Double, gy: Double, gz: Double, lin: Double) {
        if t0 == nil { t0 = t; lastT = t }
        var dt = t - lastT; lastT = t
        if !(dt > 0) || dt > 0.5 { dt = 0.02 }
        guard let gv = vnorm(Vec3(gx, gy, gz)) else { return }
        let a = 1 - exp(-dt / cfg.gravityTau)
        if let pg = g { g = vnorm(pg + (gv - pg) * a) ?? gv } else { g = gv }
        let b = 1 - exp(-dt / cfg.energyTau)
        energy += (abs(lin) - energy) * b
        let tol = cfg.motionTolerance * model.motionScale
        if moving { if energy < cfg.stillEnter * tol { moving = false } }
        else if energy > cfg.stillExit * tol { moving = true }

        guard anchor != nil else { anchorStep(t); return }
        let r = classify(g!)
        liveAngle = r.angle
        // Early re-anchor: before the first sujood, nothing but Qiyam stays still this long.
        if sujood == 0 && !moving && r.label != .stand {
            if reBuf == nil { reBuf = []; reSince = t }
            reBuf!.append(g!)
            if t - reSince >= cfg.reanchorSec && reanchor(t) { return }
        } else { reBuf = nil }
        segmentStep(t, moving ? nil : r.label, r.conf)
    }

    private func reanchor(_ t: Double) -> Bool {
        guard let buf = reBuf else { return false }
        let tail = Array(buf[Int(Double(buf.count) * 0.4)...])
        guard let m = meanDir(tail) else { return false }
        let spread = tail.map { vangle($0, m) }.max() ?? 0
        if spread > cfg.reanchorMaxSpread { reBuf = tail; reSince = t - cfg.reanchorSec / 2; return false }
        anchor = m; centroids = nil
        rukuDetectable = model.bands.contains { $0.label == .ruku }
        warnings.removeAll { $0.code == "calibrationMismatch" }
        buildCentroids()
        cur = Segment(label: .stand, start: reSince, end: t, confSum: Double(tail.count) * 0.8, n: tail.count, entryPeak: 0)
        cand = nil; moveSince = nil; gapPeak = 0
        standSeen = true; rukuSeen = true
        reBuf = nil; reanchors += 1
        emit("reanchored", t)
        return true
    }

    private func anchorStep(_ t: Double) {
        if t - t0! < cfg.anchorGrace || moving { anchorBuf.removeAll(); anchorStart = nil; return }
        if anchorStart == nil { anchorStart = t }
        anchorBuf.append(g!)
        if t - anchorStart! < cfg.anchorWindow { return }
        guard let m = meanDir(anchorBuf) else { return }
        let spread = anchorBuf.map { vangle($0, m) }.max() ?? 0
        if spread > cfg.anchorMaxSpread { anchorBuf.removeAll(); anchorStart = nil; return }
        anchor = m
        buildCentroids()
        cur = Segment(label: .stand, start: anchorStart!, end: t, confSum: Double(anchorBuf.count) * 0.8, n: anchorBuf.count, entryPeak: 0)
        anchorBuf.removeAll()
        emit("anchored", t)
    }

    private func buildCentroids() {
        guard let cal = calibration, let cs = vnorm(vec(cal.stand)), let anc = anchor else { return }
        if vangle(cs, anc) > cfg.anchorMaxCalibDiff { warn("calibrationMismatch", lastT); return }
        func rot(_ v: [Double]) -> Vec3 { rotateMinimal(cs, anc, vnorm(vec(v))!) }
        var list = [Centroid(label: .stand, vec: anc, out: .stand)]
        let sj = rot(cal.sujood), si = cal.sit.map { rot($0) }, rk = cal.ruku.map { rot($0) }
        list.append(Centroid(label: .sujood, vec: sj, out: vangle(sj, anc) >= cfg.minCentroidSep ? .sujood : .stand))
        if let si { list.append(Centroid(label: .sit, vec: si, out: vangle(si, anc) >= cfg.minCentroidSep ? .sit : .stand)) }
        var rukuOk = false
        if let rk {
            rukuOk = vangle(rk, anc) >= cfg.minRukuSep && vangle(rk, sj) >= cfg.minCentroidSep
            list.append(Centroid(label: .ruku, vec: rk, out: rukuOk ? .ruku : .stand))
        }
        centroids = list
        rukuDetectable = rukuOk
    }

    private func classify(_ gv: Vec3) -> (label: Posture?, conf: Double, angle: Double) {
        let angle = vangle(gv, anchor!)
        let scale = model.confScale
        if let cents = centroids {
            var best: Posture? = nil, d1 = 1e9, d2 = 1e9
            for c in cents { let d = vangle(gv, c.vec); if d < d1 { d1 = d; best = c.out } }
            for c in cents where c.out != best { let d = vangle(gv, c.vec); if d < d2 { d2 = d } }
            if d1 > cfg.maxCentroidDist { return (nil, 0, angle) }
            let conf = d2 >= 1e8 ? 1 : max(0, min(1, (d2 - d1) / (d2 + d1 + 1e-9) * 2))
            return (best, conf * scale, angle)
        }
        for b in model.bands where angle >= b.lo && angle < b.hi {
            let dist = min(b.lo > 0 ? angle - b.lo : 1e9, b.hi < 180 ? b.hi - angle : 1e9)
            return (b.label, (0.55 + 0.45 * max(0, min(1, dist / 6))) * scale, angle)
        }
        return (nil, 0, angle)
    }

    private func segmentStep(_ t: Double, _ label: Posture?, _ conf: Double) {
        guard let label else {
            if energy > gapPeak { gapPeak = energy }
            if moveSince == nil { moveSince = t }
            cand = nil
            if cur != nil && t - moveSince! >= cfg.transitionHold { closeCurrent() }
            return
        }
        moveSince = nil
        if let c = cur, c.label == label { c.end = t; c.confSum += conf; c.n += 1; cand = nil; return }
        if cand != label { cand = label; candSince = t; candConfSum = 0; candN = 0 }
        candConfSum += conf; candN += 1
        if t - candSince >= (cfg.minDwell[label] ?? 0.6) {
            closeCurrent()
            openSegment(label, candSince, t, candConfSum, candN)
            cand = nil
        }
    }

    private func closeCurrent() { if let c = cur { segs.append(c) }; cur = nil }

    private func openSegment(_ label: Posture, _ start: Double, _ t: Double, _ cs: Double, _ n: Int) {
        let last = segs.last
        if let last, !last.resolved, last.label == label, start - last.end <= cfg.mergeGap {
            segs.removeLast(); last.end = t; last.confSum += cs; last.n += n; cur = last; gapPeak = 0; return
        }
        if let last, !last.resolved { resolve(last, next: label, nextEntryPeak: gapPeak) }
        cur = Segment(label: label, start: start, end: t, confSum: cs, n: n, entryPeak: gapPeak)
        gapPeak = 0
    }

    private func onFeet(_ l: Posture?) -> Bool { l == .stand || l == .ruku }
    private func floor(_ l: Posture?) -> Bool { l == .sujood || l == .sit }

    private func resolve(_ seg: Segment, next nextLabel: Posture?, nextEntryPeak: Double) {
        seg.resolved = true
        var eff = seg.label, inferred = false
        let dur = seg.end - seg.start, prev = prevEff
        if floor(eff) && onFeet(prev) && seg.entryPeak < cfg.floorEntryPeak { eff = .stand }
        var next = nextLabel
        if floor(next) && onFeet(seg.label) && nextEntryPeak < cfg.floorEntryPeak { next = .stand }
        if eff == .stand && seg.label == .stand && dur <= cfg.inferMaxSec && seg.entryPeak >= cfg.inferEntryPeak {
            if prev == .sujood && next == .sujood { eff = .sit; inferred = true }
            else if next == .sit && (prev == .sit || pair == 0) { eff = .sujood; inferred = true }
            else if prev == .sit && pair == 1 { eff = .sujood; inferred = true }
        }
        seg.eff = eff; seg.inferred = inferred
        seg.conf = seg.n > 0 ? seg.confSum / Double(seg.n) : 0
        count(seg, dur)
        prevEff = eff
    }

    private func count(_ seg: Segment, _ dur: Double) {
        let t = seg.end
        switch seg.eff {
        case .stand?:
            if dur >= cfg.minStandForRakah {
                standSeen = true
                if pair == 1 { tilawah += 1; pair = 0; emit("tilawah", t) }
            }
        case .ruku?:
            rukuSeen = true; standSeen = true
        case .sujood?:
            sujood += 1
            if seg.inferred { inferredCount += 1 }
            confSum += seg.conf * (seg.inferred ? 0.6 : 1); confN += 1
            if dur > cfg.maxSujoodSec { warn("longSujood", t) }
            if pair == 0 {
                pair = 1; jalsahSeen = false
                emit("sujood", t, index: sujood)
            } else {
                if !jalsahSeen { warn("noJalsah", t) }
                let gate = rukuDetectable ? rukuSeen : standSeen
                if gate {
                    rakah += 1; standSeen = false; rukuSeen = false
                    emit("rakah", t, index: rakah)
                    if target > 0 && rakah > target { warn("overTarget", t) }
                } else {
                    sahw += 1
                    emit("sahw", t)
                }
                pair = 0
            }
        case .sit?:
            if pair == 1 { jalsahSeen = true }
        case nil:
            break
        }
    }

    private func rel(_ t: Double) -> Double { ((t - (t0 ?? 0)) * 100).rounded() / 100 }
    private func warn(_ code: String, _ t: Double) { warnings.append(EngineWarning(code: code, t: rel(t))); emit("warning", t, code: code) }
    private func emit(_ type: String, _ t: Double, index: Int? = nil, code: String? = nil) {
        onEvent?(EngineEvent(type: type, t: rel(t), index: index, code: code))
    }

    public func livePosture() -> LivePosture {
        guard anchor != nil else { return .calibrating }
        guard let c = cur else { return .transition }
        switch c.label {
        case .stand: return .qiyam
        case .ruku: return .ruku
        case .sujood: return .sujood
        case .sit: return pair == 1 ? .jalsah : (rakah > 0 ? .tashahhud : .jalsah)
        }
    }

    public func snapshot() -> EngineSnapshot {
        var s = EngineSnapshot()
        s.anchored = anchor != nil; s.calibrated = centroids != nil; s.profile = model.id
        s.posture = livePosture()
        if let c = cur, c.n > 0 { s.confidence = c.confSum / Double(c.n) }
        s.angle = liveAngle; s.moving = moving
        s.rakah = rakah; s.sujood = sujood; s.sahw = sahw; s.tilawah = tilawah; s.inferred = inferredCount
        s.target = target; s.expectedSujood = target * 2; s.complete = target > 0 && rakah >= target
        s.warnings = warnings
        s.reanchors = reanchors
        return s
    }

    public func finish() -> EngineSnapshot {
        closeCurrent()
        if let last = segs.last, !last.resolved { resolve(last, next: nil, nextEntryPeak: 0) }
        if anchor == nil { warn("noAnchor", lastT) }
        if pair == 1 { warn("unpairedSujood", lastT) }
        if target > 0 && rakah != target { warn("targetMismatch", lastT) }
        let nCodes = Set(warnings.map { $0.code }).count
        let base = confN > 0 ? confSum / Double(confN) : 0
        var s = snapshot()
        s.reliability = (max(0, min(1, base * pow(0.85, Double(nCodes)))) * 1000).rounded() / 1000
        let t00 = t0 ?? 0
        s.segments = segs.map {
            SegmentRecord(label: ($0.eff ?? $0.label).rawValue, raw: $0.label.rawValue,
                          start: (($0.start - t00) * 100).rounded() / 100, end: (($0.end - t00) * 100).rounded() / 100,
                          conf: ($0.conf * 100).rounded() / 100, inferred: $0.inferred)
        }
        return s
    }
}

/// Collects the mean gravity direction of still samples during one guided calibration step.
public final class CalibrationStep {
    private var buf: [Vec3] = []; private var energy = 0.2; private var lastT: Double?
    public init() {}
    public func push(t: Double, gx: Double, gy: Double, gz: Double, lin: Double) {
        var dt = lastT.map { t - $0 } ?? 0.02; lastT = t
        if !(dt > 0) || dt > 0.5 { dt = 0.02 }
        energy += (abs(lin) - energy) * (1 - exp(-dt / 0.20))
        if let v = vnorm(Vec3(gx, gy, gz)), energy < 0.08 { buf.append(v) }
    }
    public func result() -> (vector: [Double], spread: Double, samples: Int)? {
        guard buf.count >= 25, let m = meanDir(buf) else { return nil }
        let spread = buf.map { vangle($0, m) }.max() ?? 0
        return ([m.x, m.y, m.z], spread, buf.count)
    }
}
