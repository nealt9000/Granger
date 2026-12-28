import json

import monthly


def descriptor(pid, sha="old", url=None, name="x_2026-09.gvec", count=80_000):
    return {"id": pid, "sourceSha256": sha, "url": url, "fileName": name, "count": count}


def test_a_job_is_a_descriptor_behind_kiwix():
    pins = {"wikipedia_en_a": {"sha256": "new"}}
    found = [("vectors", "p", descriptor("wikipedia_en_a")), ("gqid", "q", descriptor("wikipedia_en_gone"))]
    assert [j["kind"] for j in monthly.jobs_of(found, pins, {})] == ["vectors"]


def test_a_current_descriptor_is_no_job_and_a_half_done_one_is():
    pins = {"wikipedia_en_a": {"sha256": "new"}}
    current = [("vectors", "p", descriptor("wikipedia_en_a", "new", url="https://host/x"))]
    published = [("gqid", "p", descriptor("wikipedia_en_a", "new", name="pub.gqid"))]
    half = [("vectors", "p", descriptor("wikipedia_en_a", "new"))]
    assert monthly.jobs_of(current, pins, {}) == []
    assert monthly.jobs_of(published, pins, {"urls": ["https://host/pub.gqid"]}) == []
    assert len(monthly.jobs_of(half, pins, {})) == 1


def test_estimate_counts_each_download_once_and_scales_chunks(tmp_path):
    pin = {"id": "a", "snapshotDate": "2026-12-01", "sizeBytes": 2_000}
    jobs = [{"kind": k, "id": "a", "pin": pin, "old": descriptor("a")} for k in ("vectors", "gqid")]
    assert monthly.estimate(jobs, {"packs": [{"id": "a", "sizeBytes": 1_000}]}, tmp_path) == (2_000, 2.0)
    monthly.zim_path(tmp_path, pin).write_bytes(b"")
    assert monthly.estimate(jobs, {"packs": []}, tmp_path) == (0, 1.0)


def test_descriptors_skip_the_copies_kept_for_an_old_file(tmp_path):
    folder = tmp_path / "tools/sidecar/releases"
    folder.mkdir(parents=True)
    for name in ("wikipedia_en_a.gqid.json", "wikipedia_en_a.gqid.2026-04.json", "gc-book.glink.json"):
        (folder / name).write_text(json.dumps({"id": "wikipedia_en_a"}))
    assert [p.name for _, p, _ in monthly.descriptors(tmp_path)] == ["wikipedia_en_a.gqid.json"]


def test_left_out_lost_and_held_wikipedia_packs_are_problems():
    clean = "Search vectors left out:\n  none\n\nSidecars left out:\n  none\n"
    held = {"kind": "snapshot-held-vectors", "ids": ["wikipedia_en_a"], "summary": "held"}
    other = {"kind": "snapshot-held-vectors", "ids": ["ifixit_en_all"], "summary": "held"}
    pack = {"id": "wikipedia_en_a", "vectors": {"url": "v"}, "sidecars": [{"kind": "gqid"}]}
    same = {"packs": [pack]}

    def problems(report, findings=(), new=same):
        return monthly.problems(report, list(findings), same, new)

    assert problems(clean, [other]) == []
    assert problems(clean, [held]) == ["snapshot-held-vectors: held"]
    assert problems(clean.replace("  none", "  a: left out", 1)) == ["Search vectors left out: a: left out"]
    assert problems(clean.replace("Sidecars left out:\n  none", "Sidecars left out:\n  b: left out")) == []
    assert problems(clean + "\nTime indexes left out:\n  c: rebuild it\n") == []
    assert problems(clean, new={"packs": [{"id": "wikipedia_en_a"}]}) == [
        "wikipedia_en_a lost its gqid sidecar", "wikipedia_en_a lost its vectors"]
    assert problems("") != []


def test_publish_fields_names_the_new_release(tmp_path):
    built = tmp_path / "w_2026-12-01.gqid"
    built.write_bytes(b"abc")
    path = tmp_path / "w.gqid.json"
    path.write_text(json.dumps(descriptor("w")))
    job = {"kind": "gqid", "descriptor": str(path)}
    for _ in range(2):  # a second run replaces its own link
        monthly.publish_fields(job, built, tmp_path / "out", "2026-12-27")
    d = json.loads(path.read_text())
    assert d["sizeBytes"] == 3 and d["url"].endswith("/sidecars-2026-12-27/w_2026-12-01.gqid")
    published = {"packs": []}
    folder = tmp_path / "root/tools/sidecar/releases"
    folder.mkdir(parents=True)
    d.update(id="wikipedia_en_w", fileName=built.name)
    (folder / "wikipedia_en_w.gqid.json").write_text(json.dumps(d))
    assert [t for t, _ in monthly.uploads(published, tmp_path / "out", tmp_path / "root")] == ["sidecars-2026-12-27"]


def test_upload_command_names_the_repo_so_it_runs_from_any_folder():
    command = monthly.upload_command("sidecars-2026-12-27", ["/a b/one.gqid", "/a b/two.gqid"])
    assert command.startswith("gh release create sidecars-2026-12-27 -R nealt9000/Granger --title ")
    assert command.endswith("'/a b/one.gqid' '/a b/two.gqid'")
