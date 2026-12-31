import json
import pathlib
import sys

import pytest

HERE = pathlib.Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))
sys.path.append(str(HERE.parents[1] / "eval"))

import build  # tools/cards/build.py (on sys.path first, ahead of tools/vectors/build.py)

LONG = "A novel about a boy who goes to sea and comes back changed. " * 3


def book(i, **more):
    return dict({"id": i, "title": i.title(), "author": "A. Writer", "language": "en"}, **more)


def run(books, qids, overrides, records, texts):
    items = {"en": ({int(r["q"][1:]): r for r in records}, {r["t"]: r for r in records})}
    return build.review(books, qids, overrides, items, lambda lang, title: texts.get(title))


def test_an_override_wins_over_the_automatic_match_and_a_block_leaves_no_card():
    records = [{"q": "Q1", "t": "Wrong", "P31": []}, {"q": "Q2", "t": "Right_one", "P31": []}]
    overrides = {"a": {"article": "Right one", "reason": "r"}, "b": {"block": True, "reason": "r"}}
    rows, problems = run([book("a"), book("b")], {"a": {"qid": 1}, "b": {"qid": 1}}, overrides, records,
                         {"Wrong": LONG, "Right_one": LONG})
    assert problems == []
    assert (rows[0]["article"], rows[0]["qid"]) == ("Right_one", 2)
    assert rows[1]["intro"] is None


def test_the_build_stops_on_a_person_a_short_introduction_and_a_missing_override_article():
    records = [{"q": "Q1", "t": "Writer", "P31": ["Q5"]}, {"q": "Q2", "t": "Stub", "P31": []}]
    _, problems = run([book("a"), book("b"), book("c")], {"a": {"qid": 1}, "b": {"qid": 2}},
                      {"c": {"article": "Gone", "reason": "r"}}, records, {"Writer": LONG, "Stub": "A poem."})
    assert len(problems) == 3
    assert "person" in problems[0] and "not accepted" in problems[1] and "not in the ZIM" in problems[2]
    _, accepted = run([book("b")], {"b": {"qid": 2}}, {"b": {"accept_short": True, "reason": "r"}}, records, {"Stub": "A poem."})
    assert accepted == []


def test_an_override_for_an_unknown_book_or_without_a_reason_stops():
    with pytest.raises(SystemExit, match="doesn't have"):
        run([book("a")], {}, {"z": {"block": True, "reason": "r"}}, [], {})
    with pytest.raises(SystemExit, match="no reason"):
        run([book("a")], {}, {"a": {"block": True}}, [], {})


def test_the_committed_overrides_name_catalog_books_and_give_reasons():
    books = json.loads(build.CATALOG.read_text(encoding="utf-8"))["books"]
    build.check_overrides(json.loads(build.OVERRIDES.read_text(encoding="utf-8"))["books"], books)


def test_the_introduction_is_the_lead_paragraphs_without_boxes_notes_or_pronunciations():
    html = ('<section data-mw-section-id="0"><div role="note" class="hatnote"><p>Not to be confused.</p></div>'
            '<div class="quotebox"><blockquote><p>A quotation.</p></blockquote></div><table><tr><td><p>Infobox</p></td></tr></table>'
            '<p></p><p><i>Iliad</i> (/ˈɪliəd/; Ancient Greek: Ἰλιάς, romanized: Iliás; lit. \'[a poem] about Troy\') is an epic.<sup>[1]</sup></p>'
            '</section><section data-mw-section-id="1"><h2>Plot</h2><p>Later.</p></section>')
    assert build.introduction(html) == "Iliad (lit. '[a poem] about Troy') is an epic."


def test_sentences_cut_and_excerpt():
    text = "Mr. J. Smith wrote it. It is long. It ends."
    assert build.sentences(text) == ["Mr. J. Smith wrote it.", "It is long.", "It ends."]
    assert build.cut(text, 2) == "Mr. J. Smith wrote it. It is long."
    assert build.cut(text, None) == text
    assert build.excerpt(text, 35) == "Mr. J. Smith wrote it. It is long."
    assert build.excerpt("word " * 100, 20).endswith("…")


def test_the_evaluation_strips_openings_finds_cue_words_and_counts_works_once():
    ev = pytest.importorskip("book_cards")  # needs numpy
    assert ev.stripped("book about boy never growing up") == "boy never growing up"
    assert ev.stripped("novela de teatro") == "novela de teatro"
    for asks in ("book about boy never growing up", "Tales of the sea", "una obra de teatro sobre celos", "CUENTOS de hadas"):
        assert ev.cue(asks), asks
    for other in ("history of whales", "who wrote Hamlet", "what does the author say", "la obra de Darwin", "playful otters"):
        assert not ev.cue(other), other
    assert ev.rank([0.9, 0.8, 0.7], ["Q1", "Q1", "Q2"], {"Q2"}) == 2
    assert ev.found(1, 0.5, 3) == 0.5 and ev.found(4, 0.5, 3) == 0.5 * 7 / 8
