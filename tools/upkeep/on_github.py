#!/usr/bin/env python3
"""The parts of the weekly upkeep run that belong to GitHub (.github/workflows/upkeep.yml; Plan TD Phase 2).

  on_github.py prepare --out DIR            # apply DIR's candidate catalog to this checkout and test it
  on_github.py propose --out DIR            # put it on the branch upkeep/<year-month> as a draft pull request
  on_github.py issue --out DIR [--run-url URL] [--proposal TEXT] [--no-heartbeat]
  on_github.py failed [--run-url URL]       # say on the issue that this week's run broke, keeping its last report

DIR is what `upkeep.py check --out DIR` wrote. `prepare` follows the apply-candidate playbook in README.md up to its
commit and writes DIR/proposal.json: {ready, why}. Nothing here signs a catalog, uploads a release or touches main.
`propose`, `issue` and `failed` use the `gh` command, signed in by GH_TOKEN.
"""
import argparse
import datetime
import json
import pathlib
import re
import shutil
import subprocess
import sys

REPO_ROOT = pathlib.Path(__file__).resolve().parents[2]

LABEL = "upkeep"  # only people with write access can label an issue, so nobody else's issue is ever taken for this one
TITLE = "Upkeep"
LIMIT = 60_000  # GitHub takes 65,536 characters
BANNER = re.compile(r"<!-- failed -->.*?<!-- /failed -->\s*", re.S)

MOVES = ("snapshot-ready", "pack-added")
BLOCKERS = ("build-failed", "budget-over", "candidate-dead-link")  # as the apply-candidate playbook has it

# file in DIR: where it goes in the repo
FILES = {"candidate.json": "catalog/catalog.json", "candidate-report.txt": "catalog/kiwix-report.txt",
         "pack_contents.json": "tools/catalog-gen/pack_contents.json"}


def run(*command, cwd=REPO_ROOT, stdin=None):
    """The command's output; a failing command stops the script, with its error shown."""
    done = subprocess.run(command, cwd=cwd, input=stdin, text=True, stdout=subprocess.PIPE)
    if done.returncode:
        raise SystemExit(f"{' '.join(command[:3])} failed ({done.returncode})\n{done.stdout}")
    return done.stdout.strip()


def load(out):
    return json.loads((pathlib.Path(out) / "findings.json").read_text(encoding="utf-8"))


# ---- the monthly snapshot pull request -----------------------------------------------------------------------------

def blocked(findings):
    """Why this week's candidate can't be proposed, or None."""
    kinds = {f["kind"] for f in findings}
    stops = [k for k in BLOCKERS if k in kinds]
    if stops:
        return f"the report has {', '.join(stops)}"
    if not kinds & set(MOVES):
        return "no pack is ready to move"
    return None


def prepare(out, root=REPO_ROOT, run=run):
    out, root = pathlib.Path(out).resolve(), pathlib.Path(root)
    why = blocked(load(out)["findings"])
    if not why:
        published = out / "published.json"
        shutil.copy(root / FILES["candidate.json"], published)
        for name in ("candidate.json", "candidate-report.txt"):
            shutil.copy(out / name, root / FILES[name])
        try:
            run(sys.executable, "tools/catalog-gen/zim_probe.py", "probe", "--catalog", "catalog/catalog.json",
                "--published", str(published), "--out", FILES["pack_contents.json"], "--cache", str(out / "probe.jsonl"),
                cwd=root)
            run(sys.executable, "-m", "pytest", "-q", "-p", "no:cacheprovider", cwd=root / "tools/catalog-gen")
            shutil.copy(root / FILES["pack_contents.json"], out / "pack_contents.json")
        except SystemExit as e:
            print(e)
            why = "the new catalog did not pass its checks (see the run's log)"
    result = {"ready": why is None, "why": why}
    (out / "proposal.json").write_text(json.dumps(result) + "\n", encoding="utf-8")
    return result


def pull_request_text(findings, comparison="", branch="upkeep/<year-month>"):
    """How to sign comes first, then what moves, then the comparison: a body that is too long loses its end."""
    moves = [f for f in findings if f["kind"] in MOVES]
    return "\n".join([
        "**Not signed yet: don't merge as it is.** Phones read the catalog from main, and refuse one whose signature "
        "doesn't match.", "",
        "## To sign (Neal, on the Mac that holds the key)", "",
        "First read the comparison below, above all **Search vectors left out**. Then, in a clean checkout:", "",
        "```sh",
        f"git fetch origin && git switch {branch}",
        "~/.venvs/granger-catalog/bin/python tools/catalog-gen/catalog_gen.py check-links catalog/catalog.json   # sign refuses without it",
        "~/.venvs/granger-catalog/bin/python tools/catalog-gen/catalog_gen.py sign catalog/catalog.json",
        "./gradlew :core:catalog:testDebugUnitTest :core:catalog-api:jvmTest",
        "git add catalog/catalog.json.sig && git commit -m 'Catalog signed'",
        "git push",
        "```", "",
        "A pack added or removed changes the pack counts `:core:catalog-api:jvmTest` pins: update them in the same "
        "commit. Then mark this ready; the checks start with your push. Merging publishes it. To skip it, close it: "
        "next month brings a new one.", "",
        "Checked in the run: every new link answers, the packs' contents were read, and the catalog tools' tests pass.",
        "", "## What moves", ""] + [f"- {plain(f['summary'])}" for f in moves] + ["", plain(comparison)])[:LIMIT] + "\n"


