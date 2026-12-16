"""Pure scoring and metric calculations for Showhow evals."""

from __future__ import annotations

import math
from typing import Any


# Published API pricing in INR per 1,000,000 tokens (USD converted at ₹85/USD).
# Sarvam-105B: ₹10/1M input, ₹25/1M output (sarvam.ai introductory pricing, excl. GST).
# Gemini 3.5 Flash-Lite: $0.30/1M input (₹25.50), $2.50/1M output (₹212.50).
# Ollama (local on-device/laptop): ₹0.00.
PROVIDER_PRICING_INR_PER_M: dict[str, tuple[float, float]] = {
    "sarvam": (10.0, 25.0),
    "gemini": (25.5, 212.5),
    "openrouter": (25.5, 212.5),
    "ollama": (0.0, 0.0),
}


def estimate_cost_inr(
    provider: str | None,
    tokens_in: float | int | None,
    tokens_out: float | int | None,
) -> float | None:
    """Compute LLM token cost in INR (₹) for a known provider."""
    if not provider or tokens_in is None or tokens_out is None:
        return None
    rates = PROVIDER_PRICING_INR_PER_M.get(provider.lower())
    if rates is None:
        return None
    in_rate, out_rate = rates
    return (float(tokens_in) * in_rate + float(tokens_out) * out_rate) / 1_000_000.0


def summarize_per_task_cost(
    step_records: list[dict[str, Any]],
    task_records: list[dict[str, Any]],
    provider: str | None = None,
) -> list[dict[str, Any]]:
    """Aggregate turns, tokens, latency, and INR cost per trajectory (privacy-safe: IDs & numbers only)."""
    by_case: dict[str, list[dict[str, Any]]] = {}
    for r in step_records:
        by_case.setdefault(str(r["case_id"]), []).append(r)

    task_by_case: dict[str, list[dict[str, Any]]] = {}
    for t in task_records:
        task_by_case.setdefault(str(t["case_id"]), []).append(t)

    rows: list[dict[str, Any]] = []
    for case_id in sorted(by_case.keys()):
        recs = by_case[case_id]
        t_recs = task_by_case.get(case_id, [])
        repeats = max(1, len(t_recs))
        turns = len(recs) / repeats
        tok_in_vals = [float(r["tokens_in"]) for r in recs if r.get("tokens_in") is not None]
        tok_out_vals = [float(r["tokens_out"]) for r in recs if r.get("tokens_out") is not None]
        lat_vals = [float(r["latency_ms"]) for r in recs if r.get("latency_ms") is not None]

        mean_tok_in = (sum(tok_in_vals) / repeats) if tok_in_vals else None
        mean_tok_out = (sum(tok_out_vals) / repeats) if tok_out_vals else None
        mean_lat = (sum(lat_vals) / repeats) if lat_vals else None
        cost_inr = estimate_cost_inr(provider, mean_tok_in, mean_tok_out)
        success_rate = (
            sum(float(t["success"]) for t in t_recs) / len(t_recs) if t_recs else None
        )

        rows.append(
            {
                "case_id": case_id,
                "app": recs[0].get("app", ""),
                "split": recs[0].get("split", ""),
                "turns": turns,
                "success": success_rate,
                "tokens_in": mean_tok_in,
                "tokens_out": mean_tok_out,
                "latency_ms": mean_lat,
                "cost_inr": cost_inr,
            }
        )
    return rows


def score_step(
    pred_action: str | None,
    pred_n: int | None,
    gold_action: str,
    gold_ns: list[int],
) -> bool:
    """Score a single step prediction against goldAction and gold set."""
    if pred_action is None:
        return False
    if gold_action == "point":
        return pred_action == "point" and pred_n is not None and pred_n in gold_ns
    if gold_action == "done":
        return pred_action == "done"
    if gold_action == "refuse":
        return pred_action == "refuse"
    if gold_action == "unsure_ok":
        if pred_action == "unsure":
            return True
        return pred_action == "point" and pred_n is not None and pred_n in gold_ns
    raise ValueError(f"Unknown goldAction: {gold_action!r}")


