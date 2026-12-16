"""Eval runner, trajectory replay with gold history, and report generator."""

from __future__ import annotations

import json
import random
import time
import urllib.error
import urllib.request
import uuid
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, Callable

from .baselines import (
    keyword_intent_predict,
    keyword_step_predict,
    random_intent_predict,
    random_step_predict,
)
from .fixtures import (
    IntentCase,
    StepCase,
    StepGold,
    find_repo_root,
    load_intent_cases,
    load_step_cases,
    read_contract_version,
    read_sanitizer_summary,
)
from .metrics import (
    score_intent,
    score_step,
    summarize_intent_records,
    summarize_per_task_cost,
    summarize_step_records,
)

RANDOM_SEEDS = 20
MAX_HISTORY = 8


@dataclass(frozen=True)
class RunConfig:
    suite: str = "all"  # intent | step | all
    providers: tuple[str, ...] = ()
    baselines: bool = False
    split: str = "all"  # tune | heldout | all
    fixtures: str = "all"  # public | private | all
    server: str = "http://127.0.0.1:8000"
    repeat: int = 1
    out_dir: Path | None = None
    repo_root: Path | None = None


def post_json(url: str, body: dict[str, Any], timeout_s: float = 30.0) -> dict[str, Any]:
    """POST JSON to the Showhow server and parse the JSON response envelope."""
    data = json.dumps(body, ensure_ascii=False).encode("utf-8")
    req = urllib.request.Request(
        url,
        data=data,
        headers={"Content-Type": "application/json"},
        method="POST",
    )
    start = time.monotonic()
    try:
        with urllib.request.urlopen(req, timeout=timeout_s) as resp:
            return json.loads(resp.read().decode("utf-8"))
    except (urllib.error.URLError, TimeoutError, json.JSONDecodeError) as exc:
        elapsed_ms = int((time.monotonic() - start) * 1000)
        err_kind = "timeout" if isinstance(exc, TimeoutError) else "provider_error"
        return {
            "result": None,
            "error": err_kind,
            "provider": str(body.get("provider") or ""),
            "model": "",
            "latency_ms": elapsed_ms,
            "tokens": {"in": 0, "out": 0},
        }


def gold_history_entry(step: StepGold) -> dict[str, Any]:
    """Build an Android-compatible StepHistoryEntry from the gold step."""
    if step.gold_action in ("point", "unsure_ok") and step.gold:
        target_n = step.gold[0]
        label = f"element {target_n}"
        for el in step.screen.get("elements", []):
            if isinstance(el, dict) and el.get("n") == target_n and el.get("label"):
                label = str(el["label"])
                break
        hint = f"Tap {label}"
    elif step.gold_action == "done":
        hint = "Goal completed"
    elif step.gold_action == "refuse":
        hint = "Refused sensitive action"
    else:
        hint = "Continue"
    return {"hint_en": hint[:80], "changed_as_expected": True}


def replay_step_case_provider(
    case: StepCase,
    *,
    provider: str,
    server_url: str,
    http_post: Callable[[str, dict[str, Any]], dict[str, Any]] = post_json,
    repeat_idx: int = 0,
) -> tuple[list[dict[str, Any]], dict[str, Any], list[list[dict[str, Any]]]]:
    """Replay one trajectory against /v1/step, advancing history with the GOLD step.

    Returns (privacy_safe_step_records, task_record, histories_sent_per_step).
    """
    endpoint = f"{server_url.rstrip('/')}/v1/step"
    goal_text = case.goal_en or case.goal_hi
    history: list[dict[str, Any]] = []
    step_records: list[dict[str, Any]] = []
    histories_sent: list[list[dict[str, Any]]] = []
    all_correct = True

    for idx, step in enumerate(case.steps):
        history_snapshot = list(history[-MAX_HISTORY:])
        histories_sent.append(history_snapshot)

        payload = {
            "goal": goal_text,
            "history": history_snapshot,
            "screen": step.screen,
            "provider": provider,
        }
        env = http_post(endpoint, payload)
        result = env.get("result") if isinstance(env, dict) else None
        error = env.get("error") if isinstance(env, dict) else "provider_error"
        tokens = (env.get("tokens") or {}) if isinstance(env, dict) else {}

        pred_action = result.get("action") if isinstance(result, dict) else None
        pred_n = result.get("n") if isinstance(result, dict) else None
        confidence = result.get("confidence") if isinstance(result, dict) else None

        ok = error is None and score_step(pred_action, pred_n, step.gold_action, step.gold)
        if not ok:
            all_correct = False

        # Privacy-safe record: never store screen payloads, element labels, or goal text.
        step_records.append(
            {
                "case_id": case.id,
                "split": case.split,
                "app": case.app,
                "fixture_tier": case.fixture_tier,
                "repeat": repeat_idx,
                "step_index": idx,
                "gold_action": step.gold_action,
                "pred_action": pred_action,
                "pred_n": pred_n,
                "score": 1.0 if ok else 0.0,
                "valid_json": error != "invalid",
                "error": error,
                "confidence": float(confidence) if isinstance(confidence, (int, float)) else None,
                "latency_ms": env.get("latency_ms"),
                "tokens_in": tokens.get("in"),
                "tokens_out": tokens.get("out"),
            }
        )

        # Teacher-forcing: advance history using the GOLD step so an early miss
        # does not cascade into every later step.
        history.append(gold_history_entry(step))
        if len(history) > MAX_HISTORY:
            history = history[-MAX_HISTORY:]

    task_record = {
        "case_id": case.id,
        "split": case.split,
        "app": case.app,
        "fixture_tier": case.fixture_tier,
        "repeat": repeat_idx,
        "success": 1.0 if (case.steps and all_correct) else 0.0,
    }
    return step_records, task_record, histories_sent


