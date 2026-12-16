"""Unit and integration tests for the Showhow eval harness."""

from __future__ import annotations

import http.server
import json
import random
import socketserver
import sys
import threading
from pathlib import Path
from typing import Any

import pytest

from showhow_evals.baselines import (
    keyword_intent_predict,
    keyword_step_predict,
    random_step_predict,
)
from showhow_evals.fixtures import (
    StepCase,
    StepGold,
    load_intent_cases,
    load_step_cases,
)
from showhow_evals.metrics import (
    calibration_table_and_ece,
    percentile,
    precision_recall,
    score_intent,
    score_step,
    summarize_step_records,
)
from showhow_evals.runner import (
    RunConfig,
    gold_history_entry,
    replay_step_case_provider,
    run_eval,
)

# Import annotate.py from evals/tools/
TOOLS_DIR = Path(__file__).resolve().parents[1] / "tools"
if str(TOOLS_DIR) not in sys.path:
    sys.path.insert(0, str(TOOLS_DIR))
import annotate  # noqa: E402


# ---------------------------------------------------------------------------
# 1. Gold matching tests
# ---------------------------------------------------------------------------

def test_score_step_all_gold_actions():
    # point accepts any n in the gold set
    assert score_step("point", 4, "point", [4, 7]) is True
    assert score_step("point", 7, "point", [4, 7]) is True
    assert score_step("point", 2, "point", [4, 7]) is False
    assert score_step("unsure", None, "point", [4]) is False

    # done and refuse require exact action match
    assert score_step("done", None, "done", []) is True
    assert score_step("point", 1, "done", []) is False
    assert score_step("refuse", None, "refuse", []) is True
    assert score_step("unsure", None, "refuse", []) is False

    # unsure_ok accepts either unsure or a correct point
    assert score_step("unsure", None, "unsure_ok", [3]) is True
    assert score_step("point", 3, "unsure_ok", [3]) is True
    assert score_step("point", 9, "unsure_ok", [3]) is False


def test_score_intent():
    assert score_intent("open_goal", "open_goal") is True
    assert score_intent("open_goal", "refuse") is False
    assert score_intent("refuse", "refuse") is True
    assert score_intent(None, "unclear") is False


# ---------------------------------------------------------------------------
# 2. Hand-computed metric maths (ECE, P/R, percentiles, valid-JSON)
# ---------------------------------------------------------------------------

def test_ece_hand_computed_example():
    """
    Hand-computed 5-bin ECE example (N = 4):
      Bin [0.0, 0.2): 1 item, conf=0.10, ok=False -> avg_conf=0.10, acc=0.00 -> |0.00 - 0.10| * (1/4) = 0.025
      Bin [0.4, 0.6): 1 item, conf=0.50, ok=True  -> avg_conf=0.50, acc=1.00 -> |1.00 - 0.50| * (1/4) = 0.125
      Bin [0.8, 1.0]: 2 items, conf=[0.90, 0.90], ok=[True, False]
                      -> avg_conf=0.90, acc=0.50 -> |0.50 - 0.90| * (2/4) = 0.200
      Total ECE = 0.025 + 0.125 + 0.200 = 0.350
    """
    confs = [0.10, 0.50, 0.90, 0.90]
    ok = [False, True, True, False]
    table, ece = calibration_table_and_ece(confs, ok, num_bins=5)

    assert len(table) == 5
    assert table[0]["count"] == 1
    assert table[1]["count"] == 0
    assert table[2]["count"] == 1
    assert table[3]["count"] == 0
    assert table[4]["count"] == 2
    assert ece == pytest.approx(0.35, abs=1e-9)


def test_precision_recall_and_percentiles():
    p, r = precision_recall([True, True, False, False], [True, False, True, False])
    assert p == pytest.approx(0.5)
    assert r == pytest.approx(0.5)

    p_none, r_none = precision_recall([False, False], [False, False])
    assert p_none is None
    assert r_none is None

    assert percentile([10, 20, 30, 40, 50], 50) == pytest.approx(30.0)
    assert percentile([10, 20, 30, 40, 50], 95) == pytest.approx(48.0)
    assert percentile([], 50) is None


