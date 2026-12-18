import SwiftUI

@main
struct SalahCounterApp: App {
    @StateObject private var session = PrayerSession()
    @StateObject private var history = HistoryStore()
    @StateObject private var calibrations = CalibrationStore()
    @Environment(\.scenePhase) private var scenePhase

    var body: some Scene {
        WindowGroup {
            RootView()
                .environmentObject(session)
                .environmentObject(history)
                .environmentObject(calibrations)
                .tint(Theme.green)
        }
        .onChange(of: scenePhase) { session.scenePhaseChanged($0) }
    }
}

struct RootView: View {
    @EnvironmentObject var session: PrayerSession
    @EnvironmentObject var history: HistoryStore
    @EnvironmentObject var calibrations: CalibrationStore

    var body: some View {
        TabView {
            PrayView().tabItem { Label(L("tab_pray"), systemImage: "moon.stars.fill") }
            CalibrationView().tabItem { Label(L("calibrate"), systemImage: "scope") }
            HistoryView().tabItem { Label(L("history"), systemImage: "clock.arrow.circlepath") }
            SettingsView().tabItem { Label(L("settings"), systemImage: "gearshape") }
        }
        .fullScreenCover(isPresented: Binding(get: { session.isRunning }, set: { _ in })) {
            LiveCounterView().environmentObject(session).environmentObject(calibrations)
        }
        .sheet(item: $session.draft) { ResultView(record: $0).environmentObject(session).environmentObject(history) }
    }
}
