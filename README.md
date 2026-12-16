# Showhow

Showhow is an open-source Android accessibility assistant that helps older and first-time smartphone users in India use their own phone. You ask for help by voice or text, and Showhow highlights what to tap in whatever app you are using and reads each step aloud. It never taps, types, scrolls, or submits on your behalf: it only shows the way, and the tapping is always yours.

## Quickstart (Android)

Prerequisites: JDK 17, the Android SDK (set `ANDROID_HOME`, or put `sdk.dir=/path/to/sdk` in `android/local.properties`), and `adb`. Android Studio is optional; the project also opens in it.

```bash
cd android
./gradlew assembleDebug      # build: app/build/outputs/apk/debug/app-debug.apk
./gradlew installDebug       # install on a connected phone (USB debugging on)
./gradlew testDebugUnitTest  # unit tests
```

### Turn it on

1. Open the app and complete the language & permission setup, or tap **Open Accessibility settings**.
2. Find the app in the list, open it, and switch on both **Use Showhow** and **Showhow shortcut**. The main screen then shows "Service is on".
3. *(Optional)* In Android **Accessibility → Accessibility button**, set **Size** to **Large** and turn off **Fade when not in use** for maximum visibility.

**Android 13+:** if the toggle is greyed out, go to **App info → ⋮ → Allow restricted settings**, then try again.

### Server & Model Switching

API keys live **only** on the server (never in the Android APK). The server starts cleanly with no keys (exposing key-free providers like `ollama`).

```bash
cd server
cp .env.example .env          # optional: add GEMINI_API_KEY, SARVAM_API_KEY, OPENROUTER_API_KEY
docker compose up --build     # binds to 127.0.0.1:8000, mounts ../planner read-only
```

To connect a USB-attached Android phone to your laptop's local server:

```bash
adb reverse tcp:8000 tcp:8000
```

- **Switch models:** In debug builds, open Showhow's **Settings** tab, expand **Debug**, set **Server URL** (default `http://127.0.0.1:8000`), tap **Refresh providers**, and pick **Auto (server default + fallback)** or any configured provider from `server/providers.toml`.
- **Inspect every send:** Open **What Showhow sends** from the main screen or floating bar drawer to see every `SERVER` / `ON_DEVICE` payload, provider, latency, and outcome.

### What's included

- **Read-only Accessibility Service** with floating accessibility shortcut button and a Volume Down ×3 hardware shortcut (volume still changes normally).
- **Floating voice bar (`ListenSheetActivity`):** auto-listens over the current app with live waveform animation, speech-to-text (Sarvam `saaras:v4` with Gemini / on-device Android fallback), and a text-input fallback drawer.
- **Hands-free Live Call Mode (`CallMicLoop`):** keeps listening during a guided session with barge-in support, on-device `repeat` / `stop` commands, and automatic mic pause in private or banking apps.
- **Spoken hints across 11 Indian languages:** Sarvam `bulbul:v3` TTS with offline Android TTS fallback (`en`, `hi`, `ta`, `te`, `kn`, `ml`, `bn`, `mr`, `gu`, `pa`, `or`).
- **Single non-touchable highlight overlay (`TYPE_ACCESSIBILITY_OVERLAY`):** a full-screen pass-through pulsing Teal/White/Slate ring and localized hint card.
- **On-device screen sanitizer & transparency UI:** masks personal identifiers, long text, and scrollable items in personal-content apps (`AppLists`), blocks UPI/banking/password-manager apps and sensitive document viewers completely, and lets users inspect exact payloads via **What Showhow sends**.
- **Runtime AI planning (`IntentRouter` → `PlannerSource`):** masks user text on-device, refuses secrets/credentials/payment requests locally with zero network calls, handles symptom diagnosis consent (`suggest`), and runs step-by-step visual planning with a swappable backend resilience chain and compile-time typed `net/Egress.kt` choke point.
- **FastAPI model switch (`/server`):** `/v1/intent`, `/v1/step`, `/v1/stt`, `/v1/tts`, `/v1/providers`, and `/health`.
- **Evaluation harness (`/evals`):** intent & step eval suites, no-server baselines, trajectory annotation tools, and sanitizer canary leak checks.
- **Debug-only telemetry:** in-memory switches in debug builds (`SHOWHOW_TREE`, `SHOWHOW_CLICK`, `SHOWHOW_SANITIZED`, `SHOWHOW_ENGINE`, and trajectory recording) reset to off on restart; release builds log nothing.

## Repo layout

| Folder | What it is |
|---|---|
| `android/` | Android app (Kotlin, Jetpack Compose, Gradle Kotlin DSL) |
| `server/` | FastAPI model switch (`/v1/intent`, `/v1/step`, `/v1/stt`, `/v1/tts`, `/v1/providers`, `/health`) configured via `providers.toml` |
| `evals/` | Python evaluation harness (`pytest` + `python -m showhow_evals`) |
| `planner/` | Single-source prompts & JSON schemas (`intent.*`, `step.*`) shared by `server/`, `android/`, and `evals/` |
| `docs/` | Architecture Decision Records (`decisions.md`) and sanitization examples (`sanitization-examples.md`) |

The product name lives in one place: `appName` in `android/app/build.gradle.kts`.

## Principles

Showhow never taps, types, scrolls, or submits for the user, and it stores nothing about the user or their screen on disk.

## Contributing & Security

- Contributions are welcome! See [CONTRIBUTING.md](CONTRIBUTING.md) for local setup, tests, and PR guidelines.
- To report a security or privacy issue, see [SECURITY.md](SECURITY.md).

## License

Apache-2.0. See [LICENSE](LICENSE).