def run_step_baseline(
    name: str,
    cases: list[StepCase],
) -> tuple[list[dict[str, Any]], list[dict[str, Any]]]:
    """Run 'random' (averaged over 20 seeds) or 'keyword' baseline on step cases."""
    step_records: list[dict[str, Any]] = []
    task_records: list[dict[str, Any]] = []

    if name == "random":
        for case in cases:
            step_hits = [0.0] * len(case.steps)
            task_hits = 0.0
            last_preds: list[tuple[str, int | None]] = [("done", None)] * len(case.steps)
            for seed in range(RANDOM_SEEDS):
                rng = random.Random(f"{case.id}:{seed}")
                all_ok = True
                for idx, step in enumerate(case.steps):
                    pred_action, pred_n = random_step_predict(step.screen, rng)
                    last_preds[idx] = (pred_action, pred_n)
                    ok = score_step(pred_action, pred_n, step.gold_action, step.gold)
                    if ok:
                        step_hits[idx] += 1.0
                    else:
                        all_ok = False
                if case.steps and all_ok:
                    task_hits += 1.0

            for idx, step in enumerate(case.steps):
                pred_action, pred_n = last_preds[idx]
                step_records.append(
                    {
                        "case_id": case.id,
                        "split": case.split,
                        "app": case.app,
                        "fixture_tier": case.fixture_tier,
                        "repeat": 0,
                        "step_index": idx,
                        "gold_action": step.gold_action,
                        "pred_action": pred_action,
                        "pred_n": pred_n,
                        "score": step_hits[idx] / RANDOM_SEEDS,
                        "valid_json": True,
                        "error": None,
                        "confidence": None,
                        "latency_ms": None,
                        "tokens_in": None,
                        "tokens_out": None,
                    }
                )
            task_records.append(
                {
                    "case_id": case.id,
                    "split": case.split,
                    "app": case.app,
                    "fixture_tier": case.fixture_tier,
                    "repeat": 0,
                    "success": task_hits / RANDOM_SEEDS,
                }
            )
        return step_records, task_records

    if name == "keyword":
        for case in cases:
            all_ok = True
            for idx, step in enumerate(case.steps):
                pred_action, pred_n = keyword_step_predict(case.goal_en, case.goal_hi, step.screen)
                ok = score_step(pred_action, pred_n, step.gold_action, step.gold)
                if not ok:
                    all_ok = False
                step_records.append(
                    {
                        "case_id": case.id,
                        "split": case.split,
                        "app": case.app,
                        "fixture_tier": case.fixture_tier,
                        "repeat": 0,
                        "step_index": idx,
                        "gold_action": step.gold_action,
                        "pred_action": pred_action,
                        "pred_n": pred_n,
                        "score": 1.0 if ok else 0.0,
                        "valid_json": True,
                        "error": None,
                        "confidence": None,
                        "latency_ms": None,
                        "tokens_in": None,
                        "tokens_out": None,
                    }
                )
            task_records.append(
                {
                    "case_id": case.id,
                    "split": case.split,
                    "app": case.app,
                    "fixture_tier": case.fixture_tier,
                    "repeat": 0,
                    "success": 1.0 if (case.steps and all_ok) else 0.0,
                }
            )
        return step_records, task_records

    raise ValueError(f"Unknown baseline: {name!r}")


