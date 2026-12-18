import Foundation
import CoreMotion
import UIKit
import AudioToolbox

// MARK: - Motion

/// Core Motion device-motion stream (sensor-fused gravity + user acceleration, both in g) on a private serial queue.
/// iOS stops delivering these updates when the app is suspended, which is why Pocket Mode keeps the app in the
/// foreground with proximity monitoring instead of relying on any background mode.
final class MotionService {
    static let shared = MotionService()
    let queue: OperationQueue = {
        let q = OperationQueue(); q.name = "salah.motion"; q.maxConcurrentOperationCount = 1; q.qualityOfService = .userInteractive; return q
    }()
    private let manager = CMMotionManager()
    var isAvailable: Bool { manager.isDeviceMotionAvailable }

    func start(hz: Double = 50, handler: @escaping @Sendable (_ t: Double, _ gx: Double, _ gy: Double, _ gz: Double, _ lin: Double) -> Void) {
        guard manager.isDeviceMotionAvailable else { return }
        if manager.isDeviceMotionActive { manager.stopDeviceMotionUpdates() }
        manager.deviceMotionUpdateInterval = 1.0 / hz
        manager.startDeviceMotionUpdates(using: .xArbitraryZVertical, to: queue) { m, _ in
            guard let m else { return }
            let a = m.userAcceleration
            handler(m.timestamp, m.gravity.x, m.gravity.y, m.gravity.z, (a.x * a.x + a.y * a.y + a.z * a.z).squareRoot())
        }
    }
    func stop() { manager.stopDeviceMotionUpdates() }
}

/// Screen-off-in-pocket without leaving the foreground: the proximity sensor blanks the display and blocks
/// touches (as during a phone call) while the app keeps running; the idle timer is disabled so iOS never auto-locks.
@MainActor enum PocketMode {
    static func enable() {
        UIApplication.shared.isIdleTimerDisabled = true
        UIDevice.current.isProximityMonitoringEnabled = true
    }
    static func disable() {
        UIDevice.current.isProximityMonitoringEnabled = false
        UIApplication.shared.isIdleTimerDisabled = false
    }
    /// True only on devices with a proximity sensor (all iPhones; not iPad).
    static var isSupported: Bool {
        let d = UIDevice.current, was = d.isProximityMonitoringEnabled
        d.isProximityMonitoringEnabled = true
        let ok = d.isProximityMonitoringEnabled
        d.isProximityMonitoringEnabled = was
        return ok
    }
}

enum Cue {
    /// Used only during calibration and (optionally, off by default) at rak'ah completion — never sound during prayer.
    @MainActor static func tick(strong: Bool = false) {
        let g = UIImpactFeedbackGenerator(style: strong ? .heavy : .medium); g.impactOccurred()
    }
    @MainActor static func calibrationBeep() {
        AudioServicesPlaySystemSound(1057)
        UINotificationFeedbackGenerator().notificationOccurred(.success)
    }
}

// MARK: - Stores

@MainActor final class HistoryStore: ObservableObject {
    @Published private(set) var records: [PrayerRecord] = []
    private let url: URL = {
        let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir.appendingPathComponent("history.json")
    }()

    init() { load() }

    func add(_ r: PrayerRecord) { records.insert(r, at: 0); save() }
    func update(_ r: PrayerRecord) { if let i = records.firstIndex(where: { $0.id == r.id }) { records[i] = r; save() } }
    func delete(at offsets: IndexSet) {
        for i in offsets { if let f = records[i].traceFile { try? FileManager.default.removeItem(at: TraceRecorder.directory.appendingPathComponent(f)) } }
        records.remove(atOffsets: offsets); save()
    }

    private func load() {
        guard let d = try? Data(contentsOf: url) else { return }
        let dec = JSONDecoder(); dec.dateDecodingStrategy = .iso8601
        records = (try? dec.decode([PrayerRecord].self, from: d)) ?? []
    }
    private func save() {
        let enc = JSONEncoder(); enc.dateEncodingStrategy = .iso8601
        if let d = try? enc.encode(records) { try? d.write(to: url, options: [.atomic, .completeFileProtection]) }
    }

    /// CSV export for backup/analysis (user-initiated only; nothing leaves the device otherwise).
    func exportCSV() -> URL {
        var s = "date,prayer,target,detected_rakahs,detected_sujood,corrected_rakahs,corrected_sujood,sahw,tilawah,reliability,profile,calibrated,interrupted,notes\n"
        for r in records {
            let note = r.notes.replacingOccurrences(of: "\"", with: "\"\"")
            s += "\(Fmt.dateTime(r.date)),\(r.prayer.english),\(r.targetRakahs),\(r.detectedRakahs),\(r.detectedSujood),\(r.correctedRakahs.map(String.init) ?? ""),\(r.correctedSujood.map(String.init) ?? ""),\(r.sahw),\(r.tilawah),\(Fmt.percent(r.reliability)),\(r.profile.rawValue),\(r.calibrated),\(r.interrupted),\"\(note)\"\n"
        }
        let u = FileManager.default.temporaryDirectory.appendingPathComponent("salah_history.csv")
        try? Data(("\u{FEFF}" + s).utf8).write(to: u)
        return u
    }
}

@MainActor final class CalibrationStore: ObservableObject {
    @Published private(set) var byProfile: [PocketProfile: Calibration] = [:]
    private let key = "calibrations.v1"
    init() {
        if let d = UserDefaults.standard.data(forKey: key), let m = try? JSONDecoder().decode([String: Calibration].self, from: d) {
            for (k, v) in m { if let p = PocketProfile(rawValue: k) { byProfile[p] = v } }
        }
    }
    func set(_ c: Calibration) { byProfile[c.profile] = c; persist() }
    func clear(_ p: PocketProfile) { byProfile[p] = nil; persist() }
    private func persist() {
        let m = Dictionary(uniqueKeysWithValues: byProfile.map { ($0.key.rawValue, $0.value) })
        if let d = try? JSONEncoder().encode(m) { UserDefaults.standard.set(d, forKey: key) }
    }
}

/// Optional raw sensor recording (Settings ▸ Record sensor traces) — the data needed to tune thresholds on real pockets.
/// Same CSV format as shared/fixtures, so traces replay in the web prototype and in the test suites.
final class TraceRecorder {
    static var directory: URL {
        let d = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("traces")
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        return d
    }
    private var handle: FileHandle?
    private var buffer = ""
    private(set) var fileName: String?

    func begin(label: String) {
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "yyyyMMdd_HHmmss"
        let name = "trace_\(label)_\(f.string(from: Date())).csv"
        let url = TraceRecorder.directory.appendingPathComponent(name)
        FileManager.default.createFile(atPath: url.path, contents: Data("t,gx,gy,gz,lin\n".utf8))
        handle = try? FileHandle(forWritingTo: url); handle?.seekToEndOfFile()
        fileName = name
    }
    func append(_ t: Double, _ gx: Double, _ gy: Double, _ gz: Double, _ lin: Double) {
        guard handle != nil else { return }
        buffer += String(format: "%.3f,%.5f,%.5f,%.5f,%.5f\n", t, gx, gy, gz, lin)
        if buffer.utf8.count > 16_384 { flush() }
    }
    func end() { flush(); try? handle?.close(); handle = nil }
    private func flush() { if !buffer.isEmpty { handle?.write(Data(buffer.utf8)); buffer = "" } }
}
