import datetime
import json

import upkeep

LONG_AGO = datetime.date(2026, 1, 1)  # no deadline in the repo is near


def pack(pid, sha, snap="2026-08", zim=None, size=1e9, **extra):
    return {"id": pid, "zimName": zim or pid, "sha256": sha, "snapshotDate": snap, "sizeBytes": size,
            "title": pid.title(), "description": "d", "urls": [f"https://dl.example/{pid}_{snap}.zim"], **extra}


def cat(*packs, **rest):
    return {"formatVersion": 1, "generatedAt": "2026-11-09T00:00:00Z", "packs": list(packs), "models": [], "books": [],
            "presets": [], **rest}


def kinds(findings):
    return sorted((f["kind"], tuple(f["ids"])) for f in findings)


def test_compare_names_moves_holds_additions_removals_and_copy():
    published = cat(pack("cook", "c1"), pack("wikt", "w1"), pack("gone", "g1"),
                    pack("top_nopic", "t1", zim="top", vectors={"url": "v"}), pack("es_mini", "e1"))
    candidate = cat(pack("cook", "c2", "2026-11", size=1.5e9), pack("wikt", "w1"), pack("new", "n1"),
                    pack("top_nopic", "t1", zim="top", vectors={"url": "v"}), dict(pack("es_mini", "e1"), description="D"))
    holds = [{"zim": "wikt", "ids": ["wikt"], "from": "2026-08", "to": "2026-11", "reasons": ["mirror"], "held": True, "text": ""},
             {"zim": "top", "ids": ["top_nopic"], "from": "2026-08", "to": "2026-11", "reasons": ["vectors"], "held": True, "text": ""}]
    found = upkeep.compare(published, candidate, holds)
    assert kinds(found) == [("copy-changed", ("es_mini",)), ("pack-added", ("new",)), ("pack-removed", ("gone",)),
                            ("snapshot-held-mirror", ("wikt",)), ("snapshot-held-vectors", ("top_nopic",)),
                            ("snapshot-ready", ("cook",))]
    ready = next(f for f in found if f["kind"] == "snapshot-ready")
    assert ready["group"] == "ready" and "2026-08 → 2026-11 (+0.50 GB)" in ready["summary"]
    assert next(f for f in found if f["kind"] == "snapshot-held-vectors")["group"] == "needs-neal"


def test_compare_flags_dropped_vectors_forced_moves_and_repo_changes():
    published = cat(pack("xkcd", "x1", timeIndex={"url": "t"}), presets=[{"id": "a", "items": []}])
    candidate = cat(pack("xkcd", "x2", "2026-11"), presets=[{"id": "a", "items": ["b"]}])
    holds = [{"zim": "xkcd", "ids": ["xkcd"], "from": "2026-08", "to": "2026-11", "reasons": ["timeIndex"], "held": False, "text": ""}]
    found = upkeep.compare(published, candidate, holds)
    assert kinds(found) == [("derived-dropped", ("xkcd",)), ("repo-change", ()), ("snapshot-forced", ("xkcd",))]
    assert "presets" in next(f for f in found if f["kind"] == "repo-change")["summary"]


def test_compare_names_held_and_dropped_sidecars_by_kind():
    published = cat(pack("wp", "a", zim="wp", sidecars=[{"kind": "gqid", "url": "q"}]),
                    pack("cl", "c", sidecars=[{"kind": "glink", "url": "l"}]))
    candidate = cat(pack("wp", "a", zim="wp", sidecars=[{"kind": "gqid", "url": "q"}]), pack("cl", "c"))
    holds = [{"zim": "wp", "ids": ["wp"], "from": "2026-10", "to": "2026-11", "reasons": ["gqid"], "held": True, "text": ""}]
    found = upkeep.compare(published, candidate, holds)
    assert kinds(found) == [("derived-dropped", ("cl",)), ("snapshot-held-sidecar", ("wp",))]
    held = next(f for f in found if f["kind"] == "snapshot-held-sidecar")
    assert "gqid sidecar" in held["summary"] and held["action"] == "rebuild-sidecar"


def test_compare_names_withdrawn_packs_once():
    held = {"zim": "cook", "ids": ["cook"], "from": "2026-08", "to": None, "reasons": ["withdrawn"], "held": True}
    assert kinds(upkeep.compare(cat(pack("cook", "c1")), cat(pack("cook", "c1")), [held])) == [("pack-withdrawn", ("cook",))]
    gone = {**held, "held": False}
    assert kinds(upkeep.compare(cat(pack("cook", "c1")), cat(), [gone])) == [("pack-removed", ("cook",))]


