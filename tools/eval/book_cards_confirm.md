# GRA-226: confirmation run of book cards (written before any scoring)

One run, on new description queries, `dataset/describe-cue-confirm.json`: 80 queries with a cue word, all about books
that have a card, none about a work that `describe-dev.json` asks for. Plot 20, theme 20, character 21, setting 19;
English 60, Spanish 20; well-known 40, minor 40. They were written from general knowledge and the catalog's titles and
authors, without opening card texts, Wikipedia introductions, book text, the old queries, per-query results or ranks
(of the old set only the book ids were read, to avoid them). Their author had seen the earlier runs' totals in the ticket.

**Variant, fixed now:** introductions cut to 4 sentences, no title-and-author cards.

**Unchanged:** the cue rule (in `book_cards.py`), no similarity threshold, the "a book about" opening stripped before
embedding, one row per work, body text ranked by each book's best chunk.

**PASS only if all three:**

1. on the new cue queries whose book has a card, cards top-3 is at least body text's top-3;
2. Peter Pan is in the cards' top 3 for "book about boy never growing up";
3. at most 5% of the factual dev questions have a cue word.

Checks 2 and 3 reuse data already seen (both passed before), so only check 1 is a new confirmation.

No query edits, variant changes or reruns for a better score. A rerun is allowed only for a crash or a bug, and is
reported.

    vault lock gpu GRA-226 -- python tools/eval/book_cards.py WORK --vectors DIR... \
        --queries tools/eval/dataset/describe-cue-confirm.json --sentences 4
