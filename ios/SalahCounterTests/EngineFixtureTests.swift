import XCTest
@testable import SalahCounter

/// Replays shared/fixtures (golden traces produced by tools/run_tests.cjs) and asserts the Swift port
/// matches the JS reference implementation exactly.
final class EngineFixtureTests: XCTestCase {
    struct Fixture: Decodable {
        struct Cal: Decodable { let stand: [Double]; let ruku: [Double]?; let sujood: [Double]; let sit: [Double]? }
        struct Exp: Decodable { let rakah: Int; let sujood: Int; let sahw: Int; let tilawah: Int }
        let file: String; let profile: String; let targetRakahs: Int; let calibration: Cal?; let expected: Exp
    }

    func testGoldenTracesMatchReference() throws {
        let dir = try XCTUnwrap(Bundle(for: Self.self).url(forResource: "fixtures", withExtension: nil), "fixtures folder missing from test bundle")
        let fixtures = try JSONDecoder().decode([Fixture].self, from: Data(contentsOf: dir.appendingPathComponent("fixtures.json")))
        XCTAssertFalse(fixtures.isEmpty)
        for f in fixtures {
            let profile = PocketProfile(rawValue: f.profile) ?? .rightThigh
            let cal = f.calibration.map { Calibration(profile: profile, stand: $0.stand, ruku: $0.ruku, sujood: $0.sujood, sit: $0.sit) }
            let engine = SalahEngine(profile: profile, targetRakahs: f.targetRakahs, calibration: cal)
            let csv = try String(contentsOf: dir.appendingPathComponent(f.file), encoding: .utf8)
            for line in csv.split(separator: "\n").dropFirst() {
                let p = line.split(separator: ",").compactMap { Double($0) }
                guard p.count == 5 else { continue }
                engine.push(t: p[0], gx: p[1], gy: p[2], gz: p[3], lin: p[4])
            }
            let r = engine.finish()
            XCTAssertEqual(r.rakah, f.expected.rakah, "\(f.file) rakah")
            XCTAssertEqual(r.sujood, f.expected.sujood, "\(f.file) sujood")
            XCTAssertEqual(r.sahw, f.expected.sahw, "\(f.file) sahw")
            XCTAssertEqual(r.tilawah, f.expected.tilawah, "\(f.file) tilawah")
        }
    }

    func testCalibrationQuality() {
        let q = evaluateCalibration(Calibration(profile: .rightThigh, stand: [0, -1, 0], ruku: [0, -0.997, -0.07],
                                                sujood: [0, -0.927, -0.375], sit: [0, -0.087, -0.996]))
        XCTAssertEqual(q.rating, "good")
        XCTAssertFalse(q.rukuDetectable)
    }
}
