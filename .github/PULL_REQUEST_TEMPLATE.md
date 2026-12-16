## Summary

<!-- Briefly describe what this PR changes and why. -->

## Related Issues / ADRs

<!-- Link related issues or DEC-XXX entries in docs/decisions.md if applicable. -->

## Verification

- [ ] `./gradlew assembleDebug testDebugUnitTest` (from `android/`)
- [ ] `PYTHONPATH=. pytest -v` (from `server/`)
- [ ] `pytest` and `python -m showhow_evals run --baselines --fixtures public --suite all --out-dir /tmp/showhow-eval` (from `evals/`)

## Safety & Privacy Checklist

- [ ] No `performAction`, `dispatchGesture`, or `SYSTEM_ALERT_WINDOW` introduced in `android/app/src/main`
- [ ] No network APIs added outside `android/app/src/main/java/app/showhow/net/`
- [ ] No private fixtures, canary files, raw audits, or secrets committed
- [ ] `docs/decisions.md` updated if a major architectural, security, privacy, or UX decision changed
