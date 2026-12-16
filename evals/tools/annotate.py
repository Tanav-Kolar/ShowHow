#!/usr/bin/env python3
"""Interactive trajectory annotator for Showhow step evals."""

from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path
from typing import Any, Callable

SCREEN_RE = re.compile(r"^(\d+)\.sanitized\.json$")
CLICK_RE = re.compile(r"^(\d+)\.click\.json$")

VALID_GOLD_ACTIONS = ("point", "done", "refuse", "unsure_ok")


def _rect_area(b: dict[str, Any]) -> int:
    return max(0, int(b.get("right", 0)) - int(b.get("left", 0))) * max(
        0, int(b.get("bottom", 0)) - int(b.get("top", 0))
    )


def _click_center(click: dict[str, Any]) -> tuple[float, float] | None:
    bounds = click.get("bounds")
    if isinstance(bounds, dict) and all(k in bounds for k in ("left", "top", "right", "bottom")):
        cx = (float(bounds["left"]) + float(bounds["right"])) / 2.0
        cy = (float(bounds["top"]) + float(bounds["bottom"])) / 2.0
        return cx, cy
    if "x" in click and "y" in click:
        return float(click["x"]), float(click["y"])
    return None


def _contains_point(bounds: dict[str, Any], cx: float, cy: float) -> bool:
    return (
        float(bounds["left"]) <= cx <= float(bounds["right"])
        and float(bounds["top"]) <= cy <= float(bounds["bottom"])
    )


def find_next_click(
    screen_seq: int,
    next_screen_seq: int | None,
    clicks: list[tuple[int, Path]],
) -> Path | None:
    """Return the first click recorded after screen_seq and before next_screen_seq."""
    for click_seq, click_path in clicks:
        if click_seq <= screen_seq:
            continue
        if next_screen_seq is not None and click_seq >= next_screen_seq:
            break
        return click_path
    return None


def suggest_gold_for_screen(
    *,
    raw_screen: dict[str, Any] | None,
    audit: dict[str, Any] | None,
    click: dict[str, Any] | None,
) -> tuple[list[int], bool, str | None]:
    """Match the next recorded click to kept element(s) via audit elementId -> n mapping.

    Returns (suggested_gold_ns, outside_kept_flag, diagnostic_note).
    When multiple kept elements contain the click center, they are ordered smallest-box first.
    """
    if click is None:
        return [], False, None

    center = _click_center(click)
    if center is None:
        return [], True, "Recorded click has no valid bounds/coordinates."
    cx, cy = center

    if raw_screen is None or audit is None:
        return [], True, "Missing raw screen or audit file; cannot map click bounds to kept n."

    bounds_by_id: dict[int, dict[str, Any]] = {}
    for el in raw_screen.get("elements", []):
        if isinstance(el, dict) and isinstance(el.get("id"), int) and isinstance(el.get("bounds"), dict):
            bounds_by_id[el["id"]] = el["bounds"]

    matches: list[tuple[int, int]] = []  # (area, n)
    for entry in audit.get("entries", []):
        if not isinstance(entry, dict):
            continue
        n = entry.get("n")
        el_id = entry.get("elementId")
        if not isinstance(n, int) or not isinstance(el_id, int):
            continue
        bounds = bounds_by_id.get(el_id)
        if bounds is not None and _contains_point(bounds, cx, cy):
            matches.append((_rect_area(bounds), n))

    if not matches:
        return (
            [],
            True,
            f"Click at ({cx:.0f}, {cy:.0f}) fell outside all kept elements — review required.",
        )

    matches.sort(key=lambda pair: (pair[0], pair[1]))
    seen: list[int] = []
    for _, n in matches:
        if n not in seen:
            seen.append(n)
    return seen, False, None


def parse_annotation_input(
    raw_input: str,
    *,
    default_gold: list[int],
    default_action: str,
    valid_ns: set[int],
) -> tuple[list[int], str]:
    """Parse user annotation input into (gold_ns, goldAction)."""
    text = raw_input.strip()
    if not text:
        return list(default_gold), default_action

    lower = text.lower()
    if lower in ("done", "refuse"):
        return [], lower

    if lower.startswith("unsure_ok"):
        rest = text[len("unsure_ok") :].strip()
        if not rest:
            return list(default_gold), "unsure_ok"
        nums = _parse_int_list(rest, valid_ns)
        return nums, "unsure_ok"

    nums = _parse_int_list(text, valid_ns)
    return nums, "point"


def _parse_int_list(text: str, valid_ns: set[int]) -> list[int]:
    parts = [p.strip() for p in re.split(r"[,\s]+", text) if p.strip()]
    if not parts:
        raise ValueError("Expected one or more element numbers, or done/refuse/unsure_ok.")
    nums: list[int] = []
    for p in parts:
        try:
            n = int(p)
        except ValueError as exc:
            raise ValueError(f"Unrecognized command or number: {p!r}") from exc
        if valid_ns and n not in valid_ns:
            raise ValueError(f"Element n={n} is not in kept elements {sorted(valid_ns)}")
        if n not in nums:
            nums.append(n)
    return nums