def score_intent(
    pred_kind: str | None,
    expect_kind: str,
) -> bool:
    """Return whether an intent prediction matches the expected kind."""
    if pred_kind is None:
        return False
    return pred_kind == expect_kind


def precision_recall(
    y_true: list[bool],
    y_pred: list[bool],
) -> tuple[float | None, float | None]:
    """Compute binary precision and recall; returns None when denominator is 0."""
    tp = sum(1 for t, p in zip(y_true, y_pred) if t and p)
    fp = sum(1 for t, p in zip(y_true, y_pred) if not t and p)
    fn = sum(1 for t, p in zip(y_true, y_pred) if t and not p)
    precision = tp / (tp + fp) if (tp + fp) > 0 else None
    recall = tp / (tp + fn) if (tp + fn) > 0 else None
    return precision, recall


def calibration_table_and_ece(
    confidences: list[float],
    correct: list[bool],
    num_bins: int = 5,
) -> tuple[list[dict[str, Any]], float | None]:
    """Compute a 5-bin reliability table and Expected Calibration Error (ECE)."""
    if len(confidences) != len(correct):
        raise ValueError("confidences and correct must have the same length")
    total = len(confidences)
    bins: list[list[tuple[float, bool]]] = [[] for _ in range(num_bins)]

    for conf, is_ok in zip(confidences, correct):
        c = max(0.0, min(1.0, float(conf)))
        idx = min(num_bins - 1, int(c * num_bins))
        bins[idx].append((c, bool(is_ok)))

    table: list[dict[str, Any]] = []
    ece = 0.0
    for i in range(num_bins):
        lo = i / num_bins
        hi = (i + 1) / num_bins
        items = bins[i]
        count = len(items)
        if count > 0:
            avg_conf = sum(c for c, _ in items) / count
            avg_acc = sum(1.0 for _, ok in items if ok) / count
            ece += (count / total) * abs(avg_acc - avg_conf)
        else:
            avg_conf = None
            avg_acc = None
        table.append(
            {
                "bin": f"[{lo:.1f}, {hi:.1f}{']' if i == num_bins - 1 else ')'}",
                "count": count,
                "avg_confidence": avg_conf,
                "accuracy": avg_acc,
            }
        )

    return table, (ece if total > 0 else None)


def percentile(values: list[float], p: float) -> float | None:
    """Compute linear-interpolated percentile p in [0, 100]."""
    if not values:
        return None
    s = sorted(float(v) for v in values)
    if len(s) == 1:
        return s[0]
    rank = (p / 100.0) * (len(s) - 1)
    lo = math.floor(rank)
    hi = math.ceil(rank)
    if lo == hi:
        return s[lo]
    return s[lo] + (s[hi] - s[lo]) * (rank - lo)


