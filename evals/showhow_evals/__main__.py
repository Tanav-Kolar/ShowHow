"""CLI entry point for `python -m showhow_evals run ...`."""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

from .runner import RunConfig, run_eval


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(prog="python -m showhow_evals")
    sub = parser.add_subparsers(dest="command", required=True)

    run_p = sub.add_parser("run", help="Run intent and/or step eval suites.")
    run_p.add_argument(
        "--suite",
        choices=("intent", "step", "all"),
        default="all",
        help="Which suite(s) to run (default: all).",
    )
    run_p.add_argument(
        "--providers",
        default="",
        help="Comma-separated provider names from the server's /v1/providers (e.g. sarvam,gemini,ollama).",
    )
    run_p.add_argument(
        "--baselines",
        action="store_true",
        help="Run the no-server random and keyword baselines.",
    )
    run_p.add_argument(
        "--split",
        choices=("tune", "heldout", "all"),
        default="all",
        help="Step fixture split filter (default: all).",
    )
    run_p.add_argument(
        "--fixtures",
        choices=("public", "private", "all"),
        default="all",
        help="Fixture tier filter (default: all).",
    )
    run_p.add_argument(
        "--server",
        default="http://127.0.0.1:8000",
        help="Showhow server base URL (default: http://127.0.0.1:8000).",
    )
    run_p.add_argument(
        "--repeat",
        type=int,
        default=1,
        help="Number of repetitions per provider case (default: 1).",
    )
    run_p.add_argument(
        "--out-dir",
        type=Path,
        default=None,
        help="Optional explicit output directory (default: evals/results/<YYYY-MM-DD>-<runId>/).",
    )
    return parser


def main(argv: list[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)

    if args.command == "run":
        providers = tuple(p.strip() for p in args.providers.split(",") if p.strip())
        if not providers and not args.baselines:
            parser.error("Specify at least one of --providers or --baselines.")
        if args.repeat < 1:
            parser.error("--repeat must be >= 1.")

        cfg = RunConfig(
            suite=args.suite,
            providers=providers,
            baselines=args.baselines,
            split=args.split,
            fixtures=args.fixtures,
            server=args.server,
            repeat=args.repeat,
            out_dir=args.out_dir,
        )
        out_dir, _, _ = run_eval(cfg)
        print(f"Wrote eval results to {out_dir}")
        return 0

    return 1


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
