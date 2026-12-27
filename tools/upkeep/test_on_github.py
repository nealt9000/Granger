import datetime
import json

import pytest

import on_github as gh

DAY = datetime.date(2027, 1, 4)


def found(*kinds):
    return [{"kind": k, "group": "ready", "ids": ["p"], "summary": f"{k} of p", "action": "x"} for k in kinds]


class Commands:
    """Stands in for `run`: keeps every command, and answers by its first words."""
    def __init__(self, **answers):
        self.answers = {k.replace("_", " "): v for k, v in answers.items()}
        self.calls, self.stdin = [], []

    def __call__(self, *command, cwd=None, stdin=None):
        line = " ".join(command)
        self.calls.append(line)
        self.stdin.append(stdin)
        for start, answer in self.answers.items():
            if start in line:
                if isinstance(answer, BaseException):
                    raise answer
                return answer
        return ""

    def ran(self, text):
        return [c for c in self.calls if text in c]


@pytest.fixture
def places(tmp_path):
    out, root = tmp_path / "out", tmp_path / "repo"
    out.mkdir()
    for target in gh.FILES.values():
        (root / target).parent.mkdir(parents=True, exist_ok=True)
        (root / target).write_text("old")
    for name in gh.FILES:
        (out / name).write_text("new")
    (out / "compare.md").write_text("## Candidate against published\n- by @someone\n")
    (out / "findings.json").write_text(json.dumps({"findings": found("snapshot-ready", "copy-changed")}))
    return out, root


def test_only_a_clean_report_with_packs_to_move_is_proposed():
    assert gh.blocked(found("snapshot-ready", "snapshot-held-vectors", "dead-link")) is None
    assert gh.blocked(found("copy-changed", "repo-change")) == "no pack is ready to move"
    for kind in gh.BLOCKERS:
        assert kind in gh.blocked(found("pack-added", kind))


def test_prepare_applies_the_candidate_and_keeps_the_published_one_to_compare(places):
    out, root = places
    commands = Commands()
    assert gh.prepare(out, root, commands) == {"ready": True, "why": None}
    assert (root / "catalog/catalog.json").read_text() == "new"
    assert (out / "published.json").read_text() == "old"
    assert commands.ran("zim_probe.py probe") and commands.ran("-m pytest")
    assert json.loads((out / "proposal.json").read_text())["ready"]


def test_a_candidate_that_fails_its_tests_or_is_blocked_is_not_ready(places):
    out, root = places
    assert "did not pass" in gh.prepare(out, root, Commands(pytest=SystemExit("1 failed")))["why"]
    (out / "findings.json").write_text(json.dumps({"findings": found("snapshot-ready", "budget-over")}))
    commands = Commands()
    assert not gh.prepare(out, root, commands)["ready"] and commands.calls == []


def test_propose_pushes_a_branch_and_opens_a_draft(places):
    out, root = places
    commands = Commands(pr_list="[]", pr_create="https://pr/1")
    assert gh.propose(out, root, DAY, commands) == "https://pr/1"
    assert commands.ran("git push") == ["git push origin HEAD:refs/heads/upkeep/2027-01"]
    assert "--draft" in commands.ran("pr create")[0]
    assert (root / "tools/catalog-gen/pack_contents.json").read_text() == "new"
    body = commands.stdin[-1]
    assert body.index("catalog_gen.py check-links") < body.index("catalog_gen.py sign") and "git switch upkeep/2027-01" in body
    assert "Candidate against published" in body and "@someone" not in body
    assert "Not signed yet" in body and "snapshot-ready of p" in body and "copy-changed" not in body


def test_a_month_has_one_pull_request_even_when_it_was_closed(places):
    out, root = places
    commands = Commands(pr_list='[{"url": "https://pr/1"}]')
    assert gh.propose(out, root, DAY, commands) == "https://pr/1"
    assert len(commands.calls) == 1


def test_a_branch_left_without_a_pull_request_is_used_not_overwritten(places):
    out, root = places
    commands = Commands(pr_list="[]", pr_create="https://pr/1")
    commands.answers["git ls-remote"] = "abc refs/heads/upkeep/2027-01"
    assert gh.propose(out, root, DAY, commands) == "https://pr/1"
    assert not commands.ran("git push") and not commands.ran("git commit")


def test_the_issue_is_made_once_then_rewritten_and_reopened():
    commands = Commands(issue_list="[]")
    gh.write_issue(gh.find_issue(commands), "body", commands)
    assert commands.ran("label create") and commands.ran("issue create")
    both = json.dumps([{"number": 9, "state": "OPEN", "body": ""}, {"number": 4, "state": "CLOSED", "body": ""}])
    commands = Commands(issue_list=both)
    gh.write_issue(gh.find_issue(commands), "body", commands)
    assert commands.ran("issue reopen 4") and commands.ran("issue edit 4") and not commands.ran("issue create")
    assert commands.stdin[-1] == "body"


def test_the_issue_body_fits_and_mentions_nobody():
    body = gh.issue_body("# Report\n- by @someone <img>\n", "https://run", "none.", heartbeat=False)
    assert "@someone" not in body and "<img>" not in body
    assert "https://run" in body and "No heartbeat monitor" in body
    assert "No heartbeat monitor" not in gh.issue_body("# Report\n")
    long = gh.issue_body("- a line\n" * 20_000, "https://run")
    assert len(long) <= gh.LIMIT and "Cut here" in long and "https://run" in long


def test_a_failed_run_keeps_the_last_report_under_one_banner():
    once = gh.failed_body("# Report\n", "https://run/1", DAY)
    twice = gh.failed_body(once, "https://run/2", DAY + datetime.timedelta(days=7))
    assert once.endswith("# Report\n") and twice.endswith("# Report\n")
    assert "https://run/2" in twice and "https://run/1" not in twice
