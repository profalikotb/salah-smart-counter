import SwiftUI

struct CalibrationView: View {
    @EnvironmentObject var calibrations: CalibrationStore
    @AppStorage(AppSettingsKeys.profile) private var profileRaw = PocketProfile.rightThigh.rawValue
    @StateObject private var model = CalibrationModel()
    private var profile: PocketProfile { PocketProfile(rawValue: profileRaw) ?? .rightThigh }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 16) {
                    Picker(L("pocket_position"), selection: $profileRaw) {
                        ForEach(PocketProfile.allCases) { Text($0.title).tag($0.rawValue) }
                    }
                    .pickerStyle(.menu).disabled(model.phase == .prepare || model.phase == .hold)
                    Text(profile.note).font(.footnote).foregroundStyle(Theme.muted).frame(maxWidth: .infinity, alignment: .leading)

                    card { content }

                    if let c = calibrations.byProfile[profile] {
                        HStack {
                            Label("\(L("last_calibration")): \(Fmt.dateTime(c.createdAt))", systemImage: "checkmark.seal").font(.footnote)
                            Spacer()
                            Button(L("delete"), role: .destructive) { calibrations.clear(profile) }.font(.footnote)
                        }
                    }
                }
                .padding(16)
            }
            .background(Theme.ivory.ignoresSafeArea())
            .navigationTitle(L("calibrate"))
        }
    }

    @ViewBuilder private var content: some View {
        switch model.phase {
        case .idle:
            VStack(spacing: 12) {
                Text(L("cal_intro")).font(.callout)
                Button { model.begin(profile: profile) } label: { Text(L("cal_start")).bold().frame(maxWidth: .infinity, minHeight: 50) }
                    .buttonStyle(.borderedProminent).tint(Theme.green)
            }
        case .prepare, .hold:
            VStack(spacing: 10) {
                Text("\(model.stepIndex + 1) / \(CalibrationModel.steps.count)").font(.caption.monospacedDigit()).foregroundStyle(Theme.muted)
                Text(L(CalibrationModel.steps[model.stepIndex].titleKey)).font(.title2.bold())
                Text(model.phase == .hold ? L("cal_hold") : L("cal_prepare")).foregroundStyle(model.phase == .hold ? Theme.green2 : Theme.muted)
                Text("\(model.secondsLeft)").font(.system(size: 64, weight: .heavy, design: .rounded).monospacedDigit())
                Button(L("cancel"), role: .cancel) { model.cancel() }
            }
        case .done:
            VStack(spacing: 10) {
                if let q = model.quality {
                    Text(L("cal_quality_\(q.rating)")).font(.headline).foregroundStyle(q.rating == "poor" ? .orange : Theme.green2)
                    Group {
                        Text("\(L("sep_stand_sujood")): \(Int(q.standSujood))°")
                        if let s = q.sujoodSit { Text("\(L("sep_sujood_sit")): \(Int(s))°") }
                        Text(q.rukuDetectable ? L("ruku_detectable") : L("ruku_not_detectable"))
                    }.font(.footnote).foregroundStyle(Theme.muted)
                }
                HStack {
                    Button(L("retry")) { model.begin(profile: profile) }.buttonStyle(.bordered)
                    Button(L("save")) { if let c = model.pending { calibrations.set(c) }; model.cancel() }
                        .buttonStyle(.borderedProminent).tint(Theme.green)
                }
            }
        case .failed(let msg):
            VStack(spacing: 10) {
                Text(msg).foregroundStyle(.orange)
                Button(L("retry")) { model.begin(profile: profile) }.buttonStyle(.borderedProminent).tint(Theme.green)
            }
        }
    }

    private func card<C: View>(@ViewBuilder _ c: () -> C) -> some View {
        c().padding(16).frame(maxWidth: .infinity).background(Theme.card, in: RoundedRectangle(cornerRadius: 16))
    }
}

struct HistoryView: View {
    @EnvironmentObject var history: HistoryStore
    var body: some View {
        NavigationStack {
            List {
                if history.records.isEmpty { Text(L("history_empty")).foregroundStyle(Theme.muted) }
                ForEach(history.records) { r in
                    VStack(alignment: .leading, spacing: 4) {
                        HStack {
                            Text(r.prayer.bilingual).font(.headline)
                            Spacer()
                            Text("\(r.finalRakahs)/\(r.targetRakahs)").font(.headline.monospacedDigit())
                                .foregroundStyle(r.finalRakahs == r.targetRakahs ? Theme.green2 : .orange)
                        }
                        HStack(spacing: 10) {
                            Text(Fmt.dateTime(r.date))
                            Text("\(L("sujood")) \(r.finalSujood)")
                            Text(Fmt.percent(r.reliability))
                            if r.wasCorrected { Image(systemName: "pencil.circle") }
                            if r.interrupted { Image(systemName: "exclamationmark.triangle").foregroundStyle(.orange) }
                        }
                        .font(.caption.monospacedDigit()).foregroundStyle(Theme.muted)
                        if !r.notes.isEmpty { Text(r.notes).font(.caption) }
                        if let f = r.traceFile {
                            ShareLink(item: TraceRecorder.directory.appendingPathComponent(f)) { Label(L("share_trace"), systemImage: "waveform.path.ecg") }.font(.caption)
                        }
                    }
                }
                .onDelete { history.delete(at: $0) }
            }
            .navigationTitle(L("history"))
            .toolbar {
                if !history.records.isEmpty {
                    ShareLink(item: history.exportCSV()) { Image(systemName: "square.and.arrow.up") }
                }
            }
        }
    }
}

struct SettingsView: View {
    @AppStorage(AppSettingsKeys.profile) private var profileRaw = PocketProfile.rightThigh.rawValue
    @AppStorage(AppSettingsKeys.haptics) private var haptics = false
    @AppStorage(AppSettingsKeys.tolerance) private var tolerance = 1.0
    @AppStorage(AppSettingsKeys.traces) private var traces = false

    var body: some View {
        NavigationStack {
            Form {
                Section(L("pocket_position")) {
                    Picker(L("pocket_position"), selection: $profileRaw) { ForEach(PocketProfile.allCases) { Text($0.title).tag($0.rawValue) } }
                }
                Section(footer: Text(L("haptics_footer"))) { Toggle(L("haptics"), isOn: $haptics) }
                Section(header: Text(L("motion_tolerance")), footer: Text(L("motion_tolerance_footer"))) {
                    Slider(value: $tolerance, in: 0.6...2.0, step: 0.1) { Text(L("motion_tolerance")) }
                    Text(String(format: "%.1f×", tolerance)).monospacedDigit()
                }
                Section(footer: Text(L("traces_footer"))) { Toggle(L("record_traces"), isOn: $traces) }
                Section(L("about_limits")) {
                    Text(L("limits_ios")).font(.footnote)
                    Text(L("not_validity")).font(.footnote)
                    Text(L("privacy_note")).font(.footnote)
                }
            }
            .navigationTitle(L("settings"))
        }
    }
}
