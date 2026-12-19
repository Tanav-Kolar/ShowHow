# Architecture Decision Records

This document logs major product, security, privacy, accessibility, and architecture decisions for Showhow. See [AGENTS.md](../AGENTS.md) for maintenance guidelines.

## DEC-001 — Read-Only Accessibility Assistance (No Input Injection)
- **Date:** 2026-12-16
- **Category:** Security
- **Decision:** Showhow only reads the accessibility hierarchy to locate UI targets, draw a visual ring, and speak hints. It never invokes `performAction`, `dispatchGesture`, or any automated input injection.
- **Why:** Older and first-time smartphone users retain full agency over every tap, preventing accidental actions, unintended purchases, or loss of trust. A CI grep check enforces zero occurrences of `performAction` or `dispatchGesture` across `android/app/src/main` and the `core-*` modules.
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/ShowhowService.kt`, `.github/workflows/ci.yml`

## DEC-002 — Accessibility Overlay Model (`TYPE_ACCESSIBILITY_OVERLAY`)
- **Date:** 2026-12-16
- **Category:** Accessibility
- **Decision:** Render the pulsing highlight ring and hint card inside a single full-screen non-touchable `TYPE_ACCESSIBILITY_OVERLAY` window (`FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE`). Never request `SYSTEM_ALERT_WINDOW`.
- **Why:** `TYPE_ACCESSIBILITY_OVERLAY` is tied directly to the AccessibilityService lifecycle, avoids an extra "Display over other apps" permission step during onboarding, and ensures touches pass straight through to the underlying app. Enforced by CI.
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/Overlay.kt`, `android/app/src/main/AndroidManifest.xml`, `.github/workflows/ci.yml`

## DEC-003 — Zero Disk Persistence of User Data & Screen Trees
- **Date:** 2026-12-16
- **Category:** Data Storage
- **Decision:** Set `android:allowBackup="false"` and never persist screen snapshots, UI text, audio buffers, transcripts, or session logs to disk. `SharedPreferences` (`Prefs`) stores only non-sensitive settings (`language_code`, `onboarding_completed`, `speak_hints`, `live_call_mode`); `SendLog` and `ActionLog` live strictly in memory.
- **Why:** Older users' screens routinely contain personal messages, contacts, and financial details. Keeping everything ephemeral eliminates at-rest data exposure and simplifies privacy guarantees.
- **Implementation Anchor:** `android/app/src/main/AndroidManifest.xml`, `android/app/src/main/java/app/showhow/Prefs.kt`, `android/app/src/main/java/app/showhow/ActionLog.kt`, `android/app/src/main/java/app/showhow/sanitizer/SendLog.kt`

## DEC-004 — On-Device Screen Sanitizer & Sensitive App/Screen Blocklists
- **Date:** 2026-12-16
- **Category:** Privacy & Masking
- **Decision:** Sanitize every `ScreenSnapshot` on-device before any network call: drop password nodes and wrappers, mask phone numbers/emails/UPI IDs/URLs/digits/long text, replace scrollable item labels in personal-content apps (`PERSONAL_CONTENT_PACKAGES`) with opaque `<ITEM_k>` tokens, and block UPI/banking/password-manager/installer packages (`BLOCKED_PACKAGES`) as well as sensitive screens (`BLOCKED_SCREENS`, such as DigiLocker document viewers).
- **Why:** Sensitive apps and personal chats must never be sent to an LLM. Performing sanitization deterministically on-device makes privacy guarantees auditable via unit tests, canary scans (`sanitizerReport`), and the in-app "What Showhow sends" viewer.
- **Implementation Anchor:** `android/core-sanitizer/src/main/java/app/showhow/sanitizer/Sanitizer.kt`, `android/core-sanitizer/src/main/java/app/showhow/sanitizer/AppLists.kt`, `android/app/src/main/java/app/showhow/SendsActivity.kt`

## DEC-005 — Compile-Time Typed Egress Choke Point
- **Date:** 2026-12-16
- **Category:** Security
- **Decision:** Restrict all HTTP network APIs (`HttpURLConnection`, `URL`, `Socket`, `openConnection`) to `android/core-network/src/main/java/app/showhow/net/Egress.kt`, enforced by CI. Public methods accept only sanitized/typed payloads (`IntentRequest`, `StepRequest`, `SttRequest`, and TTS strings).
- **Why:** A single typed choke point prevents accidental leakage of raw `ScreenSnapshot` objects or unsanitized user strings from elsewhere in the codebase.
- **Implementation Anchor:** `android/core-network/src/main/java/app/showhow/net/Egress.kt`, `.github/workflows/ci.yml`

