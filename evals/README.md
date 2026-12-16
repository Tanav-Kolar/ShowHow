# Showhow evals

Python package for the eval harness.

The eval set holds **sanitized** or **synthetic** screen recordings. `fixtures/private/` holds unsanitized material and is **never committed** (it is in `.gitignore`).

## Setup & Tests

```bash
python3 -m venv .venv && . .venv/bin/activate
pip install -e '.[test]'
pytest
```

## Capture & Sanitizer Proof Workflow

1. **Record (debug build only):** Open Showhow on your phone, enter a **Goal for this recording**, and turn on **Record task**. Walk through the task in the target app, then turn **Record task** off.
2. **Pull:** Connect via USB and run:
   ```bash
   python3 evals/tools/pull_captures.py --clear
   ```
   Trajectories land in `evals/fixtures/private/<package>/<trajectoryId>/`.
3. **Report & Canary Scan:** Put personal secrets (names, phone numbers, email, UPI ID) one per line in `evals/fixtures/private/canaries.txt`, then run the real Kotlin sanitizer over all fixtures:
   ```bash
   cd android && ./gradlew :app:sanitizerReport -PfixturesDir=../../evals/fixtures
   ```
   This writes `*.sanitized.json` and `*.audit.json` next to each screen, generates `evals/reports/sanitizer-report.private.html` and `evals/reports/sanitizer-summary.md`, and **fails non-zero if any canary leaks**.
4. **Review:** Open `evals/reports/sanitizer-report.private.html` in a browser and inspect every screen's raw-vs-sent diff.
5. **Promote to `public/` (optional):** Only after hand-checking that both the raw screen and sanitized payload contain nothing personal, copy a clean fixture into `evals/fixtures/public/`. Public fixtures may come **only** from:
   - Settings
   - Clock
   - Calculator
   - Play Store
   - Camera
   - Files
   - YouTube (signed out)

## Eval Harness

### Held-out Split Policy (Chosen Before Any Prompt Tuning)
Nothing is tuned on the held-out split. Apps are partitioned up front:
- **Tune split:** Settings (`com.android.settings`), Clock (`com.google.android.deskclock`)
- **Held-out split:** Play Store (`com.android.vending`), YouTube (`com.google.android.youtube`), DigiLocker / government portals

### Intent Suite (`evals/intent/cases.jsonl`)
Ships with 30 synthetic cases (`"source": "synthetic"`) covering open goals, refusals (OTP/PIN/payments), and unclear inputs across Hindi, English, and Hinglish.
**Please add real spoken phrasings from older users** marked `"source": "human"` — the summary table reports `human` and `synthetic` accuracy separately so synthetic numbers are never confused with real-user performance.

### Annotating a Captured Trajectory
After pulling captures and running `:app:sanitizerReport`:
```bash
python3 evals/tools/annotate.py evals/fixtures/private/<package>/<trajectoryId>
```
The tool prints each screen's numbered sanitized elements, pre-selects the gold `n` from the next recorded click via the sanitizer audit mapping, flags clicks outside kept elements for manual review, and writes `case.json`.

### Running Evals
Baselines only (no server or API keys required):
```bash
python3 -m showhow_evals run --baselines --fixtures public --suite all
```
Against the running Showhow server (`http://127.0.0.1:8000`) across providers and baselines:
```bash
python3 -m showhow_evals run --suite all --providers sarvam,gemini,ollama --baselines --fixtures all --split all
```
Outputs land in `evals/results/<YYYY-MM-DD>-<runId>/` (`results.json` and `summary.md`). Results from `--fixtures private` never include screen payloads, element labels, or raw text.