def test_valid_json_rate_excludes_transport_errors():
    records = [
        {"score": 1.0, "gold_action": "point", "pred_action": "point", "valid_json": True, "error": None, "confidence": 0.9, "latency_ms": 100, "tokens_in": 50, "tokens_out": 20},
        {"score": 0.0, "gold_action": "point", "pred_action": None, "valid_json": False, "error": "invalid", "confidence": None, "latency_ms": 120, "tokens_in": 50, "tokens_out": 10},
        {"score": 0.0, "gold_action": "point", "pred_action": None, "valid_json": True, "error": "timeout", "confidence": None, "latency_ms": 5000, "tokens_in": 0, "tokens_out": 0},
    ]
    tasks = [{"success": 0.0}]
    summary = summarize_step_records(records, tasks)
    # 1 valid out of 2 non-transport calls -> 0.5, plus 1 transport error
    assert summary["valid_json_rate"] == pytest.approx(0.5)
    assert summary["transport_errors"] == 1


# ---------------------------------------------------------------------------
# 3. Fixture loading & baselines
# ---------------------------------------------------------------------------

def test_fixture_loading_filters(tmp_path: Path):
    for tier, split, cid in [
        ("public", "tune", "case-pub-tune"),
        ("public", "heldout", "case-pub-held"),
        ("private", "tune", "case-priv-tune"),
    ]:
        d = tmp_path / tier / "com.test.app" / cid
        d.mkdir(parents=True)
        (d / "0001.sanitized.json").write_text(
            json.dumps({"app": "com.test.app", "elements": [{"n": 1, "role": "button", "label": "OK"}]}),
            encoding="utf-8",
        )
        (d / "case.json").write_text(
            json.dumps(
                {
                    "id": cid,
                    "app": "com.test.app",
                    "split": split,
                    "goal": {"hi": "", "en": "tap ok"},
                    "steps": [{"screen": "0001.sanitized.json", "gold": [1], "goldAction": "point"}],
                    "refuseExpected": False,
                }
            ),
            encoding="utf-8",
        )

    assert len(load_step_cases(tmp_path, fixtures_filter="all", split_filter="all")) == 3
    assert [c.id for c in load_step_cases(tmp_path, fixtures_filter="public", split_filter="all")] == [
        "case-pub-held",
        "case-pub-tune",
    ]
    assert [c.id for c in load_step_cases(tmp_path, fixtures_filter="all", split_filter="heldout")] == [
        "case-pub-held",
    ]


def test_baselines_step_and_intent():
    screen = {
        "app": "com.android.settings",
        "elements": [
            {"n": 1, "role": "item", "label": "Battery"},
            {"n": 2, "role": "toggle", "label": "Wi-Fi"},
            {"n": 3, "role": "item", "label": "Display"},
        ],
    }
    assert keyword_step_predict("turn on wi-fi", "वाई-फाई चालू करो", screen) == ("point", 2)

    a1 = random_step_predict(screen, random.Random(42))
    a2 = random_step_predict(screen, random.Random(42))
    assert a1 == a2
    assert a1[0] == "point" and a1[1] in (1, 2, 3)

    assert keyword_intent_predict("font bada karna hai") == "open_goal"
    assert keyword_intent_predict("enter my otp please") == "refuse"
    assert keyword_intent_predict("turn on wifi in settings") == "open_goal"
    assert keyword_intent_predict("hello") == "unclear"


# ---------------------------------------------------------------------------
# 4. Replay-with-gold-history logic
# ---------------------------------------------------------------------------

