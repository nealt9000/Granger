"""Text-file structure put back: the Analects' and the Tao Te Ching's real source, scripture refs, note marks."""
from bs4 import BeautifulSoup

import textfix
from conftest import FIXTURES


def body_of(html):
    return BeautifulSoup(f"<div id='b'>{html}</div>", "lxml").find(id="b")


def fixture(name):
    return body_of((FIXTURES / "textfix" / name).read_text())


def flat(tag):
    return " ".join(tag.get_text().split())


def test_analects_hidden_starts_split_page_breaks_join_and_labels_promote():
    body = fixture("analects-book1.html")
    counts = textfix.restore(body, min_hidden=5)
    assert counts["split"] >= 20 and counts["joined"] >= 1
    textfix.promote(body)
    assert body.find("h2").get_text() == "Book I. Hsio R." or flat(body.find("h2")).startswith("CONFUCIAN")
    chapters = [flat(h) for h in body.select("h3.gx-chap")]
    assert chapters[:4] == ["Chapter 1", "Chapter 2", "Chapter 3", "Chapter 4"]
    # Chapter II verse 2 was split by a page break: one paragraph again, with its number set apart
    verse = next(p for p in body.find_all("p") if "superior man bends" in p.get_text())
    assert verse.select_one(".gx-n").get_text() == "2" and "That being established" in verse.get_text()
    assert "CHAP." not in body.get_text()
    third = body.select("h3.gx-chap")[2].find_next("p")
    assert flat(third).startswith("The Master said, 'Fine words")  # no verse number: a one-verse chapter


def test_a_book_with_too_few_hidden_starts_or_pretty_printed_html_is_left_alone():
    body = fixture("tao-1-4.html")  # every line indented: pretty-printing, not hidden starts
    assert textfix.restore(body) == {"hidden": 0, "split": 0, "joined": 0}


def test_tao_chapters_from_its_numbers():
    body = fixture("tao-1-4.html")
    textfix.promote(body)
    assert [flat(h) for h in body.select(".gx-chap")] == ["Chapter 1", "Chapter 2", "Chapter 3", "Chapter 4"]
    first = body.select_one(".gx-chap").find_next("p")
    assert first.select_one(".gx-n").get_text() == "1" and "gx-v" in first["class"]
    assert flat(first).startswith("1 The Tao that can be trodden")


def test_verse_refs_start_their_own_paragraphs():
    body = body_of("<p>36:15 These were dukes of the sons of Esau: duke Kenaz, 36:16 Duke Korah, duke Gatam.</p>"
                   "<p>1:1. In the beginning God created heaven, and earth.</p>")
    assert textfix.verse_refs(body) == 3
    paras = body.find_all("p")
    assert [p.select_one(".gx-n").get_text() for p in paras] == ["36:15", "36:16", "1:1"]
    assert flat(paras[1]) == "36:16 Duke Korah, duke Gatam."


def test_glued_note_marks():
    body = body_of("<p>the prophets before thee,g and have firm assurance of the life to come:h these</p>")
    assert textfix.note_markers(body, "letters") == 2
    assert [s.get_text() for s in body.select("sup.gx-ref")] == ["g", "h"]
    body = body_of("<p>Did he not find thee an orphan2 and gave thee a home? In 1910 the</p>")
    assert textfix.note_markers(body, "digits") == 1 and body.sup.get_text() == "2"


def test_angle_bracket_note_marks():
    body = body_of("<h3>THE TALE.&lt;l&gt;</h3><h3>THE PROLOGUE &lt;1&gt;</h3><p>I halse* thee,      *implore &lt;12&gt;<br>\n"
                   "&lt;2&gt; reasons are &lt;See note 21&gt;</p><p>numbers in angle brackets thus: &lt;1&gt;.</p>"
                   '<p><a href="#c">COURT OF LOVE &lt;1&gt;</a></p>')
    assert textfix.note_markers(body, "angles") == 5
    assert [s.get_text() for s in body.select("sup.gx-ref")] == ["1", "1", "12", "2", "1"]
    assert flat(body.find_all("h3")[1]) == "THE PROLOGUE1"
    assert "*implore<sup" in str(body) and "&lt;See note 21&gt;" in str(body)
    assert flat(body.find_all("p")[1]).endswith("thus: <1>.")


def test_a_paragraph_without_a_hidden_start_keeps_its_inline_tags():
    html = '<p><a id="n1"></a><a href="#r1">[D]</a> Life of <i>Goethe</i>.</p>'
    body = body_of(html)
    assert textfix._split(body.p) == 0 and str(body.p) == html
    body = body_of("<p>One <i>two</i>\n    Three <b>four</b></p>")
    assert textfix._split(body.p) == 1
    assert [str(p) for p in body.find_all("p")] == ["<p>One <i>two</i></p>", "<p>    Three <b>four</b></p>"]


def test_an_anchor_before_a_hidden_start_stays_with_its_paragraph():
    lines = "".join(f"line {i}\n    Hidden start {i}\n" for i in range(3))
    body = body_of(f'<p><a id="n1"></a>\n    {lines}</p>')
    textfix._split(body.p)
    assert body.find(id="n1").find_parent("p").get_text().strip()


def test_ids_of_joined_and_relabelled_paragraphs_stay():
    body = body_of('<p>36:14 One. <a id="x"></a></p><p><a id="y"></a> 36:15 These were dukes. 36:16 Duke Korah.</p>')
    textfix.verse_refs(body)
    assert body.find(id="y").find_parent("p").select_one(".gx-n").get_text() == "36:15"
    body = body_of('<p>CHAP. I. Words.</p><p id="c2"><a id="c2a"></a>CHAP. II.</p><p>More.</p>')
    textfix.promote(body)
    assert body.find(id="c2").parent.get_text() == body.find(id="c2a").parent.get_text() == "Chapter 2"


def test_summa_questions_become_headings_and_a_lost_one_is_restored():
    body = body_of('<h5>TREATISE ON MAN</h5><h5>QUESTION 1</h5><p>OF GOD<br/>(In Ten Articles)</p>'
                   '<p>FIRST ARTICLE [I, Q. 1, Art. 1]</p><h5>QUESTION 1</h5><p>Whether?</p>'
                   '<p>ON FATE (In Four Articles)</p><p>We come to fate.</p><p>FIRST ARTICLE [I, Q. 2, Art. 1]</p>')
    assert textfix.questions(body) == 2
    assert [h.get_text() for h in body.find_all("h2")] == ["Question 1", "Question 2"]
    assert body.find_all("h2")[1].find_next_sibling().get_text() == "ON FATE (In Four Articles)"
