import pytest

import transcribed
from gutenberg import CleaningError
from sources import FetchError, TranscribedSource

PGA = b"""<html><body><!--ebook header include--><table><tr><td>Project Gutenberg Australia</td></tr></table>
<!--END ebook header include--><pre>Title: A Made-Up Book. Licence.</pre><p>Production Notes:</p><p>A note on the file.</p>
<h1>A MADE-UP BOOK</h1><h2>ANN AUTHOR</h2><h3>CONTENTS</h3><center><big>I</big></center>
<h3>I</h3><p>One <a href="https://example.org">link</a><img src="x.png">.</p><p>The last words.</p>
<h3>THE END</h3>
<!--ebook footer include--><p>This site is full of FREE ebooks</p><!--END ebook header include--></body></html>"""

FADED = b"""<html><body><p>* A Distributed Proofreaders Canada eBook *</p><div class='lgl'><p>Title: Made Up</p></div>
<p>This ebook was produced by Some One</p><figure><img src="cover.jpg"></figure><h1>I</h1><p>The last words.</p>
<h1>Transcriber\xe2\x80\x99s Notes</h1><p>One correction.</p><p class='noindent'>[The end of <span>Made Up</span> by Ann Author]</p>
</body></html>"""


def pga(html=PGA, starts="A MADE-UP", ends="The last words. THE END", **extra):
    return transcribed.clean(html, "pga", starts, ends, "Ann Author", **extra).body


def test_pga_keeps_only_the_book():
    body = pga()
    text = " ".join(body.get_text(" ").split())
    assert text.startswith("A MADE-UP BOOK") and text.endswith("The last words. THE END")
    assert not body.find(["img", "a", "pre", "center", "big"])
    assert [h.get_text() for h in body.find_all(["h1", "h2", "h3"])] == ["A MADE-UP BOOK", "I"]


def test_pga_heading_names_a_book_without_headings():
    assert pga(heading="A Made-Up Book").contents[0].name == "h2"


def test_faded_page_keeps_only_the_book():
    body = transcribed.clean(FADED, "fadedpage", None, "The last words.", "Ann Author").body
    assert " ".join(body.get_text(" ").split()) == "I The last words."


@pytest.mark.parametrize("change", [
    dict(ends="Other words."),
    dict(starts="No such words"),
    dict(html=PGA.replace(b"ebook footer include", b"nothing")),
    dict(html=PGA.replace(b"The last words.", b"See gutenberg.net.au. The last words.")),
])
def test_a_changed_or_cut_off_source_fails(change):
    with pytest.raises(CleaningError):
        pga(**change)


def test_a_fetched_page_is_cached_and_a_partial_one_refused(tmp_path):
    asked = []
    ts = TranscribedSource(tmp_path, fetch=lambda url: asked.append(url) or PGA, delay_s=0)
    assert ts.html("pga", "ebooks02/0000001") == ts.html("pga", "ebooks02/0000001") == PGA
    assert asked == ["https://gutenberg.net.au/ebooks02/0000001h.html"]
    with pytest.raises(FetchError):
        TranscribedSource(tmp_path, faded_fetch=lambda url: b"<html>cut", delay_s=0).html("fadedpage", "20000001")
