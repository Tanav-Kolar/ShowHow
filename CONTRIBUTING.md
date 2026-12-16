# Contributing to Showhow

Thank you for helping improve Showhow! Because Showhow is an accessibility assistant for older and first-time smartphone users, every change must respect strict safety, privacy, and simplicity guarantees.

## Non-Negotiable Principles

1. **Read-only assistance:** Showhow only points visually and speaks hints. Never introduce `performAction`, `dispatchGesture`, or any automated input injection.
2. **Overlay model:** Always use `TYPE_ACCESSIBILITY_OVERLAY`. Never request `SYSTEM_ALERT_WINDOW`.
3. **Zero user data persistence:** Never store raw screen trees, audio, transcripts, or PII on disk (`allowBackup="false"`).
4. **Network egress choke point:** All network calls on Android must live inside `android/core-network/src/main/java/app/showhow/net/Egress.kt`.
5. **Never commit private data:** Never commit unsanitized screen captures (`evals/fixtures/private/`), `canaries.txt`, `*.audit.json`, or `sanitizer-report.private.html`.
6. **Single-source branding & contracts:** Keep the product name in `appName` (`android/app/build.gradle.kts`) and keep prompts/schemas in `/planner` aligned across `android/`, `server/`, and `evals/`.

## Local Development Setup

### Android (`android/`)
- **Prerequisites:** JDK 17, Android SDK (`ANDROID_HOME` or `android/local.properties` with `sdk.dir=...`).
- **Build & run unit tests:**
  ```bash
  cd android
  ./gradlew assembleDebug testDebugUnitTest
  ```

### Server (`server/`)
- **Prerequisites:** Python 3.12+ (or Docker).
- **Setup & test:**
  ```bash
  cd server
  python3 -m venv .venv && . .venv/bin/activate
  pip install -r requirements.txt pytest httpx
  PYTHONPATH=. pytest -v
  ```

### Evals (`evals/`)
- **Setup & test:**
  ```bash
  cd evals
  python3 -m venv .venv && . .venv/bin/activate
  pip install -e '.[test]'
  pytest
  python -m showhow_evals run --baselines --fixtures public --suite all --out-dir /tmp/showhow-eval
  ```

## Branch & Commit Conventions

- **Never push directly to `main`:** Always create a separate branch for your work and open a pull request against `main`.
- **Use Conventional Commits:** Prefix commit messages with a standard type such as `feat:`, `fix:`, `refactor:`, `docs:`, `test:`, or `chore:` (e.g., `feat: add offline STT fallback`).

## Before Opening a Pull Request

1. Run all three test suites (Android `assembleDebug testDebugUnitTest`, server `pytest`, evals `pytest`).
2. Verify CI boundary rules pass locally:
   - No `performAction`, `dispatchGesture`, or `SYSTEM_ALERT_WINDOW` in `android/app/src/main`.
   - No network APIs outside `android/core-network/src/main/java/app/showhow/net/`.
   - If you modified `strings.xml`, ensure all 11 locales in `android/app/src/main/res/values*/strings.xml` stay in sync (`OnboardingTest` verifies this).
3. If your PR changes a major security, privacy, accessibility, UX, storage, or architectural decision, add or update an entry in [docs/decisions.md](docs/decisions.md).
4. If your PR makes a breaking change to `/planner/*.schema.json`, increment `contractVersion` and update `android/`, `server/`, and `evals/` together.
