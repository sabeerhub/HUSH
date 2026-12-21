# HUSH architecture

One activity, one screen, one decision engine.

```text
PreviewView (full-screen self camera)
        |
SmartSpectraSdk.shared
  config: API key from BuildConfig, image output off, telemetry off,
          front camera, breathingMetrics + cardioMetrics only
        |
  metrics LiveData ---- validationStatus ---- error ---- processingStatus
        |
MainActivity state (Ready, Checking, CalmDown, ReadyToPresent,
                    PermissionDenied, MissingKey, WaitingSignal, SdkError)
        |
CalmEngine (pure Kotlin, unit tested)
  baseline median -> fast check -> settled hold -> ready decision
```

## Rules that protect the demo

- Only `breathingMetrics` and `cardioMetrics` are requested. The five
  unavailable metrics in the Presage metrics docs
  (`BREATHING_AMPLITUDE`, `APNEA`, `RESPIRATORY_LINE_LENGTH`, `BASELINE`,
  `INHALE_EXHALE_RATIO`) are never requested; requesting one makes
  `start()` fail.
- Metric payloads may contain no new rate sample. The last valid value
  stays on screen; retained values clear when a session starts or stops.
- Validation codes map to one plain next action each: show face, center
  face, add light, reduce light, show upper chest, hold phone still.
  Unknown codes fall back to the SDK hint text.
- If no sample arrives in 60 seconds, the screen says what to fix instead
  of leaving dashes forever.
- If one signal never arrives, `CalmEngine` falls back to the working
  signal after 45 seconds and never invents the missing number.
- Ready requires settled signals held for 8 seconds, so one lucky sample
  cannot tell a presenter to start.
- On ready, the camera stops by itself and the ready message stays.

## Failure lanes

| Blocker | Alternative in code or docs |
| --- | --- |
| SDK API mismatch | Only documented quickstart surface is used; validation codes matched by name with hint fallback |
| No local Android toolchain | GitHub Actions builds the APK; local files are structure and syntax checked only |
| Missing API key | App builds, shows setup state, never starts SDK with a blank key |
| Weak phone camera | Single-signal fallback, waiting-signal guidance, arm64-only APK |
| Low light or no face | Validation hints with one next action each |
| False ready | Personal baseline, relative thresholds, 8 second settled hold |
| Privacy claim risk | Telemetry disabled in code, no storage, wording limited to what the app itself does |
