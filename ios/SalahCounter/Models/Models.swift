import Foundation
import SwiftUI
import UIKit

func L(_ key: String) -> String { NSLocalizedString(key, comment: "") }

enum PrayerType: String, Codable, CaseIterable, Identifiable {
    case fajr, dhuhr, asr, maghrib, isha, sunnah, witr, tahajjud, custom
    var id: String { rawValue }
    var defaultRakahs: Int {
        switch self { case .fajr: return 2; case .dhuhr, .asr, .isha: return 4; case .maghrib: return 3
        case .sunnah, .tahajjud, .custom: return 2; case .witr: return 3 }
    }
    var isFard: Bool { [.fajr, .dhuhr, .asr, .maghrib, .isha].contains(self) }
    var arabic: String {
        switch self { case .fajr: return "الفجر"; case .dhuhr: return "الظهر"; case .asr: return "العصر"; case .maghrib: return "المغرب"
        case .isha: return "العشاء"; case .sunnah: return "سنة"; case .witr: return "الوتر"; case .tahajjud: return "التهجد"; case .custom: return "نافلة" }
    }
    var english: String {
        switch self { case .fajr: return "Fajr"; case .dhuhr: return "Dhuhr"; case .asr: return "Asr"; case .maghrib: return "Maghrib"
        case .isha: return "Isha"; case .sunnah: return "Sunnah"; case .witr: return "Witr"; case .tahajjud: return "Tahajjud"; case .custom: return "Nafl" }
    }
    var bilingual: String { "\(arabic) — \(english)" }
}

extension PocketProfile {
    var title: String { L("profile_\(rawValue)") }
    var note: String { L("profile_\(rawValue)_note") }
}

extension LivePosture {
    var title: String { L("posture_\(rawValue)") }
}

struct PrayerRecord: Codable, Identifiable, Hashable {
    var id = UUID()
    var prayer: PrayerType
    var date: Date
    var durationSec: Double
    var targetRakahs: Int
    var detectedRakahs: Int
    var detectedSujood: Int
    var sahw: Int
    var tilawah: Int
    var inferredSujood: Int
    var correctedRakahs: Int?
    var correctedSujood: Int?
    var reliability: Double
    var warnings: [String]
    var notes: String
    var profile: PocketProfile
    var calibrated: Bool
    var interrupted: Bool
    var traceFile: String?

    var finalRakahs: Int { correctedRakahs ?? detectedRakahs }
    var finalSujood: Int { correctedSujood ?? detectedSujood }
    var wasCorrected: Bool { correctedRakahs != nil || correctedSujood != nil }
}

enum Fmt {
    // dd/MM/yyyy, 12-hour with AM/PM, Western digits (0-9) in both languages.
    static func dateTime(_ d: Date) -> String {
        let f = DateFormatter()
        let isAr = Locale.preferredLanguages.first?.hasPrefix("ar") ?? false
        f.locale = Locale(identifier: isAr ? "ar_EG@numbers=latn" : "en_US_POSIX")
        f.dateFormat = "dd/MM/yyyy  h:mm a"
        return f.string(from: d)
    }
    static func duration(_ s: Double) -> String { String(format: "%d:%02d", Int(s) / 60, Int(s) % 60) }
    static func percent(_ x: Double) -> String { "\(Int((x * 100).rounded()))%" }
}

func warningText(_ code: String) -> String { L("warn_\(code)") }

// MARK: - Theme
enum Theme {
    static let green = Color(light: 0x0B3D2E, dark: 0x0E4B38)
    static let green2 = Color(light: 0x145A41, dark: 0x1B6E50)
    static let gold = Color(light: 0xB8901F, dark: 0xD4AF37)
    static let ivory = Color(light: 0xFAF7EF, dark: 0x0A1712)
    static let card = Color(light: 0xFFFFFF, dark: 0x12241C)
    static let ink = Color(light: 0x10231B, dark: 0xEDEFEA)
    static let muted = Color(light: 0x5F6F67, dark: 0x9FB0A6)
}

extension Color {
    init(light: UInt32, dark: UInt32) {
        self = Color(UIColor { tc in
            let v = tc.userInterfaceStyle == .dark ? dark : light
            return UIColor(red: CGFloat((v >> 16) & 0xFF) / 255, green: CGFloat((v >> 8) & 0xFF) / 255, blue: CGFloat(v & 0xFF) / 255, alpha: 1)
        })
    }
}