## DEC-006 — Pure Runtime AI Planning with Local Secret & Payment Refusal
- **Date:** 2026-12-16
- **Category:** Architecture
- **Decision:** Route user requests directly through `IntentRouter` (on-device masking → local refusal check → `/v1/intent`) into `PlannerSource` (`/v1/step`), without hardcoded offline JSON flows or in-app payment sandboxes. Requests involving OTPs, PINs, passwords, credentials, agentic ("do it for me") actions, or UPI/money transfers are refused locally with zero network calls.
- **Why:** Hardcoded screen flows break across OEM Android skins and app updates, while maintaining a single runtime planner simplifies the codebase, keeps the shared `/planner` contract (`contractVersion: 3` for intent, `contractVersion: 1` for step) focused, and maintains strict non-involvement in financial/credential flows.
- **Implementation Anchor:** `android/core-guidance/src/main/java/app/showhow/IntentRouter.kt`, `android/core-guidance/src/main/java/app/showhow/PlannerSource.kt`, `planner/intent.schema.json`, `planner/step.schema.json`

## DEC-007 — Server-Side Model Switch & Client Resilience Chain
- **Date:** 2026-12-16
- **Category:** Architecture
- **Decision:** Keep all LLM/STT/TTS provider API keys exclusively on `/server` (configured in `server/providers.toml`), never embedded in the Android APK. On Android, wrap backends in `Resilient` with per-call timeouts, provider fallback, confidence thresholding (`< 0.5` downgraded to `unclear`/`unsure`), and a per-session circuit breaker.
- **Why:** Shipping keys in an APK is insecure, and mobile networks/upstream providers can stall or fail. Separating provider switching onto the server while keeping fallback and circuit-breaking on the client ensures graceful degradation without exposing raw errors to the user.
- **Implementation Anchor:** `server/providers.toml`, `server/app/config.py`, `server/app/planner.py`, `android/core-guidance/src/main/java/app/showhow/model/Resilient.kt`

## DEC-008 — Eleven-Language Voice Pipeline & Private-App Mic Auto-Pause
- **Date:** 2026-12-16
- **Category:** User Flow
- **Decision:** Support 11 Indian languages (`AppLang`: `en`, `hi`, `ta`, `te`, `kn`, `ml`, `bn`, `mr`, `gu`, `pa`, `or`) using Sarvam STT/TTS (`saaras:v4` / `bulbul:v3`) with Gemini STT and Android on-device STT/TTS fallbacks. During active sessions, `CallMicLoop` supports hands-free barge-in and local `repeat`/`stop` voice commands, and automatically pauses microphone capture whenever the user enters a blocked/private app.
- **Why:** Older users rely on spoken guidance in their native language and shouldn't need to re-tap the screen on every step, while banking/password apps must remain unmonitored by both screen capture and voice capture.
- **Implementation Anchor:** `android/core-contract/src/main/java/app/showhow/AppLang.kt`, `android/app/src/main/java/app/showhow/voice/SpeechToText.kt`, `android/app/src/main/java/app/showhow/voice/Speaker.kt`, `android/app/src/main/java/app/showhow/ShowhowService.kt`