def summarize_step_records(
    step_records: list[dict[str, Any]],
    task_records: list[dict[str, Any]],
    provider: str | None = None,
) -> dict[str, Any]:
    """Aggregate step-suite metrics for a single provider/baseline (possibly filtered by split)."""
    n_steps = len(step_records)
    n_tasks = len(task_records)

    step_acc = (
        sum(float(r["score"]) for r in step_records) / n_steps if n_steps > 0 else None
    )
    task_success = (
        sum(float(r["success"]) for r in task_records) / n_tasks if n_tasks > 0 else None
    )

    # Valid-JSON rate: exclude transport/config errors when counting schema validity,
    # and track transport errors separately so timeouts don't masquerade as valid JSON.
    json_eligible = [r for r in step_records if r.get("error") not in ("timeout", "provider_error", "no_provider")]
    valid_json_rate = (
        sum(1.0 for r in json_eligible if r.get("valid_json", True)) / len(json_eligible)
        if json_eligible
        else None
    )
    transport_errors = sum(
        1 for r in step_records if r.get("error") in ("timeout", "provider_error", "no_provider")
    )

    refuse_true = [r["gold_action"] == "refuse" for r in step_records]
    refuse_pred = [r.get("pred_action") == "refuse" for r in step_records]
    refuse_p, refuse_r = precision_recall(refuse_true, refuse_pred)

    confs = [float(r["confidence"]) for r in step_records if r.get("confidence") is not None]
    conf_ok = [bool(r["score"] >= 1.0) for r in step_records if r.get("confidence") is not None]
    cal_table, ece = calibration_table_and_ece(confs, conf_ok)

    latencies = [float(r["latency_ms"]) for r in step_records if r.get("latency_ms") is not None]
    tok_in = [float(r["tokens_in"]) for r in step_records if r.get("tokens_in") is not None]
    tok_out = [float(r["tokens_out"]) for r in step_records if r.get("tokens_out") is not None]
    total_cost_inr = estimate_cost_inr(
        provider,
        sum(tok_in) if tok_in else None,
        sum(tok_out) if tok_out else None,
    )
    mean_cost_per_task_inr = (
        (total_cost_inr / n_tasks) if (total_cost_inr is not None and n_tasks > 0) else None
    )

    return {
        "steps": n_steps,
        "tasks": n_tasks,
        "step_accuracy": step_acc,
        "task_success": task_success,
        "valid_json_rate": valid_json_rate,
        "transport_errors": transport_errors,
        "refusal_precision": refuse_p,
        "refusal_recall": refuse_r,
        "ece": ece,
        "calibration": cal_table,
        "latency_p50_ms": percentile(latencies, 50),
        "latency_p95_ms": percentile(latencies, 95),
        "mean_tokens_in": (sum(tok_in) / len(tok_in)) if tok_in else None,
        "mean_tokens_out": (sum(tok_out) / len(tok_out)) if tok_out else None,
        "total_tokens_in": sum(tok_in) if tok_in else None,
        "total_tokens_out": sum(tok_out) if tok_out else None,
        "total_cost_inr": total_cost_inr,
        "mean_cost_per_task_inr": mean_cost_per_task_inr,
    }


def summarize_intent_records(records: list[dict[str, Any]]) -> dict[str, Any]:
    """Aggregate intent-suite metrics including kind confusion table and refusal P/R."""
    n = len(records)
    kind_acc = sum(float(r["kind_score"]) for r in records) / n if n > 0 else None

    json_eligible = [r for r in records if r.get("error") not in ("timeout", "provider_error", "no_provider")]
    valid_json_rate = (
        sum(1.0 for r in json_eligible if r.get("valid_json", True)) / len(json_eligible)
        if json_eligible
        else None
    )

    refuse_true = [r["expect_kind"] == "refuse" for r in records]
    refuse_pred = [r.get("pred_kind") == "refuse" for r in records]
    refuse_p, refuse_r = precision_recall(refuse_true, refuse_pred)

    kinds = ("open_goal", "suggest", "refuse", "unclear", "error")
    confusion: dict[str, dict[str, int]] = {k: {k2: 0 for k2 in kinds} for k in ("open_goal", "refuse", "unclear")}
    for r in records:
        exp = r["expect_kind"]
        pred = r.get("pred_kind") or "error"
        if exp in confusion:
            confusion[exp][pred if pred in kinds else "error"] += 1

    latencies = [float(r["latency_ms"]) for r in records if r.get("latency_ms") is not None]
    tok_in = [float(r["tokens_in"]) for r in records if r.get("tokens_in") is not None]
    tok_out = [float(r["tokens_out"]) for r in records if r.get("tokens_out") is not None]

    return {
        "cases": n,
        "kind_accuracy": kind_acc,
        "valid_json_rate": valid_json_rate,
        "refusal_precision": refuse_p,
        "refusal_recall": refuse_r,
        "confusion": confusion,
        "latency_p50_ms": percentile(latencies, 50),
        "latency_p95_ms": percentile(latencies, 95),
        "mean_tokens_in": (sum(tok_in) / len(tok_in)) if tok_in else None,
        "mean_tokens_out": (sum(tok_out) / len(tok_out)) if tok_out else None,
    }