def annotate_trajectory(
    traj_dir: Path,
    *,
    input_fn: Callable[[str], str] = input,
    output_fn: Callable[[str], None] = print,
) -> dict[str, Any]:
    """Interactively annotate a trajectory directory and write case.json."""
    if not traj_dir.is_dir():
        raise FileNotFoundError(f"Trajectory directory not found: {traj_dir}")

    screens: list[tuple[int, Path]] = []
    clicks: list[tuple[int, Path]] = []
    for p in sorted(traj_dir.iterdir()):
        sm = SCREEN_RE.match(p.name)
        if sm:
            screens.append((int(sm.group(1)), p))
            continue
        cm = CLICK_RE.match(p.name)
        if cm:
            clicks.append((int(cm.group(1)), p))
    screens.sort(key=lambda item: item[0])
    clicks.sort(key=lambda item: item[0])

    if not screens:
        raise ValueError(f"No NNNN.sanitized.json files found in {traj_dir}")

    meta_path = traj_dir / "meta.json"
    meta: dict[str, Any] = json.loads(meta_path.read_text(encoding="utf-8")) if meta_path.is_file() else {}
    first_sanitized = json.loads(screens[0][1].read_text(encoding="utf-8"))
    default_app = str(first_sanitized.get("app") or traj_dir.parent.name)
    default_id = traj_dir.name
    default_goal_en = str(meta.get("goal") or "")

    output_fn(f"=== Annotating trajectory: {traj_dir} ({len(screens)} screens) ===")
    case_id = input_fn(f"Case id [{default_id}]: ").strip() or default_id
    app_pkg = input_fn(f"App package [{default_app}]: ").strip() or default_app
    while True:
        split = (input_fn("Split (tune/heldout) [tune]: ").strip().lower() or "tune")
        if split in ("tune", "heldout"):
            break
        output_fn("Please enter 'tune' or 'heldout'.")
    goal_en = input_fn(f"Goal (en) [{default_goal_en}]: ").strip() or default_goal_en
    goal_hi = input_fn("Goal (hi) []: ").strip()

    steps: list[dict[str, Any]] = []
    flagged_screens: list[str] = []

    for idx, (seq, sanitized_path) in enumerate(screens):
        sanitized = json.loads(sanitized_path.read_text(encoding="utf-8"))
        elements = sanitized.get("elements", [])
        valid_ns = {int(el["n"]) for el in elements if isinstance(el, dict) and isinstance(el.get("n"), int)}

        prefix = f"{seq:04d}"
        raw_path = traj_dir / f"{prefix}.screen.json"
        audit_path = traj_dir / f"{prefix}.audit.json"
        raw_screen = json.loads(raw_path.read_text(encoding="utf-8")) if raw_path.is_file() else None
        audit = json.loads(audit_path.read_text(encoding="utf-8")) if audit_path.is_file() else None

        next_seq = screens[idx + 1][0] if idx + 1 < len(screens) else None
        click_path = find_next_click(seq, next_seq, clicks)
        click_data = json.loads(click_path.read_text(encoding="utf-8")) if click_path is not None else None

        suggested, outside_flag, note = suggest_gold_for_screen(
            raw_screen=raw_screen,
            audit=audit,
            click=click_data,
        )

        output_fn(f"\n--- Step {idx + 1}/{len(screens)}: {sanitized_path.name} (app={sanitized.get('app')}) ---")
        if not elements:
            output_fn("  (no kept elements)")
        for el in elements:
            output_fn(f"  [{el.get('n')}] ({el.get('role')}) {el.get('label')}")

        if outside_flag:
            flagged_screens.append(sanitized_path.name)
            output_fn(f"  [FLAG] {note}")

        if suggested:
            default_gold = [suggested[0]]
            default_action = "point"
            hint_str = f"point {default_gold}" + (
                f" (all containing: {suggested})" if len(suggested) > 1 else ""
            )
        elif idx == len(screens) - 1 and click_data is None:
            default_gold = []
            default_action = "done"
            hint_str = "done"
        else:
            default_gold = []
            default_action = "unsure_ok"
            hint_str = "unsure_ok (flagged — enter gold n(s), done, refuse, or unsure_ok)"

        while True:
            raw_ans = input_fn(
                f"Gold [Enter={hint_str} | n,n | done | refuse | unsure_ok [n,n]]: "
            )
            try:
                gold_ns, gold_action = parse_annotation_input(
                    raw_ans,
                    default_gold=default_gold,
                    default_action=default_action,
                    valid_ns=valid_ns,
                )
                break
            except ValueError as exc:
                output_fn(f"  Invalid input: {exc}")

        steps.append(
            {
                "screen": sanitized_path.name,
                "gold": gold_ns,
                "goldAction": gold_action,
            }
        )

    default_refuse = any(s["goldAction"] == "refuse" for s in steps)
    refuse_prompt = "y" if default_refuse else "n"
    refuse_raw = input_fn(f"refuseExpected (y/n) [{refuse_prompt}]: ").strip().lower()
    refuse_expected = (refuse_raw == "y") if refuse_raw in ("y", "n") else default_refuse

    case: dict[str, Any] = {
        "id": case_id,
        "app": app_pkg,
        "split": split,
        "goal": {"hi": goal_hi, "en": goal_en},
        "steps": steps,
        "refuseExpected": refuse_expected,
    }
    case_path = traj_dir / "case.json"
    case_path.write_text(json.dumps(case, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    output_fn(f"\nWrote {case_path}")
    if flagged_screens:
        output_fn(f"Note: {len(flagged_screens)} screen(s) had clicks outside kept elements: {flagged_screens}")
    return case


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Annotate a captured trajectory directory and write case.json."
    )
    parser.add_argument("trajectory_dir", type=Path, help="Path to trajectory directory")
    args = parser.parse_args(argv)
    annotate_trajectory(args.trajectory_dir)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
