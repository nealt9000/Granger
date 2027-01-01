import pytest
from bs4 import BeautifulSoup

import compiled


def body(html):
    return BeautifulSoup(f"<div>{html}</div>", "lxml").find("div")


def test_insert_preface_goes_before_the_named_heading_at_its_level():
    work = body('<p>Dedication</p><div class="pg_body_wrapper"><a id="C"></a></div><h2>Contents</h2>')
    compiled.insert_preface(work, body("<p>Why this book</p>"), "C")
    assert " ".join(work.get_text(" ").split()) == "Dedication Preface Why this book Contents"
    assert work.find(id="preface").name == "h2"


def test_insert_preface_fails_when_the_heading_is_gone():
    with pytest.raises(ValueError):
        compiled.insert_preface(body("<p>x</p>"), body("<p>y</p>"), "C")
