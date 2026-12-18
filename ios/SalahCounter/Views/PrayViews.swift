import SwiftUI

struct PrayView: View {
    @EnvironmentObject var session: PrayerSession
    @EnvironmentObject var calibrations: CalibrationStore
    @AppStorage(AppSettingsKeys.profile) private var profileRaw = PocketProfile.rightThigh.rawValue
    @State private var selected: PrayerType = .fajr
    @State private var rakahs = 2

    private var profile: PocketProfile { PocketProfile(rawValue: profileRaw) ?? .rightThigh }
    private let cols = [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)]

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 16) {
                    LazyVGrid(columns: cols, spacing: 10) {
                        ForEach(PrayerType.allCases) { p in
                            Button { selected = p; rakahs = p.defaultRakahs } label: {
                                VStack(spacing: 2) {
                                    Text(p.arabic).font(.system(size: 19, weight: .bold))
                                    Text(p.english).font(.caption).foregroundStyle(selected == p ? .white.opacity(0.8) : Theme.muted)
                                    Text("\(p.defaultRakahs)").font(.caption2.monospacedDigit()).foregroundStyle(selected == p ? Theme.gold : Theme.muted)
                                }
                                .frame(maxWidth: .infinity, minHeight: 74)
                                .foregroundStyle(selected == p ? .white : Theme.ink)
                                .background(selected == p ? Theme.green : Theme.card, in: RoundedRectangle(cornerRadius: 14))
                                .overlay(RoundedRectangle(cornerRadius: 14).stroke(selected == p ? Theme.gold : .clear, lineWidth: 1.5))
                            }
                            .buttonStyle(.plain)
                        }
                    }

                    HStack {
                        Text(L("rakah_count")).font(.headline)
                        Spacer()
                        Stepper(value: $rakahs, in: 1...12) { Text("\(rakahs)").font(.title2.bold().monospacedDigit()) }
                            .fixedSize()
                            .disabled(selected.isFard)
                    }
                    .padding(14).background(Theme.card, in: RoundedRectangle(cornerRadius: 14))

                    HStack(spacing: 10) {
                        Image(systemName: calibrations.byProfile[profile] != nil ? "checkmark.seal.fill" : "exclamationmark.triangle.fill")
                            .foregroundStyle(calibrations.byProfile[profile] != nil ? Theme.green2 : .orange)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(profile.title).font(.subheadline.bold())
                            Text(calibrations.byProfile[profile] != nil ? L("calibrated_yes") : L("calibrated_no")).font(.caption).foregroundStyle(Theme.muted)
                        }
                        Spacer()
                    }
                    .padding(14).background(Theme.card, in: RoundedRectangle(cornerRadius: 14))

                    Button {
                        session.start(prayer: selected, rakahs: rakahs, calibrations: calibrations)
                    } label: {
                        Text(L("start_prayer")).font(.title3.bold()).frame(maxWidth: .infinity, minHeight: 58)
                    }
                    .buttonStyle(.borderedProminent).tint(Theme.green)
                    .disabled(!MotionService.shared.isAvailable)

                    Text(L("start_hint")).font(.footnote).foregroundStyle(Theme.muted).multilineTextAlignment(.center)
                }
                .padding(16)
            }
            .background(Theme.ivory.ignoresSafeArea())
            .navigationTitle(L("app_title"))
        }
        .onAppear { rakahs = selected.defaultRakahs }
    }
}

struct LiveCounterView: View {
    @EnvironmentObject var session: PrayerSession
    @EnvironmentObject var calibrations: CalibrationStore
    @State private var confirmReset = false

    var body: some View {
        let s = session.snapshot
        let target = max(s.target, 1)
        VStack(spacing: 18) {
            Text(L("current_prayer")).font(.caption).foregroundStyle(.white.opacity(0.6))
            Text(session.prayer.bilingual).font(.title2.bold()).foregroundStyle(.white)

            ZStack {
                Circle().stroke(.white.opacity(0.08), lineWidth: 14)
                Circle().trim(from: 0, to: min(1, CGFloat(s.rakah) / CGFloat(target)))
                    .stroke(Theme.gold, style: StrokeStyle(lineWidth: 14, lineCap: .round)).rotationEffect(.degrees(-90))
                VStack(spacing: 0) {
                    Text(L("rakah")).font(.headline).foregroundStyle(.white.opacity(0.7))
                    Text("\(s.rakah) / \(s.target)").font(.system(size: 76, weight: .heavy, design: .rounded).monospacedDigit()).foregroundStyle(.white)
                        .environment(\.layoutDirection, .leftToRight)
                }
            }
            .frame(width: 250, height: 250)

            HStack(spacing: 12) {
                stat(L("sujood"), "\(s.sujood) / \(s.expectedSujood)")
                stat(L("posture"), s.posture.title)
            }
            confidenceBar(s)

            if s.complete { Label(L("prayer_complete"), systemImage: "checkmark.circle.fill").foregroundStyle(Theme.gold).font(.headline) }
            if session.interrupted { Label(L("warn_interrupted"), systemImage: "exclamationmark.triangle.fill").foregroundStyle(.orange).font(.footnote) }
            Text(s.anchored ? L("pocket_hint") : L("anchor_hint")).font(.footnote).foregroundStyle(.white.opacity(0.6)).multilineTextAlignment(.center)

            Spacer(minLength: 0)
            HStack(spacing: 12) {
                Button(role: .destructive) { confirmReset = true } label: { Text(L("reset")).frame(maxWidth: .infinity, minHeight: 50) }
                    .buttonStyle(.bordered).tint(.white)
                Button { session.stop() } label: { Text(L("stop")).font(.headline).frame(maxWidth: .infinity, minHeight: 50) }
                    .buttonStyle(.borderedProminent).tint(Theme.gold)
            }
        }
        .padding(20)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(LinearGradient(colors: [Theme.green, Color.black], startPoint: .top, endPoint: .bottom).ignoresSafeArea())
        .confirmationDialog(L("reset_confirm"), isPresented: $confirmReset, titleVisibility: .visible) {
            Button(L("reset"), role: .destructive) { session.reset(calibrations: calibrations) }
        }
    }