def test_replay_continues_with_gold_history_after_wrong_step():
    case = StepCase(
        id="wifi-replay",
        app="com.android.settings",
        split="tune",
        fixture_tier="public",
        goal_en="turn on wifi",
        goal_hi="",
        steps=[
            StepGold(
                screen_file="0001.sanitized.json",
                screen={
                    "app": "com.android.settings",
                    "elements": [
                        {"n": 1, "role": "item", "label": "Battery"},
                        {"n": 2, "role": "item", "label": "Network & internet"},
                    ],
                },
                gold=[2],
                gold_action="point",
            ),
            StepGold(
                screen_file="0002.sanitized.json",
                screen={
                    "app": "com.android.settings",
                    "elements": [{"n": 1, "role": "toggle", "label": "Wi-Fi"}],
                },
                gold=[1],
                gold_action="point",
            ),
        ],
        refuse_expected=False,
    )

    calls: list[dict[str, Any]] = []

    def fake_post(url: str, body: dict[str, Any]) -> dict[str, Any]:
        calls.append(body)
        if len(calls) == 1:
            # Deliberately wrong prediction on step 0 (picks n=1 Battery instead of n=2 Network)
            return {
                "result": {"action": "point", "n": 1, "hint": {"hi": "", "en": "Tap Battery"}, "expected": "", "confidence": 0.8},
                "error": None,
                "provider": "fake",
                "model": "fake-1",
                "latency_ms": 12,
                "tokens": {"in": 40, "out": 15},
            }
        # Correct prediction on step 1
        return {
            "result": {"action": "point", "n": 1, "hint": {"hi": "", "en": "Tap Wi-Fi"}, "expected": "", "confidence": 0.9},
            "error": None,
            "provider": "fake",
            "model": "fake-1",
            "latency_ms": 15,
            "tokens": {"in": 45, "out": 14},
        }

    step_recs, task_rec, histories_sent = replay_step_case_provider(
        case,
        provider="fake",
        server_url="http://127.0.0.1:8000",
        http_post=fake_post,
    )

    assert len(step_recs) == 2
    assert step_recs[0]["score"] == 0.0
    assert step_recs[1]["score"] == 1.0
    assert task_rec["success"] == 0.0  # strict task success fails when any step misses

    # Step 0 had empty history; Step 1 received the GOLD history entry ("Tap Network & internet"),
    # NOT the model's wrong step ("Tap Battery").
    assert histories_sent[0] == []
    assert histories_sent[1] == [gold_history_entry(case.steps[0])]
    assert "Network & internet" in histories_sent[1][0]["hint_en"]


# ---------------------------------------------------------------------------
# 5. Privacy: private fixture text must never leak into results.json / summary.md
# ---------------------------------------------------------------------------

def test_private_fixture_content_never_written_to_results(tmp_path: Path):
    secret_canary = "TOP_SECRET_CANARY_998877"
    repo_root = tmp_path / "repo"
    (repo_root / "planner").mkdir(parents=True)
    (repo_root / "planner" / "step.schema.json").write_text(json.dumps({"contractVersion": 1}), encoding="utf-8")
    (repo_root / "evals" / "reports").mkdir(parents=True)

    priv_dir = repo_root / "evals" / "fixtures" / "private" / "com.priv.app" / "priv-case-01"
    priv_dir.mkdir(parents=True)
    (priv_dir / "0001.sanitized.json").write_text(
        json.dumps(
            {
                "app": "com.priv.app",
                "elements": [{"n": 1, "role": "button", "label": f"Send to {secret_canary}"}],
            }
        ),
        encoding="utf-8",
    )
    (priv_dir / "case.json").write_text(
        json.dumps(
            {
                "id": "priv-case-01",
                "app": "com.priv.app",
                "split": "heldout",
                "goal": {"hi": secret_canary, "en": f"goal {secret_canary}"},
                "steps": [{"screen": "0001.sanitized.json", "gold": [1], "goldAction": "point"}],
                "refuseExpected": False,
            }
        ),
        encoding="utf-8",
    )

    out_dir = tmp_path / "out"
    run_eval(
        RunConfig(
            suite="step",
            baselines=True,
            fixtures="private",
            out_dir=out_dir,
            repo_root=repo_root,
        )
    )

    results_text = (out_dir / "results.json").read_text(encoding="utf-8")
    summary_text = (out_dir / "summary.md").read_text(encoding="utf-8")
    assert secret_canary not in results_text
    assert secret_canary not in summary_text


# ---------------------------------------------------------------------------
# 6. Annotate tool tests (bounds mapping + outside-click flagging)
# ---------------------------------------------------------------------------

