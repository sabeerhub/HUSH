<p align="center"><img src="docs/logo.png" width="160" alt="HUSH logo"></p>

# HUSH

**Before you present, calm your heartbeat.**

HUSH is a one-screen Android app for the minutes before a presentation.
Open it, tap play, and the front camera watches your breathing and heartbeat
with the Presage SmartSpectra SDK. If your heartbeat is fast, the app guides
one slow breathing rhythm. When your heartbeat is okay and breathing is calm,
the system tells you:

> **You can start your presentation.**

The user never decides readiness. The system does.

<!-- Real phone screenshot and demo video land here after the first phone
     test. No mockup is shown as if it were the real app. -->

## How it works

1. **Ready.** Tap the orange play button. Camera permission is requested
   only at this moment, never on launch.
2. **Checking heartbeat.** Stay still and breathe normally. The app collects
   a short personal baseline from live breathing and heartbeat samples.
3. **Calm down.** If breathing or heartbeat rises clearly above your own
   baseline, a small breathing circle lower on the full-screen self camera
   guides you: breathe in as it grows, breathe out as it shrinks.
4. **You can start your presentation.** Only when both signals settle back
   near baseline and stay there does the circle turn solid orange with a
   check. The camera stops by itself.

Status words stay plain: *Checking heartbeat, stay still. Heartbeat fast,
calm down. Heartbeat okay, start now.*

## Design

One screen only. Full-screen self camera like a live stream, breath
indicator smaller and lower so the face stays clear, no cartoon, no drawing.
Bottom bar: breathing left, Apple-style solid orange play button center with
Start, Stop or Again label, heartbeat right. Apple minimalist type, white,
black, gray, and orange only where it earns its place.

## Decision rule

The baseline is computed in the app from live samples; the SDK breathing
baseline metric is unavailable and is never requested.

- Baseline: median of at least 3 breathing and 3 heartbeat samples over at
  least 15 seconds.
- Fast: breathing at least 4/min above baseline or at least 22/min, or
  heartbeat at least 12/min above baseline or at least 110/min.
- Settled: breathing within 2/min of baseline and at most 19/min, heartbeat
  within 8/min of baseline, held for 8 seconds.
- Fallback: if one signal never arrives after 45 seconds, the app runs on
  the signal that works instead of blocking forever. It never invents the
  missing number.

The rule lives in `CalmEngine.kt` with unit tests, separate from Android and
SDK types.

## Stack

- Android, Kotlin, Jetpack Compose, one activity, one screen
- CameraX `PreviewView` full-screen self camera
- Presage SmartSpectra SDK 3.5.0, breathing and cardio metric bundles only
- No backend, no login, no database, no Firebase
- GitHub Actions builds an arm64 debug APK
- minSdk 28, compileSdk 36.1, AGP 8.10.1, Kotlin 2.2

## Setup

You need your own free Presage API key from the Presage developer portal.

1. Clone this repository.
2. Create `local.properties` in the project root. It is gitignored.

   ```properties
   PRESAGE_API_KEY=your_key_here
   ```

3. Build and install on a real Android phone:

   ```bash
   gradle :app:assembleDebug
   ```

   Or run the GitHub Actions workflow, which reads the key from the private
   `PRESAGE_API_KEY` repository secret and uploads the debug APK as an
   artifact.

4. Open HUSH, tap play, allow camera, sit in good light with face and
   upper chest visible.

With no key, the app still builds and shows a clear setup state. It never
starts the SDK with a blank key, and no key is committed to this repository.

## Privacy and data handling

- Camera starts only after you tap play and grant permission. The preview is
  always visible while the camera is on. Stop any time with the pause button.
- This app does not save video, photos, breathing values, or heartbeat
  values. Nothing is written to storage and there is no account or server of
  ours.
- Presage documents SmartSpectra processing as on-device, with no facial
  images or video stored or transmitted. The SDK still uses the internet to
  authenticate the API key.
- SDK telemetry is on by default in SmartSpectra. HUSH turns it off in
  code with `enableTelemetry = false`.
- No AI or LLM service is called.
- General wellness only. HUSH does not diagnose, treat, or detect
  anxiety, stress, or any medical condition. It only reports that breathing
  or heartbeat became fast or settled compared with your own baseline.

## Project structure

```text
app/src/main/java/com/sabeer/stagecalm/
  MainActivity.kt   One screen, SDK wiring, permission and error states
  CalmEngine.kt     Pure baseline and readiness decision logic
app/src/test/       CalmEngine unit tests
docs/               Architecture and privacy notes
.github/workflows/  CI build for the arm64 debug APK
```

## Roadmap

- Real phone proof: live breathing and heartbeat on a Redmi A5
- Demo video with live values and the ready moment
- Optional gentle haptic when the system says start
- Release build after phone proof and secret scan

## Licence

MIT, proposed. Final licence holder name to be confirmed by the owner before
the repository is made public. See `LICENSE`.
