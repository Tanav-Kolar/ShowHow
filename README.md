<div align="center">

<img src="docs/assets/showhow-banner.png" alt="Showhow" width="540" />

**Read-only voice and visual guidance for Android.**

[![CI](https://img.shields.io/github/actions/workflow/status/Tanav-Kolar/ShowHow/ci.yml?branch=main&label=CI&style=flat)](https://github.com/Tanav-Kolar/ShowHow/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/Tanav-Kolar/ShowHow?include_prereleases&label=release&style=flat)](https://github.com/Tanav-Kolar/ShowHow/releases)
[![Docs & Demo](https://img.shields.io/badge/docs-GitHub%20Pages-0D9488?style=flat)](https://tanav-kolar.github.io/ShowHow/)
[![License: Apache-2.0](https://img.shields.io/badge/license-Apache--2.0-3730A3?style=flat)](LICENSE)
[![Android API 26+](https://img.shields.io/badge/android-API%2026%2B-3DDC84?style=flat)](android/app/build.gradle.kts)
[![Python 3.12+](https://img.shields.io/badge/python-3.12%2B-3776AB?style=flat)](server/requirements.txt)

**[Live Website (GitHub Pages)](https://tanav-kolar.github.io/ShowHow/)** · **[Latest Preview APK](https://github.com/Tanav-Kolar/ShowHow/releases)** · **[Architecture Decisions](docs/decisions.md)** · **[Sanitization Examples](docs/sanitization-examples.md)**

</div>

---

## Visual Demo

<p align="center">
  <img src="docs/assets/showhow-demo.gif" alt="Showhow running on Android: floating voice bar, text input, and pulsing TYPE_ACCESSIBILITY_OVERLAY highlight ring" width="280" />
</p>

<p align="center">
  <em>Ask in your own words → sanitized on-device → one pass-through highlight ring + spoken hint. Every tap stays yours.</em>
</p>

---

## Table of Contents

- [About &amp; Key Features](#about--key-features)
  - [Architecture](#architecture)
  - [Safety &amp; Privacy Guarantees](#safety--privacy-guarantees)
  - [Supported Languages](#supported-languages)
- [Getting Started](#getting-started)
  - [Prerequisites](#prerequisites)
  - [1. Start the Server (One Command)](#1-start-the-server-one-command)
  - [2. Install the Android App](#2-install-the-android-app)
  - [3. Connect Phone to Server](#3-connect-phone-to-server)
- [Usage Examples](#usage-examples)
- [Roadmap &amp; Known Issues](#roadmap--known-issues)
- [Contributing](#contributing)
- [License](#license)

---

## About &amp; Key Features

**Showhow** is a read-only Android accessibility assistant designed for older and first-time smartphone users. It highlights the next button to tap using a pass-through `TYPE_ACCESSIBILITY_OVERLAY` ring and reads the instruction aloud — **without ever tapping, typing, or scrolling on the user's behalf**.

Showhow follows an **n8n-style self-hosted model**: the Android app and FastAPI model switch are free and Apache-2.0 licensed, and you bring your own server and API keys (or run locally with Ollama).

- **Strictly read-only guidance:** Points and speaks one step at a time; the user keeps full control of every tap.
- **On-device sanitization first:** Strips password fields, masks phone numbers/emails/UPI IDs/URLs/personal list items, and blocks banking, UPI, and password-manager apps completely before anything leaves the phone.
- **Language-agnostic pipeline:** Hints, STT, and TTS are driven by whatever BCP-47 languages your attached providers declare in [`server/providers.toml`](server/providers.toml) (with 11 Indian languages pre-translated for the bundled Android UI strings).
- **Single-source contracts:** Prompts and JSON schemas in [`planner/`](planner) are shared across `android/`, `server/`, and `evals/`.
- **In-app transparency:** Users can inspect every sanitized outbound payload in **What Showhow sends** (`SendsActivity`).
- **Full interactive overview:** See the project landing page and sanitization walkthrough on **[GitHub Pages](https://tanav-kolar.github.io/ShowHow/)**.

### Architecture

```mermaid
flowchart LR
  subgraph Phone["Android App (on-device)"]
    UI["Compose UI & Voice Bar<br/>(app)"]:::android
    SVC["ShowhowService<br/>(read-only overlay)"]:::android
    SAN["core-sanitizer<br/>(PII masking & blocklists)"]:::safety
    GUID["core-guidance<br/>(IntentRouter & StepEngine)"]:::android
    NET["core-network<br/>(Egress.kt choke point)"]:::safety
    UI --> GUID
    SVC --> SAN --> GUID --> NET
  end

  subgraph Server["Self-Hosted Model Switch (server/)"]
    API["FastAPI<br/>/v1/intent · /v1/step<br/>/v1/stt · /v1/tts · /v1/providers"]:::server
    CFG["providers.toml<br/>(mounted :ro)"]:::config
    PLAN["/planner<br/>(prompts & JSON schemas)"]:::config
    CFG --> API
    PLAN --> API
  end

  subgraph Providers["Your Configured Providers"]
    LLM["LLM<br/>(Sarvam / Gemini / OpenRouter / Ollama)"]:::provider
    VOICE["STT & TTS<br/>(Sarvam / Gemini / Android fallback)"]:::provider
  end

  NET -- "Sanitized JSON only<br/>(HTTPS in release)" --> API
  API --> LLM
  API --> VOICE

  classDef android fill:#EEF2FF,stroke:#3730A3,stroke-width:1.5px,color:#1E1B4B
  classDef safety fill:#FEE2E2,stroke:#DC2626,stroke-width:1.5px,color:#7F1D1D
  classDef server fill:#CCFBF1,stroke:#0D9488,stroke-width:1.5px,color:#115E59
  classDef config fill:#F1F5F9,stroke:#475569,stroke-width:1.2px,color:#0F172A
  classDef provider fill:#FEF3C7,stroke:#D97706,stroke-width:1.5px,color:#78350F

  style Phone fill:#FAF9F6,stroke:#3730A3,stroke-width:1.5px,color:#1E1B4B
  style Server fill:#F0FDFA,stroke:#0D9488,stroke-width:1.5px,color:#115E59
  style Providers fill:#FFFBEB,stroke:#D97706,stroke-width:1.5px,color:#78350F
```

| Directory | Responsibility |
|---|---|
| [`android/core-contract`](android/core-contract) | Pure-Kotlin types (`ScreenSnapshot`, `StepDecision`, `Hint`, `AppLang`) aligned with [`planner/`](planner) |
| [`android/core-sanitizer`](android/core-sanitizer) | On-device PII masking, blocked app/screen rules, and canary leak auditing |
| [`android/core-network`](android/core-network) | Sole Android network boundary (`Egress.kt`), enforced by CI |
| [`android/core-guidance`](android/core-guidance) | Pure-Kotlin `IntentRouter`, `PlannerSource`, `StepEngine`, fallback chain, and app quirks |
| [`android/app`](android/app) | Jetpack Compose UI, `ShowhowService` overlay, voice bar, TTS/STT, and debug diagnostics |
| [`server/`](server) | FastAPI model switch with live-reloaded `providers.toml` and zero-disk logging of user content |
| [`planner/`](planner) | Shared system prompts and JSON schemas |
| [`evals/`](evals) | Python evaluation harness, no-server baselines, trajectory annotation, and canary checks |

### Safety &amp; Privacy Guarantees

- **Zero automated input:** CI fails if `performAction`, `dispatchGesture`, or `SYSTEM_ALERT_WINDOW` appear anywhere in `android/app/src/main` or `core-*` modules.
- **Single network choke point:** CI forbids network APIs (`HttpURLConnection`, `URL`, `Socket`, `openConnection`) outside [`android/core-network/src/main/java/app/showhow/net/`](android/core-network/src/main/java/app/showhow/net/Egress.kt).
- **Zero disk persistence of user data:** `android:allowBackup="false"`; only non-sensitive preferences (language, voice toggles, optional server URL) are stored in `SharedPreferences`. API keys live exclusively on `server/`.
- **Release hardening:** Release builds strip debug logging and enforce `cleartextTrafficPermitted="false"` (HTTPS-only).
- **Documented decisions:** Every major security, privacy, and UX decision is tracked in [`docs/decisions.md`](docs/decisions.md).

### Supported Languages

Showhow's guidance pipeline is **language-agnostic**: live hints, STT, and TTS accept any BCP-47 language code declared by your providers in [`server/providers.toml`](server/providers.toml) (with on-device Android STT/TTS fallback when a server doesn't advertise voice support).

The **static Android app UI** (`android/app/src/main/res/values*/strings.xml`) currently ships pre-translated in these 11 Indian languages (falling back to English for others):

`en` English · `hi` हिन्दी · `ta` தமிழ் · `te` తెలుగు · `kn` ಕನ್ನಡ · `ml` മലയാളം · `bn` বাংলা · `mr` मराठी · `gu` ગુજરાતી · `pa` ਪੰਜਾਬੀ · `or` ଓଡ଼ିଆ

---

## Getting Started

### Prerequisites

- **To run the server:** Docker &amp; Docker Compose *(API keys optional — runs key-free with local [Ollama](https://ollama.com)).*
- **To install the preview APK:** An Android phone on **Android 8.0+ (API 26+)** and `adb` (for USB/wireless `adb reverse` when testing locally).
- **Only if building Android from source:** JDK 17 and Android SDK (`compileSdk = 37`, AGP `9.5.3`).

### 1. Start the Server (One Command)

```bash
git clone https://github.com/Tanav-Kolar/ShowHow.git && cd ShowHow/server && docker compose up -d
```

To enable cloud providers (Sarvam, Gemini, or OpenRouter), copy `.env.example` to `.env`, add your keys, and restart:

```bash
cp .env.example .env
docker compose up -d
```

`server/providers.toml` is bind-mounted read-only — edit it anytime to change models or declared `languages` and changes apply on the next request with **no container rebuild**.

### 2. Install the Android App

**Option A — Prebuilt Preview APK (recommended):**  
Download the latest `showhow-*-preview.apk` from **[GitHub Releases](https://github.com/Tanav-Kolar/ShowHow/releases)** and install it on your phone (or run `adb install -r showhow-*-preview.apk`).

**Option B — Build from source:**

```bash
cd android
./gradlew assembleDebug        # outputs app/build/outputs/apk/debug/app-debug.apk
./gradlew installDebug         # installs on a connected device
```

To bake in a custom default HTTPS server URL at build time:

```bash
./gradlew assembleDebug -Pshowhow.serverBaseUrl=https://your-server.example
```

### 3. Connect Phone to Server

1. If running the server on your laptop, forward port `8000`:
   ```bash
   adb reverse tcp:8000 tcp:8000
   ```
2. Open **Showhow** and complete setup (enable both **Use Showhow** and **Showhow shortcut** in Accessibility settings).
   - *(Android 13+)* If the toggle is greyed out, open **App info → ⋮ → Allow restricted settings** and retry.
3. Open **Settings → Server connection**, enter your server URL (`http://127.0.0.1:8000` in debug builds, or your `https://` endpoint in release builds), and tap **Save & check**.

---

## Usage Examples

### Check server health &amp; advertised language capabilities

```bash
curl http://127.0.0.1:8000/health
curl http://127.0.0.1:8000/v1/providers
```

Interactive OpenAPI docs are available at `http://127.0.0.1:8000/docs`.

### Classify a masked user request (`/v1/intent`)

```bash
curl -X POST http://127.0.0.1:8000/v1/intent \
  -H "Content-Type: application/json" \
  -d '{"masked_text": "Turn on Wi-Fi please", "lang": "en-IN"}'
```

### Run all test suites locally

```bash
# Android build & unit tests
cd android && ./gradlew assembleDebug testDebugUnitTest :core-contract:test :core-sanitizer:test :core-guidance:test

# Server unit tests
cd server && PYTHONPATH=. pytest -v

# Eval harness tests + public baseline run
cd evals && PYTHONPATH=. pytest -v
python3 -m showhow_evals run --baselines --fixtures public --suite all --out-dir /tmp/showhow-eval
```

---

## Roadmap &amp; Known Issues

### Known Issues / Current Limitations

- **BYO-server preview:** Showhow does not host a public cloud backend yet; you run `server/` locally or on your own HTTPS host.
- **Rule-based sanitizer boundary ([DEC-010](docs/decisions.md)):** Deterministic masking cannot reliably catch person names displayed outside `PERSONAL_CONTENT_PACKAGES`. Synthetic sanitizer results are tracked in [`evals/reports/sanitizer-summary.md`](evals/reports/sanitizer-summary.md) (`15` screens, `0` expectation failures, `0` canary leaks, `2` documented gaps).
- **Synthetic intent evals:** The 30 intent cases in [`evals/intent/cases.jsonl`](evals/intent/cases.jsonl) are synthetic; real-user testing with older adults is ongoing.
- **Android 13+ sideloading:** Sideloaded APKs require **App info → ⋮ → Allow restricted settings** before enabling the Accessibility Service.

### Roadmap

- [ ] On-device local LLM onboarding once mobile weights are benchmarked
- [ ] Prebuilt `ghcr.io` container image for `git clone`-free self-hosting
- [ ] Real-world evaluation suite with human-recorded trajectories across more OEM skins
- [ ] Signed release APKs (and F-Droid / Play Store consideration)
- [ ] Optional managed cloud backend (keeping self-hosted Apache-2.0 free forever)

---

## Contributing

Contributions, bug reports, device/OEM quirk notes, and translation improvements are welcome!

- **Reporting bugs &amp; requesting features:** Use the [GitHub issue templates](https://github.com/Tanav-Kolar/ShowHow/issues/new/choose).
- **Pull requests &amp; conventions:** Read [`CONTRIBUTING.md`](CONTRIBUTING.md) for local setup, Conventional Commits, branch rules, and CI boundary checks.
- **Community standards:** Follow our [`CODE_OF_CONDUCT.md`](CODE_OF_CONDUCT.md).
- **Security vulnerabilities:** Do **not** open a public issue — report privately via [`SECURITY.md`](SECURITY.md).

---

## License

Showhow is licensed under the **[Apache License 2.0](LICENSE)**.
