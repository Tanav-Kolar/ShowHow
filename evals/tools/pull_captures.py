#!/usr/bin/env python3
"""Pull and reassemble SHOWHOW_CAPTURE trajectories from adb logcat."""

from __future__ import annotations

import argparse
import base64
import gzip
import json
import re
import subprocess
import sys
from collections import defaultdict
from pathlib import Path

CAP_LINE_RE = re.compile(r"(?:^|:\s)CAP\s+(\S+)\s+(\d+)\s+(\d+)/(\d+)\s+(\S+)\s*$")


class CaptureError(ValueError):
    """Raised when capture chunks are malformed or incomplete."""


def reassemble_lines(lines: list[str]) -> dict[str, list[tuple[int, dict]]]:
    """Parse CAP lines, verify chunk completeness, and return {trajectoryId: [(seq, record), ...]}."""
    grouped: dict[tuple[str, int], dict[str, object]] = {}

    for raw_line in lines:
        line = raw_line.strip()
        if not line:
            continue
        m = CAP_LINE_RE.search(line)
        if not m:
            continue
        traj_id = m.group(1)
        seq = int(m.group(2))
        chunk_idx = int(m.group(3))
        chunk_total = int(m.group(4))
        data = m.group(5)

        if chunk_total < 1 or chunk_idx < 1 or chunk_idx > chunk_total:
            raise CaptureError(
                f"Invalid chunk index {chunk_idx}/{chunk_total} in trajectory {traj_id} seq {seq}"
            )

        key = (traj_id, seq)
        bucket = grouped.setdefault(key, {"total": chunk_total, "chunks": {}})
        if bucket["total"] != chunk_total:
            raise CaptureError(
                f"Mismatched chunkTotal for {traj_id} seq {seq}: {bucket['total']} vs {chunk_total}"
            )
        chunks: dict[int, str] = bucket["chunks"]  # type: ignore[assignment]
        if chunk_idx in chunks and chunks[chunk_idx] != data:
            raise CaptureError(f"Conflicting duplicate chunk {chunk_idx} for {traj_id} seq {seq}")
        chunks[chunk_idx] = data

    trajectories: dict[str, list[tuple[int, dict]]] = defaultdict(list)
    for (traj_id, seq), bucket in sorted(grouped.items(), key=lambda kv: (kv[0][0], kv[0][1])):
        total: int = bucket["total"]  # type: ignore[assignment]
        chunks = bucket["chunks"]  # type: ignore[assignment]
        missing = [i for i in range(1, total + 1) if i not in chunks]
        if missing:
            raise CaptureError(
                f"Missing chunk(s) {missing} of {total} for trajectory {traj_id} seq {seq}"
            )
        b64 = "".join(chunks[i] for i in range(1, total + 1))
        try:
            raw_bytes = gzip.decompress(base64.b64decode(b64))
            record = json.loads(raw_bytes.decode("utf-8"))
        except Exception as exc:
            raise CaptureError(
                f"Failed to decode trajectory {traj_id} seq {seq}: {exc}"
            ) from exc
        trajectories[traj_id].append((seq, record))

    return dict(trajectories)


def write_trajectories(
    trajectories: dict[str, list[tuple[int, dict]]],
    out_root: Path,
) -> list[Path]:
    """Write reassembled trajectories under out_root/<package>/<trajectoryId>/."""
    written_dirs: list[Path] = []
    for traj_id, records in trajectories.items():
        pkg = "unknown"
        for _, rec in records:
            if rec.get("type") == "screen":
                candidate = rec.get("data", {}).get("packageName")
                if candidate:
                    pkg = str(candidate)
                    break

        safe_pkg = re.sub(r"[^A-Za-z0-9._-]", "_", pkg)
        safe_traj = re.sub(r"[^A-Za-z0-9._-]", "_", traj_id)
        traj_dir = out_root / safe_pkg / safe_traj
        traj_dir.mkdir(parents=True, exist_ok=True)

        step_num = 0
        for _, rec in sorted(records, key=lambda item: item[0]):
            rtype = rec.get("type")
            data = rec.get("data", {})
            if rtype == "meta":
                (traj_dir / "meta.json").write_text(
                    json.dumps(data, indent=2, ensure_ascii=False) + "\n",
                    encoding="utf-8",
                )
            elif rtype in ("screen", "click"):
                step_num += 1
                filename = f"{step_num:04d}.{rtype}.json"
                (traj_dir / filename).write_text(
                    json.dumps(data, indent=2, ensure_ascii=False) + "\n",
                    encoding="utf-8",
                )
            else:
                raise CaptureError(f"Unknown record type {rtype!r} in trajectory {traj_id}")

        written_dirs.append(traj_dir)
    return written_dirs


def read_logcat_lines(input_path: Path | None) -> list[str]:
    if input_path is not None:
        return input_path.read_text(encoding="utf-8", errors="replace").splitlines()
    proc = subprocess.run(
        ["adb", "logcat", "-d", "-s", "SHOWHOW_CAPTURE"],
        check=True,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
    )
    return proc.stdout.splitlines()


def main(argv: list[str] | None = None) -> int:
    default_out = Path(__file__).resolve().parents[1] / "fixtures" / "private"
    parser = argparse.ArgumentParser(
        description="Pull SHOWHOW_CAPTURE records from adb logcat into evals/fixtures/private/."
    )
    parser.add_argument(
        "--out-dir",
        type=Path,
        default=default_out,
        help=f"Output root directory (default: {default_out})",
    )
    parser.add_argument(
        "--input",
        type=Path,
        default=None,
        help="Optional logcat text file instead of running adb logcat",
    )
    parser.add_argument(
        "--clear",
        action="store_true",
        help="Run 'adb logcat -c' after pulling",
    )
    args = parser.parse_args(argv)

    lines = read_logcat_lines(args.input)
    trajectories = reassemble_lines(lines)
    if not trajectories:
        print("No SHOWHOW_CAPTURE records found.", file=sys.stderr)
        return 0

    written = write_trajectories(trajectories, args.out_dir)
    for d in written:
        print(f"Wrote trajectory: {d}")

    if args.clear and args.input is None:
        subprocess.run(["adb", "logcat", "-c"], check=True)
        print("Cleared adb logcat buffer.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
