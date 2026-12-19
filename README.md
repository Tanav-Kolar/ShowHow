<div align="center">

# Showhow

**Read-only voice and visual guidance for Android.**  
Helps older and first-time smartphone users navigate any app in 11 Indian languages — without ever tapping, typing, or scrolling on their behalf.

[![CI](https://github.com/Tanav-Kolar/ShowHow/actions/workflows/ci.yml/badge.svg)](https://github.com/Tanav-Kolar/ShowHow/actions/workflows/ci.yml)
[![License: Apache-2.0](https://img.shields.io/badge/License-Apache--2.0-blue.svg)](LICENSE)
[![Android API 26+](https://img.shields.io/badge/Android-API%2026%2B-3DDC84.svg)](android/app/build.gradle.kts)
[![Python 3.12+](https://img.shields.io/badge/Python-3.12%2B-3776AB.svg)](server/requirements.txt)
[![Languages: 11](https://img.shields.io/badge/Languages-11%20Indian%20%2B%20EN-teal.svg)](#supported-languages)

[Live Docs &amp; Interactive Demo](https://tanav-kolar.github.io/ShowHow/) · [Architecture Decisions](docs/decisions.md) · [Sanitization Examples](docs/sanitization-examples.md) · [Contributing](CONTRIBUTING.md)

</div>

---

## How It Looks &amp; Works

<p align="center">
  <img src="docs/assets/showhow-demo.gif" alt="Showhow running on Android: floating voice bar, text input, and pulsing TYPE_ACCESSIBILITY_OVERLAY highlight ring" width="280" />
</p>

1. **Ask in your own words:** Tap the floating accessibility button or press **Volume Down ×3** to open the voice bar (`ListenSheetActivity`), or use hands-free **Live Call Mode** (`CallMicLoop`).
2. **Sanitize on-device:** `core-sanitizer` strips `isPassword` fields, masks phone numbers, emails, IDs, and personal messages, and blocks banking/UPI/password-manager apps completely.
3. **Highlight &amp; speak one step:** Showhow draws a single pass-through `TYPE_ACCESSIBILITY_OVERLAY` ring over the target button and speaks the instruction aloud. **The user performs every tap themselves.**

---

## Core Safety &amp; Privacy Guarantees

- **Strictly read-only:** Never calls `performAction`, `dispatchGesture`, or automated input injection.
- **Zero `SYSTEM_ALERT_WINDOW`:** Uses Android's `TYPE_ACCESSIBILITY_OVERLAY` scoped to the Accessibility Service.
- **Zero disk persistence of user data:** `allowBackup="false"`, no saved screen trees, audio, or transcripts; release builds strip debug logging and enforce `cleartextTrafficPermitted="false"`.
- **Single network choke point:** All Android network calls are isolated in [`android/core-network/src/main/java/app/showhow/net/Egress.kt`](android/core-network/src/main/java/app/showhow/net/Egress.kt).
- **Local refusal for sensitive actions:** Requests involving OTPs, PINs, passwords, or money transfers are refused on-device before any network call.
- **In-app payload transparency:** Users can inspect every sanitized payload via **What Showhow sends** (`SendsActivity`).

---

## Architecture

Showhow splits the Android codebase into five Gradle modules plus a FastAPI model switch, shared `/planner` contracts, and an evaluation harness:

| Component | Purpose |
|---|---|
| [`android/core-contract`](android/core-contract) | Pure-Kotlin types (`ScreenSnapshot`, `StepDecision`, `Hint`) aligned with [`planner/`](planner) |
| [`android/core-sanitizer`](android/core-sanitizer) | On-device PII masking, blocked app/viewer detection, and canary leak auditing |
| [`android/core-network`](android/core-network) | Sole Android network boundary (`Egress.kt`) with typed destinations |
| [`android/core-guidance`](android/core-guidance) | Pure-Kotlin `IntentRouter`, `PlannerSource`, `StepEngine`, fallback chain, and app quirks |
| [`android/app`](android/app) | Jetpack Compose UI, `ShowhowService` overlay, voice bar, TTS/STT, and debug-only diagnostics |
| [`server/`](server) | FastAPI model switch (`/v1/intent`, `/v1/step`, `/v1/stt`, `/v1/tts`, `/v1/providers`, `/health`) |
| [`evals/`](evals) | Python evaluation harness, no-server baselines, trajectory annotation, and canary checks |
| [`planner/`](planner) | Single-source prompts &amp; JSON schemas shared across `android/`, `server/`, and `evals/` |

---

## Quickstart

### 1. Android App

**Prerequisites:** JDK 17, Android SDK (`ANDROID_HOME` or `sdk.dir=...` in `android/local.properties`), and `adb`.

```bash
cd android
./gradlew assembleDebug        # builds app/build/outputs/apk/debug/app-debug.apk
./gradlew installDebug         # installs on a USB-connected device
./gradlew testDebugUnitTest :core-contract:test :core-sanitizer:test :core-guidance:test
```

**Enable on device:**
1. Open Showhow and complete the language &amp; microphone setup (or tap **Open Accessibility settings**).
2. Enable both **Use Showhow** and **Showhow shortcut**.
3. *(Android 13+)* If the toggle is greyed out, open **App info → ⋮ → Allow restricted settings** and retry.

### 2. Model Switch Server

API keys stay **only** on the server (never inside the Android APK). The server also runs cleanly without cloud keys using local providers like `ollama`.

```bash
cd server
cp .env.example .env           # optional: GEMINI_API_KEY, SARVAM_API_KEY, OPENROUTER_API_KEY
docker compose up --build      # binds 127.0.0.1:8000, mounts ../planner read-only
```

Connect a USB-attached Android phone to your local server:

```bash
adb reverse tcp:8000 tcp:8000
```

In debug builds, open **Settings → Debug** inside Showhow to change the **Server URL**, refresh providers, or switch between entries in [`server/providers.toml`](server/providers.toml).

### 3. Evals &amp; Server Tests

```bash
# Server unit tests
cd server && PYTHONPATH=. pytest -v

# Eval harness tests + public baseline run
cd evals && PYTHONPATH=. pytest -v
python -m showhow_evals run --baselines --fixtures public --suite all --out-dir /tmp/showhow-eval
```

---

## Supported Languages

- **Android app UI** (`android/app/src/main/res/values*/strings.xml`) ships translated across **11 Indian languages** below.
- **Dynamic hints, STT, and TTS** are **not** bundled in the APK — they are strictly **server-driven** from the `languages` lists declared per LLM, STT, and TTS provider in [`server/providers.toml`](server/providers.toml) and advertised by `GET /v1/providers` (with on-device Android STT/TTS fallback when the server doesn't declare voice support for a language).

`en` English · `hi` हिन्दी · `ta` தமிழ் · `te` తెలుగు · `kn` ಕನ್ನಡ · `ml` മലയാളം · `bn` বাংলা · `mr` मराठी · `gu` ગુજરાતી · `pa` ਪੰਜਾਬੀ · `or` ଓଡ଼ିଆ

---

## Contributing, Security &amp; License

- **Contributing:** See [CONTRIBUTING.md](CONTRIBUTING.md) for local setup, Conventional Commits, branch rules, and CI checks.
- **Security:** See [SECURITY.md](SECURITY.md) for responsible disclosure.
- **License:** [Apache-2.0](LICENSE).
