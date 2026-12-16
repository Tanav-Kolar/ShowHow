# Project Instructions — Showhow

## Core Product & Safety Boundaries (Non-Negotiable)

1. **Read-only assistance only**: Showhow guides the user visually and by voice; it **never** taps, types, scrolls, or submits on the user's behalf. Never introduce `performAction`, `dispatchGesture`, or automated input injection.
2. **Overlay model**: Draw any in-app overlays (e.g., step highlights) via `TYPE_ACCESSIBILITY_OVERLAY`. Never request `SYSTEM_ALERT_WINDOW`.
3. **Data minimization & privacy**: Never store user data, raw screen trees, audio, transcripts, or unsanitized content on disk (`allowBackup="false"`). Only minimal, non-sensitive app preferences (such as chosen language, onboarding completion, and voice toggles) may be persisted in `SharedPreferences`. Never commit unsanitized fixtures (`evals/fixtures/private/`).
4. **Release silence**: Debug-only logging (`SHOWHOW_TREE`, `SHOWHOW_CLICK`) must never run in release builds, must mask sensitive fields (`isPassword` text and `contentDescription`), and must default to off on every app start.
5. **Single-source branding**: Keep the product name in `appName` in `android/app/build.gradle.kts` — do not hardcode `"Showhow"` across UI code.

---

## Mandatory Decision Log (`docs/decisions.md`)

Whenever a **major or pivotal project decision** is made, changed, or refined, you **MUST** record it in [`docs/decisions.md`](docs/decisions.md) as part of the same task/commit — do not wait to be reminded.

### What counts as a major/pivotal decision
Record any meaningful choice or tradeoff involving:
- **Security** (permissions, exported components, network exposure, container hardening, auth, secrets, CI guardrails)
- **Privacy & Masking / Sanitization** (PII redaction, password/OTP/UPI/banking field handling, what is sent to a model vs kept on-device, log stripping)
- **Accessibility** (AccessibilityService config, overlays, hardware shortcuts, touch targets, contrast, TalkBack/semantics, OEM compatibility)
- **User Flow & UX** (entry points, task/back-stack behavior, permission denial recovery, error states, multilingual/Hindi copy)
- **Data Storage & Retention** (what is persisted vs kept in memory, `allowBackup`, caches, eval fixtures)
- **Architecture & Design Tradeoffs** (model/API choices, latency vs accuracy, on-device vs server split, deliberate shortcuts)

### Required format for each entry in `docs/decisions.md`
Append a new numbered entry (`DEC-XXX`) using this template:

```markdown
## DEC-XXX — Short, clear title
- **Date:** YYYY-MM-DD
- **Category:** Security | Privacy & Masking | Accessibility | User Flow | Data Storage | Architecture
- **Decision:** What we chose to build or enforce.
- **Why:** Rationale, threat model or UX problem solved, and alternatives rejected.
- **Implementation Anchor:** Exact file(s), config, or CI check so it is easy to verify and maintain.
```

### Maintenance rules
- If a later spec supersedes an earlier decision (for example, adding network calls when the planner server is wired up), **do not delete** the old entry — mark it `Superseded by DEC-YYY` and add the new entry explaining what changed and why.
- Keep entries concise, concrete, and grounded in actual code paths.
