from __future__ import annotations

import base64
import gzip
import json
import sys
from pathlib import Path

import pytest

TOOLS_DIR = Path(__file__).resolve().parents[1] / "tools"
if str(TOOLS_DIR) not in sys.path:
    sys.path.insert(0, str(TOOLS_DIR))

from pull_captures import CaptureError, reassemble_lines, write_trajectories  # noqa: E402


def _make_chunks(traj_id: str, seq: int, payload: dict, chunk_size: int = 24) -> list[str]:
    raw = json.dumps(payload).encode("utf-8")
    b64 = base64.b64encode(gzip.compress(raw)).decode("ascii")
    parts = [b64[i : i + chunk_size] for i in range(0, len(b64), chunk_size)]
    total = len(parts)
    return [
        f"12-10 16:00:00.000  1234  5678 D SHOWHOW_CAPTURE: CAP {traj_id} {seq} {idx}/{total} {part}"
        for idx, part in enumerate(parts, start=1)
    ]


def test_reassemble_split_and_out_of_order(tmp_path: Path) -> None:
    meta = {"type": "meta", "data": {"goal": "Change font size"}}
    screen = {
        "type": "screen",
        "data": {"packageName": "com.android.settings", "elements": [], "takenAtMs": 1000},
    }
    click = {
        "type": "click",
        "data": {"kind": "CLICK", "className": "android.widget.Button"},
    }

    c_meta = _make_chunks("t1", 1, meta, chunk_size=20)
    c_screen = _make_chunks("t1", 2, screen, chunk_size=20)
    c_click = _make_chunks("t1", 3, click, chunk_size=20)
    assert len(c_screen) > 1

    # Deliver chunks out of order across records and within a record
    interleaved = list(reversed(c_click)) + list(reversed(c_screen)) + list(reversed(c_meta))
    trajectories = reassemble_lines(interleaved)
    assert "t1" in trajectories
    assert [seq for seq, _ in trajectories["t1"]] == [1, 2, 3]

    written = write_trajectories(trajectories, tmp_path)
    assert len(written) == 1
    out_dir = tmp_path / "com.android.settings" / "t1"
    assert (out_dir / "meta.json").exists()
    assert (out_dir / "0001.screen.json").exists()
    assert (out_dir / "0002.click.json").exists()

    loaded_screen = json.loads((out_dir / "0001.screen.json").read_text(encoding="utf-8"))
    assert loaded_screen["packageName"] == "com.android.settings"


def test_reassemble_missing_chunk_fails_loudly() -> None:
    screen = {
        "type": "screen",
        "data": {"packageName": "com.android.settings", "elements": [], "takenAtMs": 1000},
    }
    chunks = _make_chunks("t2", 1, screen, chunk_size=16)
    assert len(chunks) >= 2
    # Drop the second chunk
    incomplete = [chunks[0]] + chunks[2:]
    with pytest.raises(CaptureError, match="Missing chunk"):
        reassemble_lines(incomplete)
