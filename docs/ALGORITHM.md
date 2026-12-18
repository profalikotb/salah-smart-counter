# Motion-detection algorithm — v1.0

One engine, three line-for-line implementations (JS reference, Swift, Kotlin), verified against the same golden traces.

## 1. What the pocket actually sees

The phone measures **gravity direction in its own frame**. Each posture is measured as the angle between the current gravity vector and a **standing anchor** that is captured automatically during the first still Qiyam. Because only the angle is used, pocket orientation doesn't matter (screen in or out, upside-down). The phone just has to stay put in the pocket.

| Posture | Snug trouser pocket (follows the thigh) | Shirt pocket (follows the torso) |
|---|---|---|
| Qiyam / I‘tidal | 0° (reference) | 0° (reference) |
| Ruku‘ | **≈ 0–10°**: the legs stay straight, so it **can't be separated** | ≈ 85–95° |
| Sujood | ≈ 15–35° (thigh tilts forward and the hips rise) | ≈ 110–140° (head-down torso) |
| Jalsah / Tashahhud | ≈ 80–95° (thigh horizontal) | ≈ 0–15°, **looks the same as standing** |

So each pocket has a posture it **can't see**. A thigh pocket can't see Ruku‘, and a shirt pocket can't see sitting. The engine treats this as a design constraint and doesn't hide it:

* **Thigh:** a rak‘ah is counted from **Sujood → Jalsah → Sujood**. A Qiyam of at least 2 s opens the rak‘ah gate.
* **Shirt:** a rak‘ah is counted from **Ruku‘ … Sujood → (upright) → Sujood**. Ruku‘ opens the gate, and the upright jalsah is inferred.

## 2. Pipeline

```
Core Motion / SensorManager (50 Hz)
   gravity (fused) ─┐                 linear accel |a| (g) ─┐
                    ▼                                       ▼
          gravity EMA (τ 0.20 s)                 motion-energy EMA (τ 0.20 s)
                    │                                       │
                    │                       stillness gate (enter <0.05 g, exit >0.08 g) × tolerance
                    ▼                                       │
   classifier: personal centroids (nearest, with STAND aliases)  or  profile angle bands
                    ▼
   dwell-confirmed posture SEGMENTS (Stand 1.0 s, Sujood 0.6 s, Sit 0.5 s; merge gaps < 0.5 s)
                    ▼
   1-segment look-ahead RESOLVER (floor-entry gate + structural inference)
                    ▼
   counting FSM  →  rak‘ah, sujood, sahw, tilawah, warnings, reliability
```

### Key safeguards (each was added after a specific failure in the harness)

| Safeguard | Failure it prevents |
|---|---|
| Contiguous angle bands (no dead zones) | A sujood at 14.7° fell into a 12–15° gap and was lost |
| **STAND aliases** for calibrated postures that can't be separated from standing | A thigh-pocket Ruku‘ (≈10°) was taken as the nearest posture, a 15° Sujood |
| **Floor-entry gate**: going from on-feet to a floor posture needs a movement peak above 0.18 g (kneeling) | Ruku‘ or sway read as Sujood. Kneeling is a big movement; Ruku‘ isn't |
| Inference only for segments that start with a real movement (above 0.10 g) | Label flicker inside a long Tashahhud was taken as extra sujood |
| Short "standing-like" segment between Sit and Sit is inferred as Sujood | First Sujood as-sahw in a pocket where sujood looks like standing |
| **Early re-anchor**: before the first sujood, any still posture lasting ≥ 8 s becomes the new standing reference | Anchor captured while the phone was still in the hand (or it settled in the pocket): every Qiyam read as Sujood — real Isha 18/12/2026 gave 1 rak'ah, 25 sujood |

## 3. Counting state machine

```mermaid
stateDiagram-v2
    [*] --> Anchoring : Start (2 s grace)
    Anchoring --> Qiyam : 1.5 s still → standing anchor
    Qiyam --> Qiyam : Ruku‘ / I‘tidal (thigh: same class)
    Qiyam --> Sujood1 : kneel (peak > 0.18 g) + dwell 0.6 s
    Sujood1 --> Jalsah : sit dwell 0.5 s
    Sujood1 --> Qiyam : stand ≥ 2 s → TILAWAH (single sujood)
    Jalsah --> Sujood2 : dwell 0.6 s
    Sujood2 --> RakahCounted : gate open (Qiyam ≥ 2 s, or Ruku‘ for shirt)
    Sujood2 --> SahwCounted : gate closed (no standing since last rak‘ah)
    RakahCounted --> Qiyam : rise
    RakahCounted --> Tashahhud : remain seated
    Tashahhud --> Qiyam : rise (3rd/4th rak‘ah)
    Tashahhud --> Sujood1 : sujood as-sahw
    SahwCounted --> Tashahhud
    Tashahhud --> [*] : Stop
```

* **Rak‘ah**: a completed sujood pair while the gate is open. The gate closes when a rak‘ah is counted.
* **Sujood as-sahw**: a pair completed with **no Qiyam since the last rak‘ah**. The sujood are counted, but no rak‘ah is added.
* **Sujood at-tilawah**: a single sujood followed by Qiyam of at least 2 s. It is counted and flagged, and it never pairs with a later sujood.
* Counts are confirmed **only after the next posture is confirmed**, about 1–2 s late. The live screen never shows a sujood that hasn't been confirmed.

## 4. Confidence and reliability

* Per-sample confidence uses the centroid margin `(d2−d1)/(d2+d1)·2`, or the distance into the band (0.55 at a band edge, 1.0 at 6° or more inside). It is scaled by profile: shirt 0.9, loose 0.75.
* A sujood that is only inferred from the sequence counts at ×0.6 confidence.
* Session reliability is the mean sujood confidence × 0.85 for each distinct warning code. If iOS suspended the app (side button pressed), it is ×0.5.

## 5. Tunable parameters (`EngineConfig`)

All of these are in one struct per platform, with the same names everywhere. Defaults are in `engine.js` `DEFAULTS`. The ones most likely to need real-world tuning are:

| Parameter | Default | Raise it if… | Lower it if… |
|---|---|---|---|
| `floorEntryPeak` | 0.18 g | Ruku‘ is still being taken as sujood | real sujood are rejected (very gentle kneeling) |
| `stillEnter` / `stillExit` (× `motionTolerance` in Settings) | 0.05 / 0.08 g | postures are missed because of body sway | transitions blend together |
| `minDwell.SUJOOD` / `SIT` | 0.6 / 0.5 s | short twitches count as postures | fast prayers miss a short jalsah |
| `minStandForRakah` | 2.0 s | — | someone stands up very briefly before sujood as-sahw |
| thigh band `SUJOOD` lower edge | 11° | standing sway reads as sujood | your sujood thigh angle is shallow (calibrate instead) |

## 6. Tuning workflow (real pockets)

1. Turn on **Settings ▸ Record sensor traces** in either app.
2. Pray normally. Each prayer saves a CSV in the same format as `shared/fixtures`.
3. Open the CSV in **web-prototype ▸ Replay**. You get counts, a segment timeline and the raw JSON.
4. Add it to `shared/fixtures/fixtures.json` with the true counts. All three test suites will then guard it permanently.