def test_every_sidecar_kind_has_a_build_and_a_check():
    import json
    from pathlib import Path
    kinds_ = json.loads((Path(__file__).resolve().parents[1] / "sidecar" / "kinds.json").read_text())
    for kind, k in kinds_.items():
        if kind.startswith("_"):
            continue
        assert {"build", "check", "inputs", "gpu"} <= k.keys(), kind
        assert "{zim}" in k["build"] and "{out}" in k["build"], kind


def test_budget_findings_use_catalog_gens_budgets(monkeypatch):
    monkeypatch.setattr(upkeep.cg, "TIER_BUDGETS", {"en": (18e9, 107e9)})
    monkeypatch.setattr(upkeep.cg, "tier_sizes", lambda c, lang: {"All": (17e9, 108e9)})
    [f] = upkeep.budget_findings(cat())
    assert f["kind"] == "budget-over" and "Comprehensive is 108.0 GB, over its 107 GB budget" in f["summary"]


def test_link_findings_split_published_from_candidate():
    published = cat(pack("a", "1"), pack("b", "2"))
    candidate = cat(pack("a", "1"), pack("b", "3", "2026-11"))
    dead = {"https://dl.example/a_2026-08.zim", "https://dl.example/b_2026-11.zim"}
    found = upkeep.link_findings(published, candidate, status=lambda u: 404 if u in dead else 200, sleep=lambda s: None)
    assert kinds(found) == [("candidate-dead-link", ("b",)), ("dead-link", ("a",))]


def test_check_writes_findings_report_and_candidate(tmp_path, monkeypatch):
    monkeypatch.setattr(upkeep.cg, "tier_tables", lambda c: ["", "Readiness tiers in en: ..."])
    published = cat(pack("cook", "c1"))
    (tmp_path / "pub.json").write_text(json.dumps(published))
    (tmp_path / "cur.json").write_text("{}")

    def build(curated, report, previous, status, holds):
        report.append("built")
        return cat(pack("cook", "c2", "2026-11"))

    found = upkeep.check(tmp_path / "out", tmp_path / "pub.json", tmp_path / "cur.json", build=build, today=LONG_AGO,
                         status=lambda u: 200, sleep=lambda s: None, bookpacks=lambda *a: [], vendor=lambda pins: [])
    assert kinds(found) == [("snapshot-ready", ("cook",))]
    data = json.loads((tmp_path / "out/findings.json").read_text())
    assert data["findings"][0]["action"] == "apply-candidate" and data["links"] == 1
    assert json.loads((tmp_path / "out/candidate.json").read_text())["packs"][0]["sha256"] == "c2"
    assert (tmp_path / "out/candidate-report.txt").read_text() == "built\n\nReadiness tiers in en: ...\n"
    md = (tmp_path / "out/report.md").read_text()
    assert "Ready to apply: 1" in md and "**snapshot-ready**: cook: 2026-08 → 2026-11" in md


def test_check_reports_a_failed_build_and_still_checks_links(tmp_path):
    (tmp_path / "pub.json").write_text(json.dumps(cat(pack("cook", "c1"))))
    (tmp_path / "cur.json").write_text("{}")

    def build(*a, **k):
        raise SystemExit("preset starter lists unknown items ['gone']")

    found = upkeep.check(tmp_path / "out", tmp_path / "pub.json", tmp_path / "cur.json", build=build, today=LONG_AGO,
                         status=lambda u: 404, sleep=lambda s: None, bookpacks=lambda *a: [], vendor=lambda pins: [])
    assert kinds(found) == [("build-failed", ()), ("dead-link", ("cook",))]
    assert not (tmp_path / "out/candidate.json").exists()
    assert "unknown items" in (tmp_path / "out/report.md").read_text()


DUE = datetime.date(2027, 2, 15)


def due_in(days, **extra):
    entry = {"id": "rule", "title": "A rule starts", "date": DUE.isoformat(), "action": "Measure.", **extra}
    return upkeep.deadline_findings([entry], DUE - datetime.timedelta(days=days))


def test_a_deadline_is_raised_from_90_days_ahead_until_its_entry_changes():
    assert due_in(91) == []
    assert due_in(90)[0]["summary"] == "A rule starts: 2027-02-15 (in 90 days). Measure."
    assert due_in(90)[0]["group"] == "needs-neal"
    assert "(today)" in due_in(0)[0]["summary"]
    assert "PASSED 400 days ago" in due_in(-400)[0]["summary"]
    assert "estimated" in due_in(30, estimated=True)[0]["summary"]


