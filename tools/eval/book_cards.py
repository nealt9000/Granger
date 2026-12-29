#!/usr/bin/env python3
"""Do book cards find a described book better than the book's own text does? (GRA-226)

  vault lock gpu GRA-226 -- book_cards.py WORK --vectors DIR... [--queries FILE] [--sentences N]

The confirmation run on new queries with 4-sentence cards has its own fixed pass mark: book_cards_confirm.md.

WORK is where tools/cards/build.py review wrote intros.jsonl; DIR... hold the catalog books' published .gvec files (found
by name, checked by sha256).

Option 1: cards are shown only for a search with a cue word, and then with no similarity threshold.

Cue rule (on the query as typed, whole words, any case, accents folded): the words of the app's FictionWeight cue lists
that name a kind of work someone can ask to be shown.
- English: book, novel, story, tale, poem, play, singular or plural;
- Spanish: libro, novela, cuento, relato, poema, singular or plural, and "obra(s) de teatro".
The lists' other words are left out: parts of a work (chapter, line, quote...), people (author, poet...), verbs (say,
wrote...) and fields (fiction, literature, poetry...).

Pass mark, written before the run that applies it. All three must hold:
1. on cue queries whose book has a card, cards top-3 is at least body text's top-3;
2. Peter Pan is in the cards' top 3 for "book about boy never growing up";
3. at most 5% of the factual dev questions have a cue word (dev.json items with no book answer, outside the literature,
   who-wrote, bible and philosophy groups).
No threshold is fitted.

As before:
- the query is embedded with its "a book about" opening stripped, as PR 92 does (also reported as typed);
- one row per work (Wikidata ID, else book id); a query is a hit when any of its books' works is in the top k;
- body ranking: each book's best chunk, no threshold, every book downloaded;
- choose the simplest variant (no title cards before title cards; then 2 sentences, 4, whole) whose top-3 count is within
  2 of the best, now counted over the cue queries.

The dev queries and their unfiltered card ranks were already seen in the first run, so this is weaker evidence than a
fresh set.

Also reported, not part of the pass mark: a user with only some books downloaded, each book with the same chance p. Body
text finds only downloaded books; cards cover every book that has one.
"""
import argparse
import json
import math
import re
import sys
import unicodedata
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent
sys.path.append(str(HERE.parent / "cards"))
import build as cards  # tools/cards/build.py

QUERY = "task: search result | query: %s"  # as tools/vectors/recall.py
NOT_FACTUAL = {"literature", "who-wrote", "bible", "philosophy"}
NEAL = "neal"

# The openings of core/research DescriptionQuery.kt (PR 92).
KIND_EN = r"(?:books?|novels?|story|stories|tales?|plays?|poems?)"
KIND_ES = r"(?:obras?\s+de\s+teatro|cuentos?\s+de\s+hadas|libros?|novelas?|cuentos?|obras?)"
OPENINGS = [re.compile(p, re.IGNORECASE) for p in (
    r"^\s*(?:(?:(?:i['’]?m|i\s+am)\s+)?looking\s+for\s+)?(?:(?:a|an|the)\s+)?" + KIND_EN + r"\s+about\s+",
    r"^\s*(?:(?:busco|estoy\s+buscando)\s+)?(?:(?:(?:un|una|el|la)\s+)?" + KIND_ES +
    r"\s+(?:sobre|acerca\s+de)|(?:un|una)\s+" + KIND_ES + r"\s+de(?!\s+(?:teatro|hadas)(?![^\W\d_])))\s+")]
STOPWORDS = set("a an the of in on to and or is are was who what that with for his her its their about by from "
                "el la los las un una de del en y o que con por para su sus sobre se al es".split())

CUE = re.compile(r"(?<!\w)(?:books?|novels?|story|stories|tales?|poems?|plays?|libros?|novelas?|cuentos?|relatos?|poemas?|"
                 r"obras?\s+de\s+teatro)(?!\w)")


def cue(query):
    """Whether the search asks for a work, by the cue rule above."""
    folded = "".join(c for c in unicodedata.normalize("NFD", query.lower()) if not unicodedata.combining(c))
    return bool(CUE.search(folded))


def found(rank, p, k):
    """The chance that a book at [rank] among all books is downloaded and in the top k of those downloaded."""
    above = rank - 1
    return p * sum(math.comb(above, n) * p ** n * (1 - p) ** (above - n) for n in range(min(above, k - 1) + 1))


def stripped(query):
    for opening in OPENINGS:
        m = opening.match(query)
        if m:
            rest = query[m.end():]
            words = [w for w in re.findall(r"\w+", rest.lower()) if w not in STOPWORDS]
            return rest if len(words) >= 2 else query
    return query


def factual(items):
    return [x for x in items if x["group"] not in NOT_FACTUAL
            and not any(str(a.get("source", "")).startswith("book:") for a in x.get("answers") or [])]


