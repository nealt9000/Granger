# Book cards (GRA-226)

One search vector per catalog book, from its title, author and Wikipedia introduction, so that a description ("a boy who
never grows up") can find a book whose own text doesn't say it that way. This folder builds them; nothing in the app reads
them yet.

```
P=~/.venvs/granger-vectors/bin/python        # tools/vectors' environment
$P tools/cards/build.py review WORK --items en=items-enwiki.jsonl es=items-eswiki.jsonl \
    --zim en=wikipedia_en_all_mini.zim es=wikipedia_es_all_mini.zim
# read all of WORK/review.tsv, fix matches in overrides.json, run review again
vault lock gpu GRA-226 -- $P tools/cards/build.py pack WORK --sentences N     # add --title-cards if the eval chose them
# upload WORK/out/book-cards.gvec and book-cards.json to a release, then:
python3 tools/catalog-gen/catalog_gen.py cards --descriptor WORK/out/book-cards.release.json --release-url URL catalog/catalog.json
```

`catalog_gen.py build` does not carry `bookCards` over: run `cards` again after a rebuild.

## Matching
Book → Wikidata ID (`tools/links/classics-qid.json`) → the article in the book's own language → its introduction from the
local "mini" ZIM. `overrides.json` corrects, adds or blocks a match, and wins; every entry has a reason. Never write a
description by hand. A collection without an article has no card.

The review stops on an article about a person, an override naming an unknown book or an article the ZIM lacks, and an
introduction under 150 characters that `accept_short` hasn't accepted.

## Licence
Wikipedia text is CC BY-SA 4.0. `book-cards.json` names the source, licence and ZIM dates, links each article, and says the
excerpts are shortened.

## Measurement
`tools/eval/book_cards.py` compares the variants against ranking by body text on `tools/eval/dataset/describe-dev.json`.
Tests: `pytest tools/cards/tests`.

The first gate, with a similarity threshold to keep books out of factual searches, failed: the threshold also hid most
cards. The second (option 1) shows cards only for a search with a cue word (book, novel, story, tale, poem, play; in
Spanish libro, novela, cuento, relato, poema, obra de teatro) and fits no threshold. It passes only if, on cue queries whose
book has a card, cards top-3 is at least body text's; Peter Pan is in the top 3 for "book about boy never growing up"; and at
most 5% of the factual dev questions have a cue word. The script's header has the full rules.