    private func stat(_ title: String, _ value: String) -> some View {
        VStack(spacing: 4) {
            Text(title).font(.caption).foregroundStyle(.white.opacity(0.6))
            Text(value).font(.system(size: 26, weight: .bold, design: .rounded).monospacedDigit()).foregroundStyle(.white).lineLimit(1).minimumScaleFactor(0.6)
        }
        .frame(maxWidth: .infinity, minHeight: 78)
        .background(.white.opacity(0.07), in: RoundedRectangle(cornerRadius: 14))
    }

    private func confidenceBar(_ s: EngineSnapshot) -> some View {
        let c = s.anchored && s.posture != .transition ? s.confidence : 0
        return VStack(alignment: .leading, spacing: 6) {
            HStack { Text(L("confidence")); Spacer(); Text(Fmt.percent(c)).monospacedDigit() }.font(.caption).foregroundStyle(.white.opacity(0.7))
            GeometryReader { g in
                ZStack(alignment: .leading) {
                    Capsule().fill(.white.opacity(0.1))
                    Capsule().fill(c >= 0.75 ? Theme.gold : (c >= 0.5 ? Color.orange : Color.red)).frame(width: g.size.width * c)
                }
            }.frame(height: 8)
        }
    }
}

struct ResultView: View {
    @EnvironmentObject var session: PrayerSession
    @EnvironmentObject var history: HistoryStore
    @State var record: PrayerRecord
    @State private var rakahs = 0
    @State private var sujood = 0

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    row(L("prayer"), record.prayer.bilingual)
                    row(L("detected_rakahs"), "\(record.detectedRakahs) / \(record.targetRakahs)")
                    row(L("detected_sujood"), "\(record.detectedSujood) / \(record.targetRakahs * 2)")
                    if record.sahw > 0 { row(L("sahw_detected"), "\(record.sahw)") }
                    if record.tilawah > 0 { row(L("tilawah_detected"), "\(record.tilawah)") }
                    row(L("reliability"), Fmt.percent(record.reliability))
                    row(L("duration"), Fmt.duration(record.durationSec))
                }
                if !record.warnings.isEmpty {
                    Section(L("warnings")) {
                        ForEach(record.warnings, id: \.self) { Label(warningText($0), systemImage: "exclamationmark.triangle").font(.footnote) }
                    }
                }
                Section(header: Text(L("correction")), footer: Text(L("not_validity"))) {
                    Stepper(value: $rakahs, in: 0...20) { HStack { Text(L("rakah")); Spacer(); Text("\(rakahs)").monospacedDigit() } }
                    Stepper(value: $sujood, in: 0...40) { HStack { Text(L("sujood")); Spacer(); Text("\(sujood)").monospacedDigit() } }
                    TextField(L("notes"), text: $record.notes, axis: .vertical)
                }
            }
            .navigationTitle(L("prayer_summary"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(L("discard"), role: .destructive) { session.draft = nil } }
                ToolbarItem(placement: .confirmationAction) {
                    Button(L("save")) {
                        var r = record
                        r.correctedRakahs = rakahs != r.detectedRakahs ? rakahs : nil
                        r.correctedSujood = sujood != r.detectedSujood ? sujood : nil
                        history.add(r)
                        session.draft = nil
                    }
                }
            }
            .onAppear { rakahs = record.detectedRakahs; sujood = record.detectedSujood }
        }
        .interactiveDismissDisabled()
    }

    private func row(_ k: String, _ v: String) -> some View {
        HStack { Text(k).foregroundStyle(Theme.muted); Spacer(); Text(v).bold().monospacedDigit() }
    }
}
