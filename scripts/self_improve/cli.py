"""Command-line entry points. The workflows call these; nothing here is reachable from the app.

Exit codes: 0 success, 10 the attempt failed but a later attempt may succeed, 20 the run must stop (bad configuration,
budget used up, rulebook invalid, backend refusal).
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import sys
from pathlib import Path

from . import backend, build_errors, guard, kotlin_check, pipeline
from .llm import Budget, BudgetExceeded, FallbackClient, LlmError, OpenAiCompatClient
from .rules import Rules, RulesError, load

EXIT_OK, EXIT_RETRY, EXIT_STOP = 0, 10, 20
DEFAULT_LLM_BASE_URL = "https://api.deepseek.com"
DEFAULT_LLM_MODEL = "deepseek-chat"
_STATUSES = {"pr_open", "merged", "published", "failed"}


def _write_output(key: str, value: str) -> None:
    path = os.environ.get("GITHUB_OUTPUT")
    if path:
        with open(path, "a", encoding="utf-8") as fh:
            fh.write(f"{key}={value}\n")


def _rules(args: argparse.Namespace) -> Rules:
    return load(args.rules)


def _client(rules: Rules) -> OpenAiCompatClient:
    budget = Budget(rules.max_llm_calls_per_attempt, rules.max_llm_input_chars_per_attempt)
    return OpenAiCompatClient(
        os.environ.get("LLM_BASE_URL") or DEFAULT_LLM_BASE_URL,
        os.environ.get("LLM_API_KEY", ""),
        rules.llm_timeout_seconds,
        budget,
    )


def _models() -> tuple[list[str], str]:
    """(write models in order of preference, review model). LLM_MODELS may list several, separated by commas."""
    raw = os.environ.get("LLM_MODELS") or os.environ.get("LLM_MODEL") or DEFAULT_LLM_MODEL
    chain = [m.strip() for m in raw.split(",") if m.strip()] or [DEFAULT_LLM_MODEL]
    return chain, os.environ.get("LLM_REVIEW_MODEL", "").strip() or chain[0]


def _chain_client(rules: Rules, chain: list[str]) -> FallbackClient:
    return FallbackClient(_client(rules), chain)


# --------------------------------------------------------------------------------------------------------------

def cmd_check_rules(args: argparse.Namespace) -> int:
    r = _rules(args)
    print(f"rules ok: owner={r.owner_email} base={r.base_branch} merge={r.merge_mode} "
          f"manual_first={r.manual_merges_first} attempts={r.max_attempts} code_rules={len(r.code_rules)}")
    return EXIT_OK


def cmd_claim(args: argparse.Namespace) -> int:
    data = backend.call("claim", {"proposal_id": args.proposal_id})
    proposal = data.get("proposal")
    if not isinstance(proposal, dict) or proposal.get("id") != args.proposal_id:
        print("::error::The backend returned a proposal that does not match the request.")
        return EXIT_STOP
    Path(args.out).write_text(json.dumps(proposal), encoding="utf-8")
    print(f"Claimed proposal {args.proposal_id}: {str(proposal.get('title', ''))[:80]}")
    return EXIT_OK


def cmd_generate(args: argparse.Namespace) -> int:
    rules = _rules(args)
    proposal = pipeline.Proposal.from_json(json.loads(Path(args.proposal).read_text(encoding="utf-8")))
    previous = None
    if args.previous_errors and Path(args.previous_errors).is_file():
        errors = Path(args.previous_errors).read_text(encoding="utf-8")[:6000]
        patch_file = Path(args.previous_patch) if args.previous_patch else None
        patch = patch_file.read_text(encoding="utf-8")[:14000] if patch_file and patch_file.is_file() else "(no change was produced)"
        previous = (patch, errors)
    chain, _ = _models()
    meta: dict = {}
    try:
        result = pipeline.generate(Path(args.root), proposal, rules, _chain_client(rules, chain), chain, previous)
    except pipeline.GenerationFailed as exc:
        meta = {"error": str(exc)}
        code = EXIT_RETRY
    except (BudgetExceeded, LlmError, RulesError) as exc:
        meta = {"error": str(exc)}
        code = EXIT_STOP if isinstance(exc, (BudgetExceeded, RulesError)) else EXIT_RETRY
    else:
        Path(args.out_patch).write_text(result.patch, encoding="utf-8")
        meta = {"paths": result.paths, "notes": result.notes}
        code = EXIT_OK
    Path(args.out_meta).write_text(json.dumps(meta), encoding="utf-8")
    if code != EXIT_OK:
        print(f"::warning::Attempt could not produce a change: {meta.get('error', '')[:300]}")
    return code


def cmd_guard(args: argparse.Namespace) -> int:
    rules = _rules(args)
    root = Path(args.root)
    text = Path(args.patch).read_text(encoding="utf-8")
    try:
        changes = guard.parse_diff(text)
    except guard.DiffError as exc:
        print(f"::error::{exc}")
        return EXIT_STOP
    problems: list[str] = []
    if args.phase == "pre":
        problems += [str(v) for v in guard.check(changes, rules, root, guard.scan_known_hosts(root))]
    else:
        for c in changes:
            target = root / c.path
            if c.path.endswith((".kt", ".xml")) and target.is_file():
                problems += [f"{c.path}: {p}" for p in kotlin_check.file_problems(c.path, target.read_text(encoding="utf-8"))]
    if problems:
        for line in problems[:30]:
            print(f"::error::{line}")
        Path(args.out).write_text("\n".join(problems), encoding="utf-8") if args.out else None
        return EXIT_STOP
    print(f"guard ({args.phase}) ok: {len(changes)} file(s)")
    return EXIT_OK


def cmd_review(args: argparse.Namespace) -> int:
    rules = _rules(args)
    proposal = pipeline.Proposal.from_json(json.loads(Path(args.proposal).read_text(encoding="utf-8")))
    meta = json.loads(Path(args.meta).read_text(encoding="utf-8"))
    patch = Path(args.patch).read_text(encoding="utf-8")
    chain, review_model = _models()
    try:
        result = pipeline.review(Path(args.root), proposal, rules, patch, _chain_client(rules, [review_model] + chain), review_model, meta.get("paths", []))
    except (BudgetExceeded, LlmError) as exc:
        Path(args.out).write_text(json.dumps({"score": 0, "blocking": [str(exc)], "notes": [], "passed": False}), encoding="utf-8")
        print(f"::warning::Review could not run: {exc}")
        return EXIT_RETRY
    Path(args.out).write_text(json.dumps({
        "score": result.score, "blocking": result.blocking, "notes": result.notes, "passed": result.passed,
    }), encoding="utf-8")
    print(f"review score {result.score}/10, blocking={len(result.blocking)}, passed={result.passed}")
    return EXIT_OK if result.passed else EXIT_RETRY


def build_task_proposal(task: str) -> dict:
    """Turn a plain sentence typed by the owner into a proposal. No model is involved, so this can not go wrong."""
    text = re.sub(r"\s+", " ", task).strip()
    if len(text) < 20:
        raise ValueError("The task is too short. Say what is wrong and what should change (at least 20 characters).")
    first = re.split(r"(?<=[.!?])\s|\n", text, maxsplit=1)[0]
    title = (first if len(first) >= 5 else text)[:110].rstrip(" .,;:") or text[:110]
    hints = list(dict.fromkeys(re.findall(r"[A-Za-z0-9_/]+\.kt\b", text)))[:8]
    return {
        "id": "task-" + hashlib.sha1(text.encode("utf-8")).hexdigest()[:10],
        "title": title if len(title) >= 5 else "Owner task",
        "problem": text[:2000],
        "plan": ("Do what the owner describes above, with the smallest correct change that fixes it, "
                 "and add a real unit test that proves it works.")[:4000],
        "risk": "low",
        "files_hint": hints,
    }


def cmd_intake(args: argparse.Namespace) -> int:
    task = Path(args.task_file).read_text(encoding="utf-8")
    try:
        proposal = build_task_proposal(task)
    except ValueError as exc:
        print(f"::error::{exc}")
        return EXIT_STOP
    Path(args.out).write_text(json.dumps(proposal), encoding="utf-8")
    print(f"Task accepted: {proposal['title']}")
    return EXIT_OK


def cmd_extract_errors(args: argparse.Namespace) -> int:
    text = build_errors.summarize_files(args.log, args.results)
    Path(args.out).write_text(text, encoding="utf-8")
    print(text[:1500])
    return EXIT_OK


def decide_merge(rules: Rules, merged_count: int) -> tuple[str, str]:
    """The merge mode for this run and the plain-language reason."""
    if rules.merge_mode == "pr":
        return "pr", "The rulebook is set to always open a pull request."
    if merged_count < rules.manual_merges_first:
        remaining = rules.manual_merges_first - merged_count
        return "pr", f"Trust ramp: {remaining} more improvement(s) must be merged by hand before automatic merging starts."
    return "auto", "All gates passed and the trust ramp is complete."


def cmd_decide_merge(args: argparse.Namespace) -> int:
    mode, reason = decide_merge(_rules(args), args.merged_count)
    _write_output("mode", mode)
    _write_output("reason", reason)
    print(f"merge mode: {mode} ({reason})")
    return EXIT_OK


def cmd_report(args: argparse.Namespace) -> int:
    if args.status not in _STATUSES:
        print(f"::error::Unknown status {args.status}")
        return EXIT_STOP
    payload = {"proposal_id": args.proposal_id, "status": args.status, "message": (args.message or "")[:1500]}
    for key in ("pr_url", "branch", "commit_sha", "version_name"):
        value = getattr(args, key, None)
        if value:
            payload[key] = value[:300]
    try:
        backend.call("report", payload)
    except backend.BackendError as exc:
        print(f"::error::{exc}")
        return EXIT_STOP
    print(f"reported {args.status}")
    return EXIT_OK


# --------------------------------------------------------------------------------------------------------------

def build_parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(prog="self_improve")
    sub = p.add_subparsers(dest="cmd", required=True)

    def common(sp: argparse.ArgumentParser) -> None:
        sp.add_argument("--rules", default=".jarvis/rules.yml")
        sp.add_argument("--root", default=".")

    sp = sub.add_parser("check-rules"); common(sp); sp.set_defaults(fn=cmd_check_rules)

    sp = sub.add_parser("claim"); sp.add_argument("--proposal-id", required=True); sp.add_argument("--out", required=True)
    sp.set_defaults(fn=cmd_claim)

    sp = sub.add_parser("generate"); common(sp)
    sp.add_argument("--proposal", required=True)
    sp.add_argument("--out-patch", required=True)
    sp.add_argument("--out-meta", required=True)
    sp.add_argument("--previous-patch")
    sp.add_argument("--previous-errors")
    sp.set_defaults(fn=cmd_generate)

    sp = sub.add_parser("guard"); common(sp)
    sp.add_argument("--patch", required=True)
    sp.add_argument("--phase", choices=["pre", "post"], required=True)
    sp.add_argument("--out")
    sp.set_defaults(fn=cmd_guard)

    sp = sub.add_parser("review"); common(sp)
    sp.add_argument("--proposal", required=True)
    sp.add_argument("--patch", required=True)
    sp.add_argument("--meta", required=True)
    sp.add_argument("--out", required=True)
    sp.set_defaults(fn=cmd_review)

    sp = sub.add_parser("decide-merge"); common(sp)
    sp.add_argument("--merged-count", type=int, required=True)
    sp.set_defaults(fn=cmd_decide_merge)

    sp = sub.add_parser("intake")
    sp.add_argument("--task-file", required=True)
    sp.add_argument("--out", required=True)
    sp.set_defaults(fn=cmd_intake)

    sp = sub.add_parser("extract-errors")
    sp.add_argument("--log", required=True)
    sp.add_argument("--results", required=True)
    sp.add_argument("--out", required=True)
    sp.set_defaults(fn=cmd_extract_errors)

    sp = sub.add_parser("report")
    sp.add_argument("--proposal-id", required=True)
    sp.add_argument("--status", required=True)
    sp.add_argument("--message", default="")
    for key in ("pr-url", "branch", "commit-sha", "version-name"):
        sp.add_argument("--" + key)
    sp.set_defaults(fn=cmd_report)
    return p


def main(argv: list[str] | None = None) -> int:
    args = build_parser().parse_args(argv)
    try:
        return args.fn(args)
    except RulesError as exc:
        print(f"::error::{exc}")
        return EXIT_STOP
    except backend.BackendError as exc:
        print(f"::error::{exc}")
        return EXIT_STOP


if __name__ == "__main__":
    sys.exit(main())
