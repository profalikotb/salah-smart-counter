import Foundation
import SwiftUI

/// Holds the active calibration step; used only on MotionService.queue.
final class CalibrationSink: @unchecked Sendable {
    var step: CalibrationStep?
}

/// Guided, timed calibration with the phone already in the pocket: a haptic + tick marks each step,
/// so the user never needs to look at the screen. Sound is allowed here (this is not prayer).
@MainActor final class CalibrationModel: ObservableObject {
    enum Phase: Equatable { case idle, prepare, hold, done, failed(String) }
    struct Step { let key: String; let titleKey: String }
    static let steps = [Step(key: "stand", titleKey: "cal_step_stand"), Step(key: "ruku", titleKey: "cal_step_ruku"),
                        Step(key: "sujood", titleKey: "cal_step_sujood"), Step(key: "sit", titleKey: "cal_step_sit")]

    @Published private(set) var phase: Phase = .idle
    @Published private(set) var stepIndex = 0
    @Published private(set) var secondsLeft = 0
    @Published private(set) var quality: CalibrationQuality?
    private(set) var pending: Calibration?

    private let sink = CalibrationSink()
    private var results: [String: [Double]] = [:]
    private var timer: Timer?
    private var profile: PocketProfile = .rightThigh
    private let firstPrep = 8, prep = 5, hold = 4

    func begin(profile: PocketProfile) {
        self.profile = profile
        results = [:]; quality = nil; pending = nil; stepIndex = 0
        PocketMode.enable()
        let sink = self.sink
        MotionService.shared.start { @Sendable t, gx, gy, gz, lin in sink.step?.push(t: t, gx: gx, gy: gy, gz: gz, lin: lin) }
        runPrepare(seconds: firstPrep)
    }

    func cancel() { teardown(); phase = .idle }

    private func runPrepare(seconds: Int) {
        phase = .prepare; secondsLeft = seconds
        countdown { [weak self] in self?.runHold() }
    }

    private func runHold() {
        Cue.calibrationBeep()
        let step = CalibrationStep(), sink = self.sink
        MotionService.shared.queue.addOperation { sink.step = step }
        phase = .hold; secondsLeft = hold
        countdown { [weak self] in
            MotionService.shared.queue.addOperation {
                let v = step.result()?.vector
                sink.step = nil
                Task { @MainActor in self?.stepFinished(v) }
            }
        }
    }

    private func stepFinished(_ v: [Double]?) {
        guard phase == .hold else { return }
        guard let v else { teardown(); phase = .failed(L("cal_fail_moving")); return }
        results[Self.steps[stepIndex].key] = v
        Cue.tick(strong: true)
        if stepIndex + 1 < Self.steps.count { stepIndex += 1; runPrepare(seconds: prep); return }
        let cal = Calibration(profile: profile, stand: results["stand"]!, ruku: results["ruku"], sujood: results["sujood"]!, sit: results["sit"])
        quality = evaluateCalibration(cal)
        pending = cal
        teardown()
        phase = .done
    }

    private func teardown() {
        timer?.invalidate(); timer = nil
        MotionService.shared.stop()
        let sink = self.sink
        MotionService.shared.queue.addOperation { sink.step = nil }
        PocketMode.disable()
    }

    private func countdown(_ then: @escaping @MainActor () -> Void) {
        timer?.invalidate()
        timer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { [weak self] _ in
            Task { @MainActor in
                guard let self else { return }
                self.secondsLeft -= 1
                if self.secondsLeft <= 0 { self.timer?.invalidate(); self.timer = nil; then() }
            }
        }
    }
}
