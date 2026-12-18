# Salah Smart Counter — عداد الركعات والسجدات الذكي

Counts rak‘ahs and sujood from the phone's motion sensors while the phone stays in your pocket.
Native iOS (SwiftUI + Core Motion) and Android (Compose + foreground service) apps share one motion engine. A web Sensor Lab is included for recording real data and replaying it.

> The app only helps you count. It never judges whether a prayer is valid. Data stays on the device: no account, no network, no ads.

---

## 1. Feasibility: what is actually possible

| Requirement | iPhone | Android |
|---|---|---|
| Phone in pocket, no touching | ✅ | ✅ |
| Screen off during prayer | ✅ **Pocket Mode**: the proximity sensor blanks the screen and blocks touches while the app stays in the foreground (like during a call). The idle timer is disabled, so it never auto-locks. | ✅ |
| Phone **locked** with the side button | ❌ iOS suspends the app and Core Motion stops. No App-Store-legitimate background mode allows continuous motion processing. Audio/location tricks are rejected in review and were deliberately **not** used. The app detects the suspension and marks the count *interrupted*. | ✅ Foreground service (`foregroundServiceType="health"`) + partial wake lock + persistent notification |
| Brand battery killers | — | ⚠️ Xiaomi/Huawei/Oppo may kill it. Settings links to the app's battery page ("No restrictions"). |
| Ruku‘ detection | Trouser pocket: **not separable** (the thigh stays vertical). Shirt pocket: yes. | same |
| Rak‘ah counting | Reliable from **Sujood → Jalsah → Sujood** in a snug trouser pocket | same |

**Recommended set-up:** a snug front trouser pocket, a one-time personal calibration, and on iPhone: start, pocket the phone, and don't press the side button.
**Loose jalabiya/thobe pockets:** the phone swings rather than following the body. Expect degraded accuracy. A watch companion (roadmap) is the right tool there.

## 2. Repository layout

```
web-prototype/engine.js      ← reference motion engine (source of truth)
web-prototype/index.html     ← Sensor Lab PWA: live counter, calibration, CSV recorder, replay + timeline
ios/                         ← SwiftUI app (XcodeGen project.yml), Engine/SalahEngine.swift + XCTest
android/                     ← Compose app, engine/SalahEngine.kt + JUnit
shared/fixtures/             ← golden traces + expected counts, replayed by ALL THREE test suites
tools/synth.cjs              ← synthetic body-model trace generator (regression only)
tools/run_tests.cjs          ← accuracy harness (scenarios × seeds × calibrated/uncalibrated)
tools/gen_strings.py         ← one source of truth for AR/EN strings → iOS .strings + Android strings.xml
docs/ALGORITHM.md            ← posture geometry, pipeline, state diagram, tunables, tuning workflow
docs/accuracy_table.md       ← latest harness output
```

## 3. Build and install

### iOS (Xcode 15+, iOS 16+, iPhone only)
```bash
brew install xcodegen
cd ios && xcodegen              # generates SalahCounter.xcodeproj
open SalahCounter.xcodeproj     # set your Team in Signing & Capabilities, run on a real iPhone
```
Tests: ⌘U (the fixtures folder is bundled into the test target automatically).

### Android (Android Studio Ladybug+, minSdk 26, target 35)
Open `android/` in Android Studio. It downloads Gradle 8.9+ / AGP 8.7 on the first sync. (If asked, let it create the Gradle wrapper, or run `gradle wrapper` once.)
```bash
./gradlew installDebug        # device connected
./gradlew testDebugUnitTest   # engine fixture tests
```

### Web Sensor Lab
Static files. Deploy `web-prototype/` to Vercel or any HTTPS host. Motion sensors need HTTPS, and iOS asks for permission on Start.
It works only while the page is open and the screen is on. It is for testing and recording data, not the product.

### Regression harness
```bash
node tools/run_tests.cjs --seeds 100            # accuracy table
node tools/run_tests.cjs --seeds 100 --fixtures # regenerate golden fixtures after an intentional engine change
python3 tools/gen_strings.py                    # after editing UI strings
```

## 4. Permissions

| Platform | Permission | Why |
|---|---|---|
| iOS | *(none prompted)* | Raw device-motion needs no permission. `NSMotionUsageDescription` is included for review clarity. |
| iOS | Proximity monitoring / idle-timer | Public UIKit APIs, no prompt |
| Android | `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_HEALTH` | Keep counting with the screen locked (Android 14+ typed FGS) |
| Android | `HIGH_SAMPLING_RATE_SENSORS` (normal, install-time) | Meets the runtime prerequisite of the `health` FGS type, so **no runtime prompt** is needed |
| Android | `WAKE_LOCK` | CPU stays awake while the screen is off |
| Android | `POST_NOTIFICATIONS` (13+, optional) | Shows the ongoing count notification. Counting works even if it is denied. |
| Android | `VIBRATE` | Calibration cues and the optional rak‘ah haptic (off by default) |

## 5. Accuracy: what has and has not been proven

**Proven here (synthetic):** 2,200 simulated prayers covering 11 scenarios. These include fast prayer, walking and fidgeting before or during prayer, sujood as-sahw, sujood at-tilawah, a weak 7° sujood tilt, and a shirt pocket. Results: **99.8 % exact rak‘ah**, **99.6 % exact sujood/sahw/tilawah**. Full table: `docs/accuracy_table.md`.
The Kotlin port was compiled and replayed against the golden fixtures with identical results. The Swift port uses the same logic and runs the same fixtures under XCTest (⌘U).

**Not yet proven:** accuracy in **your** real pocket. The synthetic model encodes the geometry assumptions in `docs/ALGORITHM.md §1`. Real fabric, phone weight and personal style will move the numbers.
**Acceptance gate, before any polishing:**
1. Install the app, calibrate (right pocket), and turn on *Record sensor traces*.
2. Pray 20 prayers (all five, at normal and quick pace) and correct any miscounts in the summary.
3. Replay the traces in the Sensor Lab, add them to `shared/fixtures`, and tune `EngineConfig` (ALGORITHM §5).
4. Target ≥ 98 % exact rak‘ah on real traces before feature work continues.

## 6. Known limitations

* iPhone: pressing the side button stops counting (an iOS rule). The summary is flagged *interrupted* and reliability is halved.
* Trouser pocket: Ruku‘ is not detected and is shown as Qiyam. This doesn't affect rak‘ah counting.
* Shirt pocket: the phone can slip out during sujood, and sitting reads as standing (handled by inference).
* Very quick jalsah (< 0.5 s still) can be missed. The pair is still counted, with a `noJalsah` warning.
* A long pause in sujood (> 90 s) is flagged.
* The prayer has to start from standing: the anchor is taken from the first 1.5 s of stillness after Start.

## 7. Roadmap

1. **Real-pocket validation** (above). Everything else depends on it.
2. watchOS companion: `HKWorkoutSession` (activity *mind & body*) keeps the watch app running wrist-down. The same engine runs on wrist pitch.
3. Wear OS companion on the same foreground-service pattern.
4. Optional per-user threshold auto-tuning from corrected history: corrections become labelled training data.