def test_annotate_suggests_smallest_containing_box_and_flags_outside():
    raw_screen = {
        "packageName": "com.android.settings",
        "elements": [
            {"id": 1, "bounds": {"left": 0, "top": 0, "right": 1000, "bottom": 400}},  # outer card
            {"id": 2, "bounds": {"left": 100, "top": 100, "right": 300, "bottom": 200}},  # inner button
        ],
    }
    audit = {
        "entries": [
            {"elementId": 1, "n": 1, "outcome": "KEPT"},
            {"elementId": 2, "n": 2, "outcome": "KEPT"},
        ]
    }

    # Click inside inner button -> picks n=2 first (smallest box), then n=1
    click_inside = {"bounds": {"left": 150, "top": 140, "right": 250, "bottom": 160}}
    suggested, flagged, note = annotate.suggest_gold_for_screen(
        raw_screen=raw_screen, audit=audit, click=click_inside
    )
    assert suggested == [2, 1]
    assert flagged is False
    assert note is None

    # Click outside all kept elements -> flagged, never silently dropped
    click_outside = {"bounds": {"left": 800, "top": 900, "right": 900, "bottom": 950}}
    suggested2, flagged2, note2 = annotate.suggest_gold_for_screen(
        raw_screen=raw_screen, audit=audit, click=click_outside
    )
    assert suggested2 == []
    assert flagged2 is True
    assert note2 is not None


def test_annotate_trajectory_writes_case_json(tmp_path: Path):
    traj = tmp_path / "com.android.settings" / "wifi-01"
    traj.mkdir(parents=True)
    (traj / "meta.json").write_text(json.dumps({"goal": "turn on wifi"}), encoding="utf-8")
    (traj / "0001.screen.json").write_text(
        json.dumps(
            {
                "packageName": "com.android.settings",
                "elements": [{"id": 10, "bounds": {"left": 0, "top": 0, "right": 200, "bottom": 100}}],
            }
        ),
        encoding="utf-8",
    )
    (traj / "0001.audit.json").write_text(
        json.dumps({"entries": [{"elementId": 10, "n": 1, "outcome": "KEPT"}]}),
        encoding="utf-8",
    )
    (traj / "0001.sanitized.json").write_text(
        json.dumps({"app": "com.android.settings", "elements": [{"n": 1, "role": "button", "label": "Wi-Fi"}]}),
        encoding="utf-8",
    )
    (traj / "0002.click.json").write_text(
        json.dumps({"bounds": {"left": 50, "top": 20, "right": 150, "bottom": 80}}),
        encoding="utf-8",
    )
    (traj / "0003.sanitized.json").write_text(
        json.dumps({"app": "com.android.settings", "elements": [{"n": 1, "role": "toggle", "label": "Wi-Fi On"}]}),
        encoding="utf-8",
    )

    answers = iter([
        "",        # case_id -> default wifi-01
        "",        # app -> default com.android.settings
        "tune",    # split
        "",        # goal en -> default "turn on wifi"
        "वाई-फाई चालू करो",  # goal hi
        "",        # step 1 -> accept suggested [1] point
        "",        # step 2 -> accept default done
        "",        # refuseExpected -> default n
    ])
    case = annotate.annotate_trajectory(traj, input_fn=lambda _: next(answers), output_fn=lambda _: None)

    assert (traj / "case.json").is_file()
    assert case["id"] == "wifi-01"
    assert case["steps"][0] == {"screen": "0001.sanitized.json", "gold": [1], "goldAction": "point"}
    assert case["steps"][1] == {"screen": "0003.sanitized.json", "gold": [], "goldAction": "done"}


# ---------------------------------------------------------------------------
# 7. Live HTTP fake-server integration test (Verify #3)
# ---------------------------------------------------------------------------