## DEC-009 — Debug-Only Telemetry & Release Silence
- **Date:** 2026-12-16
- **Category:** Privacy & Masking
- **Decision:** Guard all tree dumps (`SHOWHOW_TREE`), click logs (`SHOWHOW_CLICK`), sanitized payload logs (`SHOWHOW_SANITIZED`), engine decision logs (`SHOWHOW_ENGINE`), and trajectory capture (`recordTask`) behind `BuildConfig.DEBUG`. All toggles live in memory only, default to off on restart, and mask password fields.
- **Why:** Developers need diagnostic visibility during testing and eval fixture capture, while production/release APKs must remain silent and leak-free.
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/ShowhowService.kt`, `android/app/src/debug/java/app/showhow/diagnostics/TreeDump.kt`, `android/app/src/debug/java/app/showhow/diagnostics/CaptureLog.kt`, `android/app/src/debug/java/app/showhow/diagnostics/DebugDiagnostics.kt`

## DEC-010 — Accepted Sanitizer Limitation: Names Outside Personal-Content Apps
- **Date:** 2026-12-16
- **Category:** Privacy & Masking
- **Decision:** Accept that deterministic on-device rule-based sanitization cannot reliably identify person names displayed outside `AppLists.PERSONAL_CONTENT_PACKAGES` without an on-device NER model, and document those cases explicitly in the sanitizer evaluation fixtures rather than hiding them.
- **Why:** Adding a heavy on-device NER model would increase APK size, latency, and complexity while still risking false positives on UI labels (e.g. button names or brand titles). Keeping this boundary explicit and tested via `sanitizerReport` keeps privacy guarantees honest and auditable.
- **Implementation Anchor:** `android/core-sanitizer/src/main/java/app/showhow/sanitizer/Sanitizer.kt`, `android/core-sanitizer/src/main/java/app/showhow/sanitizer/AppLists.kt`, `evals/fixtures/public/synthetic/14_non_messaging_name_gap.expect.json`

## DEC-011 — Accessible High-Contrast Warm Palette
- **Date:** 2026-12-16
- **Category:** Accessibility
- **Decision:** Use a warm ivory background (`#FAF9F6`), deep slate ink (`#0F172A`), deep indigo primary (`#3730A3`), and teal accent (`#0D9488`) designed for WCAG AAA contrast (≥ 7:1) instead of harsh warning-style palettes.
- **Why:** Older and first-time users benefit from calm, high-legibility surfaces and unambiguous focus states across bright and dim screens without visual fatigue.
- **Implementation Anchor:** `android/app/src/main/java/app/showhow/ShowhowTheme.kt`

## DEC-012 — Strictly Server-Driven Provider Language Support
- **Date:** 2026-12-19
- **Category:** User Flow
- **Decision:** Declare supported BCP-47 `languages` per LLM, STT, and TTS provider in `server/providers.toml`, serve them via `GET /v1/providers`, and drive the Android onboarding language picker (`SetupActivity`) from `ModelRegistry.availableLanguages()` (falling back to the 11 bundled UI presets only when the server has not yet responded or declares none). Remove hardcoded 11-language clamps in `server/app/planner.py` and `server/app/voice.py`; `run_tts` returns `unsupported_language` when no configured TTS provider declares the requested language so Android falls back to on-device TTS.
- **Why:** Showhow does not bundle dynamic translation or neural STT/TTS models inside the APK—real language support depends on whichever LLM, STT, and TTS providers the server operator attaches. Keeping the list strictly server-driven avoids asking older users to type BCP-47 tags while keeping UI promises honest across cloud and local (`ollama`) setups. (Accepted limitation: `AppLang` currently maps the 11 bundled `strings.xml` UI presets; adding non-preset UI locales later will generalize `AppLang` beyond an enum.)
- **Implementation Anchor:** `server/providers.toml`, `server/app/config.py`, `server/app/main.py`, `server/app/planner.py`, `server/app/voice.py`, `android/core-contract/src/main/java/app/showhow/net/NetContracts.kt`, `android/app/src/main/java/app/showhow/model/ModelRegistry.kt`, `android/app/src/main/java/app/showhow/SetupActivity.kt`

## DEC-013 — User-Configurable Server URL in Settings (BYO-Server)
- **Date:** 2026-12-19
- **Category:** Security
- **Decision:** Move the Server URL input from debug-only `DebugDiagnostics.kt` into `SettingsTab.kt` (visible in both debug and release builds) and persist only the validated server base URL in `Prefs` (`server_url`). Enforce HTTPS-only validation (`Egress.isValidBaseUrl`) in release builds to match `src/release/res/xml/network_security_config.xml`, while debug builds continue to permit `http://` for local `adb reverse` testing. Never store API keys on device.
- **Why:** Showhow follows an n8n-style BYO-server and BYO-key model first (with optional managed cloud later). Allowing end-users and self-hosters to point a release APK at their own HTTPS server removes the need to recompile the APK with `-Pshowhow.serverBaseUrl=...` while preserving strict cleartext protection in release builds.
- **Implementation Anchor:** `android/core-network/src/main/java/app/showhow/net/Egress.kt`, `android/app/src/main/java/app/showhow/ShowhowApplication.kt`, `android/app/src/main/java/app/showhow/Prefs.kt`, `android/app/src/main/java/app/showhow/ui/settings/SettingsTab.kt`
