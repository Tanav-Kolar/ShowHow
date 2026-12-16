# Showhow Shared Planner Contract (`/planner`)

This directory is the **single source of truth** for the model prompts and JSON output schemas. It is loaded by:
- `/server` (mounted read-only at `/planner` in Docker Compose)
- `/android` (mounted into Android assets in `android/app/build.gradle.kts`)
- `/evals` (loaded directly by the evaluation harness)

## Files

| File | Purpose |
| --- | --- |
| `intent.prompt.md` | System prompt for classifying masked user requests into `open_goal`, `suggest`, `refuse`, or `unclear`. |
| `intent.schema.json` | JSON Schema validating intent responses (`contractVersion: 3`). |
| `step.prompt.md` | System prompt for picking the next UI element `n` (or `done` / `unsure` / `refuse`) from a sanitized screen. |
| `step.schema.json` | JSON Schema validating step responses (`contractVersion: 1`). |

## Versioning

Each schema file includes a top-level `"contractVersion": <int>` field.
- **Backwards-compatible prompt tweaks** (phrasing, examples) keep the same `contractVersion`.
- **Breaking schema changes** (renaming fields, changing enums, tightening required fields) must increment `contractVersion` and update the server, Android client, and eval harness together in the same commit.
