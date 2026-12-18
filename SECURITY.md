# Security Policy

## Security & Privacy Model

Showhow is designed around strict least-privilege and data-minimization guarantees:

- **Read-only AccessibilityService:** Showhow never invokes `performAction`, `dispatchGesture`, or automated input injection.
- **On-device sanitization:** Screen snapshots are sanitized on-device (`Sanitizer.kt`) before any model request leaves the phone. Password fields/wrappers are dropped, PII patterns and personal scrollable list items are masked, and banking/UPI/password-manager apps (`AppLists.BLOCKED_PACKAGES`) as well as sensitive screens (`AppLists.BLOCKED_SCREENS`) are blocked completely.
- **No on-disk user data:** `android:allowBackup="false"`, and no screen trees, audio bytes, transcripts, or session logs are written to disk.
- **Single network choke point:** All Android HTTP egress is isolated in `android/core-network/src/main/java/app/showhow/net/Egress.kt`.
- **Server-side API keys:** LLM, STT, and TTS credentials live exclusively on `/server`, never in the Android APK.

## Supported Versions

Security updates are applied to the `main` branch.

## Reporting a Vulnerability

Please **do not** open a public GitHub issue for security or privacy vulnerabilities (such as sanitizer bypasses, PII leaks, or permission/overlay escalations).

Instead:

1. Report the issue privately via **GitHub Security Advisories** on `Tanav-Kolar/ShowHow` (**Security → Advisories → Report a vulnerability**).
2. Include a clear description, affected component(s) (`android/`, `server/`, `planner/`), and minimal reproduction steps.
3. **Do not attach unsanitized personal screen captures, real OTPs, real phone numbers, or API keys** — use synthetic test data only.

We will acknowledge receipt and work with you to validate and patch confirmed issues before public disclosure.