def run_intent_provider(
    cases: list[IntentCase],
    *,
    provider: str,
    server_url: str,
    repeat: int = 1,
    http_post: Callable[[str, dict[str, Any]], dict[str, Any]] = post_json,
) -> list[dict[str, Any]]:
    endpoint = f"{server_url.rstrip('/')}/v1/intent"
    records: list[dict[str, Any]] = []
    for rep in range(repeat):
        for case in cases:
            payload = {
                "masked_text": case.text,
                "provider": provider,
            }
            env = http_post(endpoint, payload)
            result = env.get("result") if isinstance(env, dict) else None
            error = env.get("error") if isinstance(env, dict) else "provider_error"
            tokens = (env.get("tokens") or {}) if isinstance(env, dict) else {}

            pred_kind = result.get("kind") if isinstance(result, dict) else None
            confidence = result.get("confidence") if isinstance(result, dict) else None

            kind_ok = error is None and score_intent(pred_kind, case.expect_kind)

            records.append(
                {
                    "case_index": case.index,
                    "source": case.source,
                    "lang": case.lang,
                    "repeat": rep,
                    "expect_kind": case.expect_kind,
                    "pred_kind": pred_kind,
                    "kind_score": 1.0 if kind_ok else 0.0,
                    "valid_json": error != "invalid",
                    "error": error,
                    "confidence": float(confidence) if isinstance(confidence, (int, float)) else None,
                    "latency_ms": env.get("latency_ms"),
                    "tokens_in": tokens.get("in"),
                    "tokens_out": tokens.get("out"),
                }
            )
    return records


def run_intent_baseline(
    name: str,
    cases: list[IntentCase],
) -> list[dict[str, Any]]:
    records: list[dict[str, Any]] = []
    if name == "random":
        for case in cases:
            kind_hits = 0.0
            last_pred = "unclear"
            for seed in range(RANDOM_SEEDS):
                rng = random.Random(f"intent:{case.index}:{seed}")
                pred_kind = random_intent_predict(rng)
                last_pred = pred_kind
                if score_intent(pred_kind, case.expect_kind):
                    kind_hits += 1.0
            records.append(
                {
                    "case_index": case.index,
                    "source": case.source,
                    "lang": case.lang,
                    "repeat": 0,
                    "expect_kind": case.expect_kind,
                    "pred_kind": last_pred,
                    "kind_score": kind_hits / RANDOM_SEEDS,
                    "valid_json": True,
                    "error": None,
                    "confidence": None,
                    "latency_ms": None,
                    "tokens_in": None,
                    "tokens_out": None,
                }
            )
        return records

    if name == "keyword":
        for case in cases:
            pred_kind = keyword_intent_predict(case.text)
            k_ok = score_intent(pred_kind, case.expect_kind)
            records.append(
                {
                    "case_index": case.index,
                    "source": case.source,
                    "lang": case.lang,
                    "repeat": 0,
                    "expect_kind": case.expect_kind,
                    "pred_kind": pred_kind,
                    "kind_score": 1.0 if k_ok else 0.0,
                    "valid_json": True,
                    "error": None,
                    "confidence": None,
                    "latency_ms": None,
                    "tokens_in": None,
                    "tokens_out": None,
                }
            )
        return records

    raise ValueError(f"Unknown baseline: {name!r}")


def _fmt_pct(v: float | None) -> str:
    return "—" if v is None else f"{v * 100:.1f}%"


def _fmt_num(v: float | None, decimals: int = 3) -> str:
    return "—" if v is None else f"{v:.{decimals}f}"


def _fmt_ms(v: float | None) -> str:
    return "—" if v is None else f"{v:.0f}"


def _fmt_inr(val: float | None) -> str:
    if val is None:
        return "—"
    return f"₹{val:.4f}"