def rank(scores, works, wanted):
    """1-based rank of the best wanted work; None when none of them has a row."""
    best = {}
    for s, w in zip(scores, works):
        if s > best.get(w, -1e9):
            best[w] = s
    for n, w in enumerate(sorted(best, key=lambda w: -best[w]), 1):
        if w in wanted:
            return n
    return None


def at(ranks, k):
    return sum(r is not None and r <= k for r in ranks)


def body_scores(catalog, folders, queries, gvec, sha256):
    """[queries × books] best chunk score, and the book ids of the columns."""
    files = {p.name: p for folder in folders for p in Path(folder).rglob("*.gvec")}
    ids, columns = [], []
    for book in catalog["books"]:
        v = book["vectors"]
        path = files.get(v["url"].rsplit("/", 1)[1])
        if path is None or sha256(path) != v["sha256"]:
            candidates = [p for folder in folders for p in Path(folder).rglob(v["url"].rsplit("/", 1)[1])]
            path = next((p for p in candidates if sha256(p) == v["sha256"]), None)
        if path is None:
            raise SystemExit("no local copy of the published vectors of %s" % book["id"])
        _, q, scales, _, _ = gvec.read(path)
        ids.append(book["id"])
        columns.append(np.array([gvec.int8_scores(query, q, scales).max() for query in queries]))
    return np.stack(columns, axis=1), ids


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("work")
    ap.add_argument("--vectors", nargs="+", required=True)
    ap.add_argument("--queries", default=str(HERE / "dataset/describe-dev.json"))
    ap.add_argument("--sentences", type=int, help="score only this variant, without title cards (book_cards_confirm.md)")
    a = ap.parse_args()
    vb, gvec = cards.vectors_module("build"), cards.vectors_module("gvec")
    catalog = json.loads(cards.CATALOG.read_text(encoding="utf-8"))
    rows = [json.loads(l) for l in (Path(a.work) / "intros.jsonl").open(encoding="utf-8")]
    work_of = {r["id"]: "Q%d" % r["qid"] if r["qid"] else r["id"] for r in rows}
    dev = json.loads(Path(a.queries).read_text(encoding="utf-8"))
    every = json.loads((HERE / "dataset/dev.json").read_text(encoding="utf-8"))
    questions = factual(every)

    from sentence_transformers import SentenceTransformer
    model = SentenceTransformer(vb.MODEL, device="mps")
    model.max_seq_length = 2048

    def embed(texts):
        return gvec.truncate(vb.encode(model, texts), 256)

    qv = embed([QUERY % stripped(x["query"]) for x in dev])
    raw = embed([QUERY % x["query"] for x in dev])

    body, body_ids = body_scores(catalog, a.vectors, list(qv) + list(raw), gvec, vb.sha256)
    body_works = [work_of[i] for i in body_ids]
    wanted = [{work_of[b] for b in x["books"]} for x in dev]
    body_rank = [rank(body[i], body_works, wanted[i]) for i in range(len(dev))]

    have_intro = {r["id"] for r in rows if r["intro"]}
    neal = next(i for i, x in enumerate(dev) if x["id"] == NEAL)
    queries = [i for i in range(len(dev)) if i != neal]
    cued = [i for i in queries if cue(dev[i]["query"])]
    bare = [i for i in queries if i not in cued]
    matched = [i for i in cued if have_intro & set(dev[i]["books"])]
    bare_matched = [i for i in bare if have_intro & set(dev[i]["books"])]
    results = []
    for titles in (False,) if a.sentences else (False, True):
        for n in (a.sentences,) if a.sentences else (2, 4, None):
            chosen = [r for r in rows if r["intro"] or titles]
            texts = [cards.card_text(vb.doc_text, r["title"], r["author"], cards.cut(r["intro"], n) if r["intro"] else "")
                     for r in chosen]
            q, scales = gvec.quantize(embed(texts))
            works = [work_of[r["id"]] for r in chosen]
            score = lambda v: gvec.int8_scores(v, q, scales)
            results.append({"titles": titles, "sentences": n, "cards": len(chosen),
                            "rank": [rank(score(qv[i]), works, wanted[i]) for i in range(len(dev))],
                            "raw": [rank(score(raw[i]), works, wanted[i]) for i in range(len(dev))],
                            "best_neal": float(score(qv[neal])[[w in wanted[neal] for w in works]].max())})
    body_raw = [rank(body[len(dev) + i], body_works, wanted[i]) for i in range(len(dev))]

    def count(ranks, ids):
        return "%2d/%2d" % (at([ranks[i] for i in ids], 3), at([ranks[i] for i in ids], 10))

    print("description queries: %d; cue %d (%d with an article card), bare %d (%d with a card)" % (
        len(queries), len(cued), len(matched), len(bare), len(bare_matched)))
    print("counts are top-3/top-10, no threshold")
    print("\nvariant               cards  cue(%d)  cue-matched(%d)  bare(%d)  Neal" % (len(cued), len(matched), len(bare)))
    for r in results:
        print("%-5s %-15s %5d  %s   %s           %s     %s" % (
            r["sentences"] or "whole", "+title cards" if r["titles"] else "", r["cards"], count(r["rank"], cued),
            count(r["rank"], matched), count(r["rank"], bare), r["rank"][neal]))
    print("body text                     %s   %s           %s     %s" % (
        count(body_rank, cued), count(body_rank, matched), count(body_rank, bare), body_rank[neal]))

    best = max(at([r["rank"][i] for i in cued], 3) for r in results)
    pick = next(r for r in results if at([r["rank"][i] for i in cued], 3) >= best - 2)
    print("\nchosen: %s sentences, title cards %s" % (pick["sentences"] or "whole", pick["titles"]))
    print("\ngroup          queries  cards@3 cards@10  body@3 body@10")
    groups = [("kind " + k, lambda x, k=k: x["kind"] == k) for k in ("plot", "theme", "character", "setting")]
    groups += [("lang " + k, lambda x, k=k: x["language"] == k) for k in ("en", "es")]
    groups += [("fame " + k, lambda x, k=k: x["fame"] == k) for k in ("known", "minor")]
    scopes = (("cue, with a card", matched), ("cue, all", cued), ("bare, with a card (cards would not show)", bare_matched),
              ("bare, all (cards would not show)", bare))
    for scope, ids in scopes:
        print("-- " + scope)
        for name, keep in groups + [("total", lambda x: True)]:
            g = [i for i in ids if keep(dev[i])]
            print("%-14s %4d     %4d %6d    %5d %6d" % (name, len(g), at([pick["rank"][i] for i in g], 3),
                  at([pick["rank"][i] for i in g], 10), at([body_rank[i] for i in g], 3), at([body_rank[i] for i in g], 10)))

    print("\nas typed (openings not stripped): cue with a card: cards %s, body %s; cue all: cards %s, body %s" % (
        count(pick["raw"], matched), count(body_raw, matched), count(pick["raw"], cued), count(body_raw, cued)))
    only_cards = sum(pick["rank"][i] is not None and pick["rank"][i] <= 3 and body_rank[i] > 3 for i in matched)
    only_body = sum(body_rank[i] <= 3 and not (pick["rank"][i] is not None and pick["rank"][i] <= 3) for i in matched)
    print("top 3, cue with a card, every book downloaded: only cards %d, only body %d" % (only_cards, only_body))

    print("\nsome books downloaded, expected hits over the %d cue queries (body alone -> body or cards)" % len(cued))
    for p in (0, 0.1, 0.25, 0.5, 1):
        line = []
        for k in (3, 10):
            alone = [found(body_rank[i], p, k) for i in cued]
            both = [1 if pick["rank"][i] is not None and pick["rank"][i] <= k else alone[n] for n, i in enumerate(cued)]
            line.append("top-%d %4.1f -> %4.1f" % (k, sum(alone), sum(both)))
        print("%3d%% downloaded: %s" % (100 * p, "   ".join(line)))

    hits = [x for x in questions if cue(x["question"])]
    share = len(hits) / len(questions)
    print("\nfactual dev questions with a cue word: %d of %d (%.1f%%)" % (len(hits), len(questions), 100 * share))
    for g in sorted({x["group"] for x in every}):
        print("  %-12s factual %d of %d; all dev %d of %d" % (
            g, sum(x["group"] == g for x in hits), sum(x["group"] == g for x in questions),
            sum(x["group"] == g and cue(x["question"]) for x in every), sum(x["group"] == g for x in every)))
    print("  triggered: " + ", ".join(x["id"] for x in hits))

    print("\nPeter Pan for Neal's words: cue %s; cards rank %s (as typed %s, score %.3f); body rank %s (as typed %s)" % (
        cue(dev[neal]["query"]), pick["rank"][neal], pick["raw"][neal], pick["best_neal"], body_rank[neal], body_raw[neal]))
    a3, b3 = at([pick["rank"][i] for i in matched], 3), at([body_rank[i] for i in matched], 3)
    marks = (a3 >= b3, cue(dev[neal]["query"]) and pick["rank"][neal] is not None and pick["rank"][neal] <= 3, share <= 0.05)
    print("\nGATE %s: (1) cue top-3 cards %d vs body %d: %s; (2) Peter Pan rank %s: %s; (3) factual %.1f%%: %s" % (
        "PASS" if all(marks) else "FAIL", a3, b3, marks[0], pick["rank"][neal], marks[1], 100 * share, marks[2]))
    (Path(a.work) / ("eval-%s.json" % Path(a.queries).stem)).write_text(json.dumps({"chosen": {"sentences": pick["sentences"], "titles": pick["titles"]},
        "ids": [x["id"] for x in dev], "cue": [cue(x["query"]) for x in dev], "cards": pick["rank"], "body": body_rank}) + "\n")


if __name__ == "__main__":
    main()
