"""Tests for scripts/check_board_reviewer.py. Run: python -m pytest scripts/tests -q"""
from __future__ import annotations

import json
import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import check_board_reviewer as cbr  # noqa: E402

CONFIG = {
    "gate_reviewers": ["mostafa-s", "boda"],
    "people": {
        "mostafa-s": {"name": "Mostafa S.", "github": "ms-handle"},
        "mostafa-o": {"name": "Mostafa O.", "github": "mo-handle"},
        "mahmoud": {"name": "Mahmoud", "github": "mahmoud-gh"},
        "boda": {"name": "Boda", "github": "b0o0da"},
        "loay": {"name": "Loay", "github": ""},
    },
}
HEAD = "a" * 40


def pr(body="**Reviewer:** @mahmoud-gh", author="ms-handle", base="develop", head="feature/backend-x"):
    return {"user": {"login": author}, "body": body, "base": {"ref": base},
            "head": {"ref": head, "sha": HEAD}}


def review(login, state="APPROVED", commit=HEAD, at="2026-12-01T10:00:00Z", rid=1):
    return {"id": rid, "user": {"login": login}, "state": state, "commit_id": commit, "submitted_at": at}


@pytest.mark.parametrize("line", [
    "**Reviewer:** @mahmoud-gh", "Reviewer: Mahmoud", "reviewer: mahmoud", "- **Reviewer**: @Mahmoud-GH",
])
def test_reviewer_line_forms_resolve(line):
    assert cbr.check(pr(body=f"Summary\n\n{line}\n"), [review("mahmoud-gh")], CONFIG).ok


def test_display_name_with_dot_and_board_id_resolve():
    assert cbr.resolve("Mostafa O.", CONFIG) == "mo-handle"
    assert cbr.resolve("mostafa-o", CONFIG) == "mo-handle"
    assert cbr.resolve("@B0O0DA", CONFIG) == "b0o0da"


def test_missing_line_fails_with_how_to_fix():
    res = cbr.check(pr(body="no reviewer here\n- [ ] Reviewer is from another role"), [], CONFIG)
    assert not res.ok and "**Reviewer:**" in res.message


def test_template_placeholder_and_html_comment_do_not_count():
    body = "<!-- **Reviewer:** @mahmoud-gh -->\n**Reviewer:** @___"
    assert not cbr.check(pr(body=body), [review("mahmoud-gh")], CONFIG).ok


def test_unknown_person_and_person_without_handle_fail():
    assert "not in .github/reviewers.json" in cbr.check(pr(body="Reviewer: Ahmed"), [], CONFIG).message
    res = cbr.check(pr(body="Reviewer: Loay"), [], CONFIG)
    assert not res.ok and "Loay has no GitHub handle" in res.message


def test_author_cannot_review_own_pr():
    res = cbr.check(pr(body="Reviewer: Mostafa S."), [review("ms-handle")], CONFIG)
    assert not res.ok and "cannot be its reviewer" in res.message


def test_waiting_until_the_named_reviewer_approves():
    res = cbr.check(pr(), [], CONFIG)
    assert not res.ok and res.reviewer == "mahmoud-gh" and "Waiting" in res.message


def test_approval_from_someone_else_does_not_count():
    assert not cbr.check(pr(), [review("b0o0da")], CONFIG).ok


def test_latest_verdict_wins_and_comments_do_not_reset_it():
    approved_then_changes = [review("mahmoud-gh", rid=1),
                             review("mahmoud-gh", "CHANGES_REQUESTED", at="2026-12-01T11:00:00Z", rid=2)]
    assert not cbr.check(pr(), approved_then_changes, CONFIG).ok
    approved_then_comment = [review("mahmoud-gh", rid=1),
                             review("mahmoud-gh", "COMMENTED", at="2026-12-01T11:00:00Z", rid=2)]
    assert cbr.check(pr(), approved_then_comment, CONFIG).ok
    dismissed = [review("mahmoud-gh", rid=1), review("mahmoud-gh", "DISMISSED", at="2026-12-01T11:00:00Z", rid=2)]
    assert not cbr.check(pr(), dismissed, CONFIG).ok


def test_approval_of_an_older_commit_needs_reapproval():
    res = cbr.check(pr(), [review("mahmoud-gh", commit="b" * 40)], CONFIG)
    assert not res.ok and "older commit" in res.message


@pytest.mark.parametrize("head", ["develop", "release/gate-2"])
def test_gate_pr_into_main_needs_a_gate_reviewer(head):
    gate = pr(body="Reviewer: Mahmoud", author="b0o0da", base="main", head=head)
    assert not cbr.check(gate, [review("mahmoud-gh")], CONFIG).ok
    assert cbr.check(gate, [review("ms-handle")], CONFIG).ok


def test_gate_pr_opened_by_a_gate_reviewer_needs_the_other_one():
    gate = pr(body="", author="ms-handle", base="main", head="develop")
    assert not cbr.check(gate, [review("ms-handle")], CONFIG).ok
    res = cbr.check(gate, [], CONFIG)
    assert not res.ok and res.reviewer == "b0o0da"
    assert cbr.check(gate, [review("b0o0da")], CONFIG).ok
    assert not cbr.check(gate, [review("b0o0da", commit="c" * 40)], CONFIG).ok


def test_main_cli_reads_paginated_reviews_and_prints_reviewer(tmp_path, capsys):
    (tmp_path / "pr.json").write_text(json.dumps(pr()), encoding="utf-8")
    (tmp_path / "reviews.json").write_text(json.dumps([[review("mahmoud-gh")]]), encoding="utf-8")
    (tmp_path / "cfg.json").write_text(json.dumps(CONFIG), encoding="utf-8")
    args = ["--pr", str(tmp_path / "pr.json"), "--reviews", str(tmp_path / "reviews.json"),
            "--config", str(tmp_path / "cfg.json")]
    assert cbr.main(args) == 0
    assert "reviewer=mahmoud-gh" in capsys.readouterr().out


def test_repo_config_lists_every_board_person():
    config = cbr.load_config()
    assert set(config["people"]) == {"mostafa-s", "mostafa-o", "loay", "mahmoud", "boda", "marwan"}
    assert set(config["gate_reviewers"]) <= set(config["people"])