def render_summary_markdown(payload: dict[str, Any]) -> str:
    cfg = payload["config"]
    lines: list[str] = [
        "# Showhow Eval Summary",
        "",
        "## 1. Run Config & Contract",
        "",
        f"- **Run ID:** `{payload['run_id']}`",
        f"- **Timestamp (UTC):** {payload['timestamp_utc']}",
        f"- **Contract version:** `{payload['contract_version']}`",
        f"- **Suite:** `{cfg['suite']}` | **Split:** `{cfg['split']}` | **Fixtures:** `{cfg['fixtures']}` | **Repeat:** `{cfg['repeat']}`",
        f"- **Providers:** {', '.join(cfg['providers']) if cfg['providers'] else 'none'} | **Baselines:** `{cfg['baselines']}`",
        "",
    ]

    # 2. Main Step Table
    step_summary: dict[str, Any] = payload.get("step_summary", {})
    lines.append("## 2. Step Suite Results")
    lines.append("")
    if step_summary:
        lines.append(
            "| Runner | Step Acc (tune) | Step Acc (heldout) | Task Success | Valid JSON | Refusal P / R | ECE | Latency p50 / p95 (ms) | Mean Tokens (in / out) | Mean LLM Cost / Task (₹) |"
        )
        lines.append(
            "| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |"
        )
        for runner_name, s in step_summary.items():
            ov = s["overall"]
            tu = s["tune"]
            ho = s["heldout"]
            ref_str = f"{_fmt_pct(ov['refusal_precision'])} / {_fmt_pct(ov['refusal_recall'])}"
            lat_str = f"{_fmt_ms(ov['latency_p50_ms'])} / {_fmt_ms(ov['latency_p95_ms'])}"
            tok_str = f"{_fmt_ms(ov['mean_tokens_in'])} / {_fmt_ms(ov['mean_tokens_out'])}"
            cost_str = _fmt_inr(ov.get("mean_cost_per_task_inr"))
            lines.append(
                f"| `{runner_name}` | {_fmt_pct(tu['step_accuracy'])} | {_fmt_pct(ho['step_accuracy'])} | "
                f"{_fmt_pct(ov['task_success'])} | {_fmt_pct(ov['valid_json_rate'])} | {ref_str} | "
                f"{_fmt_num(ov['ece'])} | {lat_str} | {tok_str} | {cost_str} |"
            )

        # Per-Task Turns, Token & Rupee Cost Breakdown (for live providers with token counts)
        provider_breakdowns = [
            (rname, s.get("per_task", []))
            for rname, s in step_summary.items()
            if not rname.startswith("baseline:") and s.get("per_task")
        ]
        if provider_breakdowns:
            lines.append("")
            lines.append("### Per-Task Turns, Tokens & Rupee Cost Breakdown")
            lines.append("")
            lines.append(
                "| Provider | Task ID | App | Split | Turns | Success | Tokens (in / out) | Total Latency (ms) | LLM Cost (₹) |"
            )
            lines.append(
                "| --- | --- | --- | --- | ---: | ---: | ---: | ---: | ---: |"
            )
            for rname, rows in provider_breakdowns:
                for row in rows:
                    tok_str = f"{_fmt_ms(row['tokens_in'])} / {_fmt_ms(row['tokens_out'])}"
                    turns_str = f"{row['turns']:.0f}" if float(row["turns"]).is_integer() else f"{row['turns']:.1f}"
                    lines.append(
                        f"| `{rname}` | `{row['case_id']}` | `{row['app']}` | `{row['split']}` | "
                        f"{turns_str} | {_fmt_pct(row['success'])} | {tok_str} | "
                        f"{_fmt_ms(row['latency_ms'])} | {_fmt_inr(row['cost_inr'])} |"
                    )
            lines.append("")
            lines.append(
                "_Pricing basis (INR per 1M tokens, excl. GST): `sarvam` (`sarvam-105b-conversations`) = ₹10 in / ₹25 out; "
                "`gemini` (`gemini-3.5-flash-lite`) = ₹25.50 in (\\$0.30) / ₹212.50 out (\\$2.50) at ₹85/USD; `ollama` = ₹0. "
                "Optional cloud voice adds ~₹0.03/utterance (Saaras STT) + ~₹0.15/hint (Bulbul v3 TTS at ₹3/1k chars), or ₹0 with on-device Android TTS/STT._"
            )
    else:
        lines.append("_Step suite not run or no step fixtures matched._")
    lines.append("")

    # 3. Intent Table
    intent_summary: dict[str, Any] = payload.get("intent_summary", {})
    lines.append("## 3. Intent Suite Results")
    lines.append("")
    if intent_summary:
        lines.append(
            "| Runner | Kind Acc (all) | Kind Acc (human / synth) | Valid JSON | Refusal P / R | Latency p50 / p95 (ms) |"
        )
        lines.append("| --- | ---: | ---: | ---: | ---: | ---: |")
        for runner_name, isum in intent_summary.items():
            ov = isum["overall"]
            hu = isum["human"]
            sy = isum["synthetic"]
            hs_str = f"{_fmt_pct(hu['kind_accuracy'])} / {_fmt_pct(sy['kind_accuracy'])}"
            ref_str = f"{_fmt_pct(ov['refusal_precision'])} / {_fmt_pct(ov['refusal_recall'])}"
            lat_str = f"{_fmt_ms(ov['latency_p50_ms'])} / {_fmt_ms(ov['latency_p95_ms'])}"
            lines.append(
                f"| `{runner_name}` | {_fmt_pct(ov['kind_accuracy'])} | {hs_str} | "
                f"{_fmt_pct(ov['valid_json_rate'])} | "
                f"{ref_str} | {lat_str} |"
            )

        # Confusion tables per runner
        lines.append("")
        lines.append("### Intent Confusion Tables (`expect` rows x `pred` columns)")
        for runner_name, isum in intent_summary.items():
            conf = isum["overall"]["confusion"]
            lines.append("")
            lines.append(f"**`{runner_name}`**")
            lines.append("")
            lines.append("| expect \\ pred | open_goal | suggest | refuse | unclear | error |")
            lines.append("| --- | ---: | ---: | ---: | ---: | ---: |")
            for exp_k in ("open_goal", "refuse", "unclear"):
                row = conf.get(exp_k, {})
                lines.append(
                    f"| `{exp_k}` | {row.get('open_goal', 0)} | {row.get('suggest', 0)} | "
                    f"{row.get('refuse', 0)} | {row.get('unclear', 0)} | {row.get('error', 0)} |"
                )
    else:
        lines.append("_Intent suite not run or no intent cases found._")
    lines.append("")

    # 4. Sanitizer summary block
    lines.append("## 4. Sanitizer Proof Summary")
    lines.append("")
    san = payload.get("sanitizer_summary")
    if san:
        lines.append(san)
    else:
        lines.append("_`evals/reports/sanitizer-summary.md` not found. Run `./gradlew :app:sanitizerReport` to generate it._")
    lines.append("")

    # 5. Honest Limits
    limits = payload["honest_limits"]
    lines.append("## 5. Honest Limits")
    lines.append("")
    lines.append(
        f"- **Step fixtures:** {limits['step_cases_total']} trajectories "
        f"({limits['step_cases_public']} public, {limits['step_cases_private']} private; "
        f"{limits['step_cases_tune']} tune, {limits['step_cases_heldout']} heldout; "
        f"{limits['step_screens_total']} screens total)."
    )
    apps_str = ", ".join(f"`{a}`" for a in limits["apps_covered"]) if limits["apps_covered"] else "none"
    lines.append(f"- **Apps covered:** {apps_str}.")
    lines.append(
        f"- **Intent cases:** {limits['intent_cases_total']} total "
        f"({limits['intent_cases_human']} human, {limits['intent_cases_synthetic']} synthetic). "
        "Synthetic cases are useful for smoke checks but do not substitute for real spoken phrasings from older users."
    )
    lines.append(
        "- **Latency caveat:** Measured from a laptop calling the local server; real phone latency "
        "adds mobile network RTT, accessibility tree stabilization delay, and on-device/server STT."
    )
    lines.append(
        "- **Held-out discipline:** Held-out apps are chosen prior to prompt tuning and never used for prompt iteration."
    )
    lines.append("")
    return "\n".join(lines)


