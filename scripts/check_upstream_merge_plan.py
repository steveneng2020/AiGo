#!/usr/bin/env python3
"""Require a complete per-commit decision before each real upstream merge.

The manifest archives the reviewed batch and lists every commit in any newer upstream
range. The ancestry gate separately requires the reviewed upstream tip to be merged.
"""
from __future__ import annotations

import json
import re
import subprocess
import sys
from pathlib import Path
from typing import Any

ROOT = Path(__file__).resolve().parent.parent
MANIFEST = ROOT / "scripts" / "upstream_merge_plan.json"
DECISIONS = {"merged", "excluded", "migrated"}
SHA_RE = re.compile(r"^[0-9a-f]{40}$")


def git(*args: str) -> subprocess.CompletedProcess[str]:
    return subprocess.run(["git", *args], cwd=ROOT, text=True, capture_output=True)


def validate_classifications(actual: list[str], entries: Any, label: str) -> list[str]:
    if not isinstance(entries, list):
        return [f"{label} must be a list"]
    errors: list[str] = []
    listed: list[str] = []
    for index, item in enumerate(entries):
        if not isinstance(item, dict):
            errors.append(f"{label}[{index}] must be an object")
            continue
        sha = item.get("sha")
        decision = item.get("decision")
        reason = item.get("reason")
        evidence = item.get("evidence")
        if not isinstance(sha, str) or not SHA_RE.fullmatch(sha):
            errors.append(f"{label}[{index}].sha must be a full lowercase Git SHA")
            continue
        listed.append(sha)
        if decision not in DECISIONS:
            errors.append(f"{sha[:8]} has invalid decision {decision!r}")
        if not isinstance(reason, str) or len(reason.strip()) < 20:
            errors.append(f"{sha[:8]} needs a concrete decision reason")
        elif reason.strip().startswith(("；", ";", "，", ",")):
            errors.append(f"{sha[:8]} has an incomplete decision reason")
        if not isinstance(evidence, str) or not evidence.strip():
            errors.append(f"{sha[:8]} needs a code, document, or exclusion evidence reference")
        elif evidence.strip().endswith((":", "：")):
            errors.append(f"{sha[:8]} has an incomplete evidence reference")
        elif evidence.strip().startswith("merge parents:"):
            listed_parents = [p.strip() for p in evidence.split(":", 1)[1].split(",") if p.strip()]
            actual_line = git("rev-list", "--parents", "-n", "1", sha).stdout.split()
            actual_parents = actual_line[1:]
            if (
                not actual_parents
                or len(listed_parents) != len(actual_parents)
                or any(not actual.startswith(listed) for actual, listed in zip(actual_parents, listed_parents))
            ):
                errors.append(f"{sha[:8]} merge parents evidence does not match actual parents")
        elif not any(token in evidence for token in ("/", ".", "git ", "PR #")):
            errors.append(f"{sha[:8]} evidence must reference a path, commit, or merge parent")
    if len(listed) != len(set(listed)):
        errors.append(f"{label} contains duplicate commits")
    if listed != actual:
        missing = [sha[:8] for sha in actual if sha not in listed]
        unexpected = [sha[:8] for sha in listed if sha not in actual]
        errors.append(f"{label} does not exactly match the Git range, missing={missing}, unexpected={unexpected}")
    return errors


def main() -> int:
    upstream = git("rev-parse", "--verify", "upstream/main")
    if upstream.returncode:
        print("[SKIP:CI] upstream/main is not configured")
        return 0
    if not MANIFEST.is_file():
        print(f"[FAIL] missing upstream decision manifest: {MANIFEST}")
        return 1
    try:
        data = json.loads(MANIFEST.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as error:
        print(f"[FAIL] cannot read upstream decision manifest: {error}")
        return 1

    reviewed = data.get("reviewed_upstream")
    batch = data.get("previous_batch")
    if not isinstance(reviewed, str) or not SHA_RE.fullmatch(reviewed) or not isinstance(batch, dict):
        print("[FAIL] manifest needs a full reviewed_upstream SHA and previous_batch object")
        return 1
    base, target = batch.get("base"), batch.get("target")
    if not isinstance(base, str) or not SHA_RE.fullmatch(base) or target != reviewed:
        print("[FAIL] previous_batch.base/target must be full SHAs and target must equal reviewed_upstream")
        return 1
    if git("merge-base", "--is-ancestor", reviewed, "upstream/main").returncode:
        print("[FAIL] reviewed_upstream is not an ancestor of upstream/main")
        return 1
    if git("merge-base", "--is-ancestor", reviewed, "main").returncode:
        print("[FAIL] main does not contain reviewed_upstream")
        return 1

    latest_merge = None
    for merge_sha in git("rev-list", "--merges", "main").stdout.splitlines():
        parents = git("rev-list", "--parents", "-n", "1", merge_sha).stdout.split()
        if len(parents) == 3 and parents[2] == target:
            latest_merge = parents
            break
    if latest_merge is None:
        print("[FAIL] no real two-parent merge commit records reviewed_upstream")
        return 1
    if latest_merge[1] != base:
        print("[FAIL] previous_batch.base does not match the first parent of its real merge commit")
        return 1

    last_commits = git("rev-list", "--reverse", "--topo-order", f"{base}..{target}")
    if last_commits.returncode:
        print(f"[FAIL] cannot enumerate previous upstream batch: {last_commits.stderr.strip()}")
        return 1
    errors = validate_classifications(last_commits.stdout.splitlines(), batch.get("commits"), "previous_batch.commits")

    pending_commits = git("rev-list", "--reverse", "--topo-order", f"{reviewed}..upstream/main")
    if pending_commits.returncode:
        print(f"[FAIL] cannot enumerate pending upstream commits: {pending_commits.stderr.strip()}")
        return 1
    errors += validate_classifications(pending_commits.stdout.splitlines(), data.get("pending_batch"), "pending_batch")

    for error in errors:
        print(f"[FAIL] {error}")
    if errors:
        print("Classify every pending commit as merged, excluded, or migrated before updating the merge baseline.")
        return 1
    decisions = {decision: 0 for decision in sorted(DECISIONS)}
    for item in batch["commits"]:
        decisions[item["decision"]] += 1
    print(
        "[PASS] upstream merge plan: "
        f"{len(last_commits.stdout.splitlines())} previous commits classified "
        f"(merged={decisions['merged']}, excluded={decisions['excluded']}, migrated={decisions['migrated']}), "
        f"pending={len(pending_commits.stdout.splitlines())}"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