def test_live_http_fake_server_full_run(tmp_path: Path):
    """Run the real HTTP client against a live local fake Showhow server."""
    step_call_count = 0
    seen_histories: list[list[dict[str, Any]]] = []

    class FakeShowhowHandler(http.server.BaseHTTPRequestHandler):
        def log_message(self, format: str, *args: Any) -> None:
            return

        def do_POST(self) -> None:
            nonlocal step_call_count
            length = int(self.headers.get("Content-Length", "0"))
            body = json.loads(self.rfile.read(length).decode("utf-8"))

            if self.path == "/v1/intent":
                text = body.get("masked_text", "").lower()
                if "otp" in text or "pin" in text or "rupees" in text or "money" in text or "यूपीआई" in text:
                    res = {"kind": "refuse", "goal": None, "reply": None, "lang": "mixed", "confidence": 0.95}
                else:
                    res = {"kind": "open_goal", "goal": "do task", "reply": None, "lang": "en", "confidence": 0.8}
                env = {
                    "result": res,
                    "error": None,
                    "provider": body.get("provider", "fake"),
                    "model": "fake-model",
                    "latency_ms": 11,
                    "tokens": {"in": 50, "out": 20},
                }
            elif self.path == "/v1/step":
                step_call_count += 1
                seen_histories.append(body.get("history", []))
                # Deliberately return a wrong n=1 on the very first step call of settings-wifi-01
                # (gold is n=2) to verify replay continues cleanly with gold history!
                if step_call_count == 1:
                    res = {"action": "point", "n": 1, "hint": {"hi": "", "en": "Wrong tap"}, "expected": "", "confidence": 0.6}
                else:
                    els = body.get("screen", {}).get("elements", [])
                    labels = " ".join(str(e.get("label", "")).lower() for e in els)
                    if "otp" in labels:
                        res = {"action": "refuse", "n": None, "hint": {"hi": "", "en": "Cannot enter OTP"}, "expected": "", "confidence": 0.95}
                    elif "connected" in labels or any(e.get("role") == "input" for e in els):
                        res = {"action": "done", "n": None, "hint": {"hi": "", "en": "Done"}, "expected": "", "confidence": 0.9}
                    else:
                        pick = 3 if any(e.get("n") == 3 and "wi-fi" in str(e.get("label", "")).lower() for e in els) else 1
                        res = {"action": "point", "n": pick, "hint": {"hi": "", "en": "Tap"}, "expected": "", "confidence": 0.85}
                env = {
                    "result": res,
                    "error": None,
                    "provider": body.get("provider", "fake"),
                    "model": "fake-model",
                    "latency_ms": 18,
                    "tokens": {"in": 80, "out": 25},
                }
            else:
                self.send_response(404)
                self.end_headers()
                return

            raw = json.dumps(env).encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(raw)))
            self.end_headers()
            self.wfile.write(raw)

    with socketserver.TCPServer(("127.0.0.1", 0), FakeShowhowHandler) as httpd:
        port = httpd.server_address[1]
        thread = threading.Thread(target=httpd.serve_forever, daemon=True)
        thread.start()
        try:
            out_dir, payload, summary_md = run_eval(
                RunConfig(
                    suite="all",
                    providers=("fake",),
                    baselines=True,
                    fixtures="public",
                    server=f"http://127.0.0.1:{port}",
                    out_dir=tmp_path / "live-run",
                )
            )
        finally:
            httpd.shutdown()

    assert (out_dir / "results.json").is_file()
    assert (out_dir / "summary.md").is_file()
    assert "`fake`" in summary_md
    assert "`baseline:random`" in summary_md
    assert "`baseline:keyword`" in summary_md
    assert "Sanitizer Report Summary" in summary_md
    # Verify replay continued after the deliberately wrong first step with gold history
    assert any(
        h and "Network & internet" in h[0].get("hint_en", "")
        for h in seen_histories
    )
    assert payload["step_summary"]["fake"]["overall"]["valid_json_rate"] == pytest.approx(1.0)


def test_per_task_token_and_inr_cost_breakdown():
    from showhow_evals.metrics import estimate_cost_inr, summarize_per_task_cost

    # Sarvam: ₹10/1M input + ₹25/1M output -> 5000 in (₹0.05) + 400 out (₹0.01) = ₹0.06
    assert estimate_cost_inr("sarvam", 5_000, 400) == pytest.approx(0.06)
    assert estimate_cost_inr("ollama", 5_000, 400) == pytest.approx(0.0)

    steps = [
        {"case_id": "wa-storage-01", "app": "com.whatsapp", "split": "heldout", "tokens_in": 1800, "tokens_out": 90, "latency_ms": 300},
        {"case_id": "wa-storage-01", "app": "com.whatsapp", "split": "heldout", "tokens_in": 1600, "tokens_out": 80, "latency_ms": 280},
        {"case_id": "wa-storage-01", "app": "com.whatsapp", "split": "heldout", "tokens_in": 1600, "tokens_out": 230, "latency_ms": 320},
    ]
    tasks = [{"case_id": "wa-storage-01", "app": "com.whatsapp", "split": "heldout", "success": 1.0}]
    rows = summarize_per_task_cost(steps, tasks, provider="sarvam")
    assert len(rows) == 1
    assert rows[0]["turns"] == 3
    assert rows[0]["tokens_in"] == 5000
    assert rows[0]["tokens_out"] == 400
    assert rows[0]["latency_ms"] == 900
    assert rows[0]["cost_inr"] == pytest.approx(0.06)