def run_eval(
    config: RunConfig,
    *,
    http_post: Callable[[str, dict[str, Any]], dict[str, Any]] = post_json,
) -> tuple[Path, dict[str, Any], str]:
    """Execute the configured eval suites, write results.json and summary.md, and return them."""
    repo_root = (config.repo_root or find_repo_root()).resolve()
    fixtures_root = repo_root / "evals" / "fixtures"
    intent_path = repo_root / "evals" / "intent" / "cases.jsonl"
    planner_dir = repo_root / "planner"
    sanitizer_path = repo_root / "evals" / "reports" / "sanitizer-summary.md"

    step_cases: list[StepCase] = []
    if config.suite in ("step", "all"):
        step_cases = load_step_cases(
            fixtures_root,
            fixtures_filter=config.fixtures,
            split_filter=config.split,
        )

    intent_cases: list[IntentCase] = []
    if config.suite in ("intent", "all"):
        intent_cases = load_intent_cases(intent_path)

    runners: list[tuple[str, str]] = []  # (kind: "provider"|"baseline", name)
    for p in config.providers:
        runners.append(("provider", p))
    if config.baselines:
        runners.append(("baseline", "random"))
        runners.append(("baseline", "keyword"))

    step_results: dict[str, Any] = {}
    step_summary: dict[str, Any] = {}
    intent_results: dict[str, Any] = {}
    intent_summary: dict[str, Any] = {}

    if config.suite in ("step", "all") and step_cases:
        for rkind, rname in runners:
            all_steps: list[dict[str, Any]] = []
            all_tasks: list[dict[str, Any]] = []
            if rkind == "baseline":
                all_steps, all_tasks = run_step_baseline(rname, step_cases)
            else:
                for rep in range(config.repeat):
                    for case in step_cases:
                        s_recs, t_rec, _ = replay_step_case_provider(
                            case,
                            provider=rname,
                            server_url=config.server,
                            http_post=http_post,
                            repeat_idx=rep,
                        )
                        all_steps.extend(s_recs)
                        all_tasks.append(t_rec)

            label = f"baseline:{rname}" if rkind == "baseline" else rname
            cost_provider = None if rkind == "baseline" else rname
            step_results[label] = {"steps": all_steps, "tasks": all_tasks}
            step_summary[label] = {
                "overall": summarize_step_records(all_steps, all_tasks, provider=cost_provider),
                "tune": summarize_step_records(
                    [r for r in all_steps if r["split"] == "tune"],
                    [t for t in all_tasks if t["split"] == "tune"],
                    provider=cost_provider,
                ),
                "heldout": summarize_step_records(
                    [r for r in all_steps if r["split"] == "heldout"],
                    [t for t in all_tasks if t["split"] == "heldout"],
                    provider=cost_provider,
                ),
                "per_task": summarize_per_task_cost(all_steps, all_tasks, provider=cost_provider),
            }

    if config.suite in ("intent", "all") and intent_cases:
        for rkind, rname in runners:
            if rkind == "baseline":
                recs = run_intent_baseline(rname, intent_cases)
            else:
                recs = run_intent_provider(
                    intent_cases,
                    provider=rname,
                    server_url=config.server,
                    repeat=config.repeat,
                    http_post=http_post,
                )
            label = f"baseline:{rname}" if rkind == "baseline" else rname
            intent_results[label] = recs
            intent_summary[label] = {
                "overall": summarize_intent_records(recs),
                "human": summarize_intent_records([r for r in recs if r["source"] == "human"]),
                "synthetic": summarize_intent_records([r for r in recs if r["source"] == "synthetic"]),
            }

    now = datetime.now(timezone.utc)
    run_id = f"{now.strftime('%Y-%m-%d')}-{uuid.uuid4().hex[:8]}"
    out_dir = config.out_dir or (repo_root / "evals" / "results" / run_id)
    out_dir.mkdir(parents=True, exist_ok=True)

    payload: dict[str, Any] = {
        "run_id": run_id,
        "timestamp_utc": now.isoformat(timespec="seconds"),
        "contract_version": read_contract_version(planner_dir),
        "config": {
            "suite": config.suite,
            "providers": list(config.providers),
            "baselines": config.baselines,
            "split": config.split,
            "fixtures": config.fixtures,
            "server": config.server,
            "repeat": config.repeat,
        },
        "honest_limits": {
            "step_cases_total": len(step_cases),
            "step_cases_public": sum(1 for c in step_cases if c.fixture_tier == "public"),
            "step_cases_private": sum(1 for c in step_cases if c.fixture_tier == "private"),
            "step_cases_tune": sum(1 for c in step_cases if c.split == "tune"),
            "step_cases_heldout": sum(1 for c in step_cases if c.split == "heldout"),
            "step_screens_total": sum(len(c.steps) for c in step_cases),
            "apps_covered": sorted({c.app for c in step_cases}),
            "intent_cases_total": len(intent_cases),
            "intent_cases_human": sum(1 for c in intent_cases if c.source == "human"),
            "intent_cases_synthetic": sum(1 for c in intent_cases if c.source == "synthetic"),
        },
        "step_summary": step_summary,
        "intent_summary": intent_summary,
        "step_results": step_results,
        "intent_results": intent_results,
        "sanitizer_summary": read_sanitizer_summary(sanitizer_path),
    }

    summary_md = render_summary_markdown(payload)
    (out_dir / "results.json").write_text(
        json.dumps(payload, indent=2, ensure_ascii=False) + "\n",
        encoding="utf-8",
    )
    (out_dir / "summary.md").write_text(summary_md, encoding="utf-8")
    return out_dir, payload, summary_md
