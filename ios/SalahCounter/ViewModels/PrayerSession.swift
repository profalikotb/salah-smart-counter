import Foundation
import SwiftUI

enum AppSettingsKeys {
    static let profile = "profile", haptics = "haptics", tolerance = "motionTolerance", traces = "recordTraces"
}

/// Lives on MotionService.queue only (never touched from the main thread) — no locks, no actor hops per sample.
final class EngineRunner: @unchecked Sendable {
    let engine: SalahEngine
    let recorder: TraceRecorder?
    private var count = 0
    private let onSnapshot: @Sendable (EngineSnapshot) -> Void

    init(engine: SalahEngine, recorder: TraceRecorder?, onSnapshot: @escaping @Sendable (EngineSnapshot) -> Void) {
        self.engine = engine; self.recorder = recorder; self.onSnapshot = onSnapshot
    }
    func handle(_ t: Double, _ gx: Double, _ gy: Double, _ gz: Double, _ lin: Double) {
        engine.push(t: t, gx: gx, gy: gy, gz: gz, lin: lin)
        recorder?.append(t, gx, gy, gz, lin)
        count += 1
        if count % 10 == 0 { onSnapshot(engine.snapshot()) }   // ~5 Hz UI refresh at 50 Hz sampling
    }
    func finish() -> EngineSnapshot { recorder?.end(); return engine.finish() }
}

/// Drives one prayer: Core Motion -> SalahEngine (motion queue) -> throttled snapshots on the main actor.
@MainActor final class PrayerSession: ObservableObject {
    @Published private(set) var snapshot = EngineSnapshot()
    @Published private(set) var isRunning = false
    @Published private(set) var prayer: PrayerType = .fajr
    @Published private(set) var startedAt = Date()
    @Published private(set) var interrupted = false
    @Published var draft: PrayerRecord?          // set after Stop; edited in the result sheet

    private var runner: EngineRunner?
    private var profile: PocketProfile = .rightThigh
    private var calibrated = false

    func start(prayer: PrayerType, rakahs: Int, calibrations: CalibrationStore) {
        let d = UserDefaults.standard
        profile = PocketProfile(rawValue: d.string(forKey: AppSettingsKeys.profile) ?? "") ?? .rightThigh
        let haptics = d.bool(forKey: AppSettingsKeys.haptics)
        var cfg = EngineConfig()
        let tol = d.double(forKey: AppSettingsKeys.tolerance)
        cfg.motionTolerance = tol > 0 ? tol : 1.0
        let cal = calibrations.byProfile[profile]
        calibrated = cal != nil

        let eng = SalahEngine(profile: profile, targetRakahs: rakahs, calibration: cal, config: cfg)
        if haptics {
            eng.onEvent = { e in if e.type == "rakah" { Task { @MainActor in Cue.tick() } } }
        }
        let rec: TraceRecorder? = d.bool(forKey: AppSettingsKeys.traces) ? TraceRecorder() : nil
        rec?.begin(label: prayer.rawValue)
        let r = EngineRunner(engine: eng, recorder: rec) { [weak self] s in
            Task { @MainActor in self?.snapshot = s }
        }

        self.runner = r
        self.prayer = prayer
        self.startedAt = Date()
        self.interrupted = false
        self.snapshot = eng.snapshot()
        self.isRunning = true

        PocketMode.enable()
        MotionService.shared.start { @Sendable t, gx, gy, gz, lin in r.handle(t, gx, gy, gz, lin) }
    }

    func stop() {
        guard isRunning, let r = runner else { return }
        MotionService.shared.stop()
        PocketMode.disable()
        runner = nil
        let prayer = self.prayer, started = self.startedAt, interrupted = self.interrupted
        let profile = self.profile, calibrated = self.calibrated
        // Queued behind any in-flight samples, so the engine sees every sample before finish().
        MotionService.shared.queue.addOperation { [weak self] in
            let result = r.finish()
            let trace = r.recorder?.fileName
            Task { @MainActor in
                guard let self else { return }
                self.snapshot = result
                self.isRunning = false
                let draft = PrayerRecord(
                    prayer: prayer, date: started, durationSec: Date().timeIntervalSince(started),
                    targetRakahs: result.target, detectedRakahs: result.rakah, detectedSujood: result.sujood,
                    sahw: result.sahw, tilawah: result.tilawah, inferredSujood: result.inferred,
                    correctedRakahs: nil, correctedSujood: nil,
                    reliability: interrupted ? result.reliability * 0.5 : result.reliability,
                    warnings: Array(Set(result.warnings.map { $0.code } + (interrupted ? ["interrupted"] : []))).sorted(),
                    notes: "", profile: profile, calibrated: calibrated, interrupted: interrupted, traceFile: trace)
                // Present the summary after the full-screen counter has finished dismissing.
                try? await Task.sleep(nanoseconds: 600_000_000)
                self.draft = draft
            }
        }
    }

    /// Discards the current run and starts again with the same prayer.
    func reset(calibrations: CalibrationStore) {
        guard isRunning else { return }
        let p = prayer, target = snapshot.target
        MotionService.shared.stop()
        if let r = runner { MotionService.shared.queue.addOperation { r.recorder?.end() } }
        runner = nil
        isRunning = false
        start(prayer: p, rakahs: target, calibrations: calibrations)
    }

    /// Pressing the side button suspends the app and iOS stops motion updates — record that gap honestly.
    func scenePhaseChanged(_ phase: ScenePhase) {
        if isRunning && phase == .background { interrupted = true }
    }
}