def propose(out, root=REPO_ROOT, today=None, run=run):
    """The pull request's address: this month's, made now unless there already is one (open, merged or closed)."""
    out, root = pathlib.Path(out).resolve(), pathlib.Path(root)
    month = (today or datetime.date.today()).strftime("%Y-%m")
    branch = f"upkeep/{month}"
    known = json.loads(run("gh", "pr", "list", "--state", "all", "--head", branch, "--json", "url", cwd=root))
    if known:
        return known[0]["url"]
    findings = load(out)["findings"]
    title = f"Catalog: Kiwix refresh {month} (unsigned)"
    # A branch without a pull request is an earlier run's that stopped halfway: use it, never overwrite it.
    if not run("git", "ls-remote", "--heads", "origin", branch, cwd=root):
        for name, target in FILES.items():
            shutil.copy(out / name, root / target)
        run("git", "switch", "-c", branch, cwd=root)
        run("git", "add", *FILES.values(), cwd=root)
        moves = "\n".join(f"- {f['summary']}" for f in findings if f["kind"] in MOVES)
        run("git", "commit", "-q", "-F", "-", cwd=root, stdin=f"{title}\n\n{moves}\n")
        run("git", "push", "origin", f"HEAD:refs/heads/{branch}", cwd=root)
    return run("gh", "pr", "create", "--draft", "--base", "main", "--head", branch, "--title", title,
               "--body-file", "-", cwd=root,
               stdin=pull_request_text(findings, (out / "compare.md").read_text(encoding="utf-8"), branch))


# ---- the issue -----------------------------------------------------------------------------------------------------

def plain(text):
    """Pack titles come from Kiwix: no mention in one should notify anybody, and no tag in one should be read."""
    return text.replace("<", "&lt;").replace("@", "@\u200b")


def issue_body(report, run_url="", proposal="", heartbeat=True):
    foot = ["", "---", ""]
    if proposal:
        foot.append(f"Monthly snapshot pull request: {proposal}  ")
    if run_url:
        foot.append(f"[This run]({run_url}) has the full report and the candidate catalog.  ")
    if not heartbeat:
        foot.append("**No heartbeat monitor is set up**, so nobody is told if these runs stop.  ")
    foot.append("Rewritten every Monday. What each line means and what to do: "
                "[tools/upkeep/README.md](../blob/main/tools/upkeep/README.md).")
    foot = "\n".join(foot) + "\n"
    report = plain(report)
    if len(report) + len(foot) > LIMIT:
        report = report[:LIMIT - len(foot) - 100].rsplit("\n", 1)[0] + "\n\n**Cut here: the rest is in the run's files.**\n"
    return report + foot


def failed_body(old, run_url="", today=None):
    day = (today or datetime.date.today()).isoformat()
    where = f"[its log]({run_url})" if run_url else "its log"
    return (f"<!-- failed -->\n**The run of {day} failed: see {where}.** Below is the last report that worked.\n"
            f"<!-- /failed -->\n\n{BANNER.sub('', old)}")


def find_issue(run=run):
    """The oldest issue with the label, open or closed, or None."""
    found = json.loads(run("gh", "issue", "list", "--state", "all", "--label", LABEL, "--limit", "100",
                           "--json", "number,state,body"))
    return min(found, key=lambda i: i["number"], default=None)


def write_issue(issue, body, run=run):
    if issue is None:
        run("gh", "label", "create", LABEL, "--force", "--color", "0e8a16", "--description", "The weekly upkeep report")
        return run("gh", "issue", "create", "--title", TITLE, "--label", LABEL, "--body-file", "-", stdin=body)
    number = str(issue["number"])
    if issue["state"] == "CLOSED":
        run("gh", "issue", "reopen", number)
    return run("gh", "issue", "edit", number, "--body-file", "-", stdin=body)


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="command", required=True)
    for name in ("prepare", "propose", "issue"):
        sub.add_parser(name).add_argument("--out", required=True)
    sub.choices["issue"].add_argument("--proposal", default="")
    sub.choices["issue"].add_argument("--no-heartbeat", action="store_true")
    sub.add_parser("failed")
    for name in ("issue", "failed"):
        sub.choices[name].add_argument("--run-url", default="")
    a = ap.parse_args(argv)
    if a.command == "prepare":
        print(json.dumps(prepare(a.out)))
    elif a.command == "propose":
        print(propose(a.out))
    elif a.command == "issue":
        report = (pathlib.Path(a.out) / "report.md").read_text(encoding="utf-8")
        proposal = a.proposal
        if not proposal:
            state = json.loads((pathlib.Path(a.out) / "proposal.json").read_text(encoding="utf-8"))
            proposal = f"none, {state['why']}." if not state["ready"] else \
                "packs are ready, but making the pull request is turned off (README, *On GitHub*)."
        print(write_issue(find_issue(), issue_body(report, a.run_url, proposal, not a.no_heartbeat)))
    else:
        issue = find_issue()
        print(write_issue(issue, failed_body(issue["body"] if issue else "No report yet.\n", a.run_url)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
