#!/usr/bin/env python3
"""Required PR check "Board reviewer approved": only the reviewer named on the plan board can
approve a PR into the merge.

The PR body names the task's reviewer from the board, on one line:

    **Reviewer:** @their-github-handle      (or the board name: Mahmoud, mostafa-o, ...)

The check passes only when that person's latest review is APPROVED on the PR's current head
commit. A PR from `develop` (or `release/gate-N`) into `main` needs an approval from one of the
gate reviewers who is not its author instead. The reviewer can never be the PR author. Names map to GitHub handles in .github/reviewers.json.

Used by .github/workflows/reviewer-check.yml:
    python scripts/check_board_reviewer.py --pr pr.json --reviews reviews.json [--config FILE]
It prints `reviewer=<handle>` (for the workflow to request the review) and exits 0 or 1.
Standard library only.
"""
from __future__ import annotations

import argparse
import json
import re
import sys
from dataclasses import dataclass
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CONFIG = ROOT / ".github" / "reviewers.json"
_LINE = re.compile(r"^\W*reviewer\W*:\W*(?P<who>[A-Za-z0-9][A-Za-z0-9 ._-]*?)\W*$", re.IGNORECASE | re.MULTILINE)
_COMMENT = re.compile(r"<!--.*?-->", re.DOTALL)
_GATE_HEADS = re.compile(r"^(develop|release/gate-[1-4])$")
# Review states that replace an earlier verdict. COMMENTED and PENDING leave it as it was.
_VERDICTS = {"APPROVED", "CHANGES_REQUESTED", "DISMISSED"}


@dataclass
class Result:
    ok: bool
    message: str
    reviewer: str | None = None


def load_config(path: Path = CONFIG) -> dict:
    return json.loads(path.read_text(encoding="utf-8"))


def resolve(who: str, config: dict) -> str | None:
    """Board id (`mostafa-o`), display name (`Mostafa O.`) or GitHub handle -> handle."""
    key = who.strip().lstrip("@").rstrip(".").lower()
    for board_id, person in config["people"].items():
        handle = person.get("github") or ""
        names = {board_id.lower(), person["name"].lower().rstrip("."), handle.lower()}
        if key in names and handle:
            return handle
    return None


def person_without_handle(who: str, config: dict) -> str | None:
    """The board name of a listed person whose GitHub handle is still empty, else None."""
    key = who.strip().lstrip("@").rstrip(".").lower()
    for board_id, person in config["people"].items():
        if key in {board_id.lower(), person["name"].lower().rstrip(".")} and not person.get("github"):
            return person["name"]
    return None


def named_reviewer(body: str) -> str | None:
    match = _LINE.search(_COMMENT.sub("", body or ""))
    return match.group("who") if match else None


def latest_verdicts(reviews: list[dict]) -> dict[str, dict]:
    """Each user's latest APPROVED / CHANGES_REQUESTED / DISMISSED review, by login (lowercase)."""
    latest: dict[str, dict] = {}
    for review in sorted(reviews, key=lambda r: (r.get("submitted_at") or "", r.get("id") or 0)):
        if review.get("state") in _VERDICTS and review.get("user"):
            latest[review["user"]["login"].lower()] = review
    return latest


def check(pr: dict, reviews: list[dict], config: dict) -> Result:
    author = pr["user"]["login"]
    head_sha = pr["head"]["sha"]
    if pr["base"]["ref"] == "main" and _GATE_HEADS.match(pr["head"]["ref"]):
        return check_gate(pr, reviews, config)
    who = named_reviewer(pr.get("body") or "")
    if not who:
        return Result(False, "Add the task's reviewer from the board to the PR description, on its own line: "
                             "'**Reviewer:** @their-handle'.")
    reviewer = resolve(who, config)
    if not reviewer:
        missing = person_without_handle(who, config)
        if missing:
            return Result(False, f"{missing} has no GitHub handle in .github/reviewers.json yet.")
        return Result(False, f"'{who}' is not in .github/reviewers.json. Use the board name or GitHub handle.")
    source = "the board's reviewer"

    if reviewer.lower() == author.lower():
        return Result(False, f"The PR author @{author} cannot be its reviewer. Fix the Reviewer line.", reviewer)

    verdict = latest_verdicts(reviews).get(reviewer.lower())
    if verdict is None:
        return Result(False, f"Waiting for @{reviewer} ({source}) to approve.", reviewer)
    if verdict["state"] != "APPROVED":
        state = verdict["state"].lower().replace("_", " ")
        return Result(False, f"@{reviewer}'s latest review is '{state}'. They need to approve.", reviewer)
    if verdict.get("commit_id") != head_sha:
        return Result(False, f"@{reviewer} approved an older commit. New commits need their approval again.",
                      reviewer)
    return Result(True, f"Approved by @{reviewer} ({source}) on {head_sha[:7]}.", reviewer)


def check_gate(pr: dict, reviews: list[dict], config: dict) -> Result:
    """develop / release/gate-N -> main: any gate reviewer other than the author, on the head commit."""
    author, head_sha = pr["user"]["login"].lower(), pr["head"]["sha"]
    gate = [h for h in (resolve(g, config) for g in config["gate_reviewers"]) if h]
    if len(gate) != len(config["gate_reviewers"]):
        return Result(False, "A gate reviewer in .github/reviewers.json has no GitHub handle.")
    eligible = [h for h in gate if h.lower() != author]
    if not eligible:
        return Result(False, "Every gate reviewer is the PR author. Another gate reviewer must open it.")
    verdicts = latest_verdicts(reviews)
    for handle in eligible:
        v = verdicts.get(handle.lower())
        if v and v["state"] == "APPROVED" and v.get("commit_id") == head_sha:
            return Result(True, f"Gate PR approved by @{handle} on {head_sha[:7]}.", handle)
    names = ", ".join(f"@{h}" for h in eligible)
    return Result(False, f"Gate PR into main: waiting for an approval of the latest commit from {names}.",
                  eligible[0])


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--pr", type=Path, required=True, help="JSON of GET /repos/{repo}/pulls/{n}")
    parser.add_argument("--reviews", type=Path, required=True, help="JSON list of the PR's reviews")
    parser.add_argument("--config", type=Path, default=CONFIG)
    args = parser.parse_args(argv)

    pr = json.loads(args.pr.read_text(encoding="utf-8"))
    reviews = json.loads(args.reviews.read_text(encoding="utf-8"))
    if reviews and isinstance(reviews[0], list):  # `gh api --paginate --slurp` gives a list of pages
        reviews = [r for page in reviews for r in page]
    result = check(pr, reviews, load_config(args.config))
    if result.reviewer:
        print(f"reviewer={result.reviewer}")
    print(("OK: " if result.ok else "::error::") + result.message)
    return 0 if result.ok else 1


if __name__ == "__main__":
    sys.exit(main())
