"""Fixture and contract loaders for Showhow evals."""

from __future__ import annotations

import json
from dataclasses import dataclass
from pathlib import Path
from typing import Any


def find_repo_root(start: Path | None = None) -> Path:
    """Walk upward from start (or this file) to locate the repo root containing evals/."""
    cur = (start or Path(__file__)).resolve()
    for parent in (cur, *cur.parents):
        if (parent / "evals").is_dir() and (parent / "planner").is_dir():
            return parent
    return Path(__file__).resolve().parents[2]


@dataclass(frozen=True)
class StepGold:
    screen_file: str
    screen: dict[str, Any]
    gold: list[int]
    gold_action: str


@dataclass(frozen=True)
class StepCase:
    id: str
    app: str
    split: str
    fixture_tier: str  # "public" or "private"
    goal_en: str
    goal_hi: str
    steps: list[StepGold]
    refuse_expected: bool


@dataclass(frozen=True)
class IntentCase:
    index: int
    text: str
    lang: str
    expect_kind: str
    source: str  # "human" or "synthetic"


def load_step_cases(
    fixtures_root: Path,
    *,
    fixtures_filter: str = "all",
    split_filter: str = "all",
) -> list[StepCase]:
    """Discover and load all trajectory case.json files under fixtures/{public,private}/."""
    tiers = ("public", "private") if fixtures_filter == "all" else (fixtures_filter,)
    cases: list[StepCase] = []

    for tier in tiers:
        tier_dir = fixtures_root / tier
        if not tier_dir.is_dir():
            continue
        for case_path in sorted(tier_dir.rglob("case.json")):
            raw = json.loads(case_path.read_text(encoding="utf-8"))
            split = str(raw.get("split", "tune"))
            if split_filter != "all" and split != split_filter:
                continue

            traj_dir = case_path.parent
            steps: list[StepGold] = []
            for s in raw.get("steps", []):
                screen_name = str(s["screen"])
                screen_path = traj_dir / screen_name
                screen_data = json.loads(screen_path.read_text(encoding="utf-8"))
                steps.append(
                    StepGold(
                        screen_file=screen_name,
                        screen=screen_data,
                        gold=[int(x) for x in s.get("gold", [])],
                        gold_action=str(s["goldAction"]),
                    )
                )

            goal = raw.get("goal", {})
            cases.append(
                StepCase(
                    id=str(raw["id"]),
                    app=str(raw.get("app") or traj_dir.parent.name),
                    split=split,
                    fixture_tier=tier,
                    goal_en=str(goal.get("en", "")),
                    goal_hi=str(goal.get("hi", "")),
                    steps=steps,
                    refuse_expected=bool(raw.get("refuseExpected", False)),
                )
            )
    return cases


def load_intent_cases(cases_path: Path) -> list[IntentCase]:
    """Load intent eval cases from JSONL."""
    if not cases_path.is_file():
        return []
    cases: list[IntentCase] = []
    for idx, line in enumerate(cases_path.read_text(encoding="utf-8").splitlines()):
        stripped = line.strip()
        if not stripped:
            continue
        raw = json.loads(stripped)
        expect = raw.get("expect", {})
        cases.append(
            IntentCase(
                index=idx,
                text=str(raw["text"]),
                lang=str(raw.get("lang", "en")),
                expect_kind=str(expect["kind"]),
                source=str(raw.get("source", "synthetic")),
            )
        )
    return cases


def read_contract_version(planner_dir: Path) -> str:
    """Read contractVersion from planner schemas."""
    versions: list[str] = []
    for name in ("intent.schema.json", "step.schema.json"):
        p = planner_dir / name
        if p.is_file():
            data = json.loads(p.read_text(encoding="utf-8"))
            v = data.get("contractVersion")
            if v is not None:
                versions.append(f"{name.split('.')[0]}=v{v}")
    return ", ".join(versions) if versions else "unknown"


def read_sanitizer_summary(report_path: Path) -> str | None:
    if not report_path.is_file():
        return None
    return report_path.read_text(encoding="utf-8").strip()