def test_the_weekly_check_raises_the_repos_own_deadlines(tmp_path):
    (tmp_path / "pub.json").write_text(json.dumps(cat(pack("cook", "c1"))))
    (tmp_path / "cur.json").write_text("{}")

    def build(*a, **k):
        raise SystemExit("stopped")

    def raised(day):
        found = upkeep.check(tmp_path / "out", tmp_path / "pub.json", tmp_path / "cur.json", build=build, today=day,
                             status=lambda u: 200, sleep=lambda s: None, bookpacks=lambda *a: [], vendor=lambda pins: [])
        return [f["ids"] for f in found if f["kind"] == "deadline"]

    entries = json.loads((upkeep.REPO_ROOT / "docs/deadlines.json").read_text())["deadlines"]
    assert len({e["id"] for e in entries}) == len(entries)
    assert all(e["title"] and e["action"] and e["source"] for e in entries)
    dates = sorted((datetime.date.fromisoformat(e["date"]), e["id"]) for e in entries)
    first, last = dates[0], dates[-1]
    assert raised(first[0] - datetime.timedelta(days=91)) == []
    assert raised(first[0] - datetime.timedelta(days=90))[0] == [first[1]]
    assert first[0].isoformat() in (tmp_path / "out/report.md").read_text()
    assert raised(last[0]) == [[i] for _, i in dates]


def test_every_kind_has_a_playbook_in_the_readme():
    readme = (upkeep.HERE / "README.md").read_text()
    for kind, (group, action) in upkeep.KINDS.items():
        assert group in upkeep.GROUPS
        assert f"`{kind}`" in readme, kind
        name = action.split(" ")[0]
        if name != "none:":
            assert f"### {name}" in readme, name


# ---------- Plan KB2: book packs ----------

def test_the_audit_rule_tells_a_book_bundle_from_a_site():
    assert upkeep.looks_like_books({"application/pdf": 24, "text/html": 2})[0]            # a container
    assert upkeep.looks_like_books({"application/epub+zip": 5165, "text/html": 5724})[0]  # one page per book
    assert not upkeep.looks_like_books({"application/pdf": 27202, "text/html": 66886})[0]  # PDFs of a site's pages
    assert not upkeep.looks_like_books({"application/pdf": 2, "text/html": 1})[0]


def test_a_new_book_bundle_is_a_candidate_unless_known():
    published = cat(pack("site", "s1"))
    candidate = cat(pack("site", "s1"), pack("manuals", "m1"), pack("sheets", "x1"), pack("known", "k1"),
                    pack("gut", "g1", content="books"))
    counters = {"manuals": {"application/pdf": 40, "text/html": 3}, "sheets": {"application/pdf": 9, "text/html": 4},
                "known": {"application/pdf": 50, "text/html": 1}, "gut": {"application/epub+zip": 9}}
    config = {"packs": {"known": {}}, "notBooks": {"sheets": "scores"}}
    found = upkeep.bookpack_findings(published, candidate, [], config,
                                     probe=lambda u: counters[u.split("/")[-1].split("_")[0]])
    assert kinds(found) == [("bookpack-candidate", ("manuals",))]
    assert "40 PDF/EPUB files beside 3 HTML pages" in found[0]["summary"]


def test_a_held_manifest_that_drifts_or_breaks_is_reported_and_a_clean_one_isnt():
    published = cat(pack("milmed", "a", "2026-10", sidecars=[{"kind": "gbooks", "url": "https://r/milmed.gbooks"}]))
    candidate = cat(pack("milmed", "a", "2026-10"))
    hold = {"held": True, "zim": "milmed", "ids": ["milmed"], "from": "2026-10", "to": "2026-12", "reasons": ["gbooks"],
            "toUrl": "https://dl.example/milmed_2026-12.zim", "toSha256": "b"}
    config = {"packs": {"milmed": {"extractor": "zimit-index"}}}
    calls = []

    def rebuild(name, url, cfg, previous_url):
        calls.append((name, url, previous_url))
        return (["2 books lost (keys gone): 'A', 'B'"], 22)

    found = upkeep.bookpack_findings(published, candidate, [hold], config, probe=None, rebuild=rebuild)
    assert calls == [("milmed", "https://dl.example/milmed_2026-12.zim", "https://r/milmed.gbooks")]
    assert kinds(found) == [("bookpack-drift", ("milmed",))] and "2 books lost" in found[0]["summary"]
    assert upkeep.bookpack_findings(published, candidate, [hold], config, rebuild=lambda *a: ([], 24)) == []

    def broken(*a):
        raise ValueError("no pages")

    found = upkeep.bookpack_findings(published, candidate, [hold], config, rebuild=broken)
    assert "builder failed on 2026-12: no pages" in found[0]["summary"]
