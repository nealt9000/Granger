#!/usr/bin/env python3
"""Do book cards find a described book better than the book's own text does? (GRA-226)

  vault lock gpu GRA-226 -- book_cards.py WORK --vectors DIR...

WORK is where tools/cards/build.py review wrote intros.jsonl; DIR... hold the catalog books' published .gvec files (found
by name, checked by sha256). Compares the introduction cut to 2 sentences, 4 sentences or whole, with and without a
title-and-author card for books that have no article, against ranking by body text.

Fixed before any score was computed:
- the query is embedded with its "a book about" opening stripped, as the app does (also reported as typed);
- one row per work (Wikidata ID, else book id); a query is a hit when any of its books' works is in the top k;
- body ranking: each book's best chunk, no threshold;
- factual questions: dev.json items with no book answer, outside the literature, who-wrote, bible and philosophy groups;
- each variant's threshold is the lowest (step 0.001) at which at most 5% of the factual questions show any card;
- choose the simplest variant (no title cards before title cards; then 2 sentences, 4, whole) whose top-3 count over all
  description queries is within 2 of the best;
- gate, for that variant at its threshold: on queries whose book has a card, top-3 beats body text; Peter Pan is in the
  top 3 for "book about boy never growing up".
"""
import argparse
import json
import math
import re
import sys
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


def threshold(best_scores, share=0.05):
    """The lowest score in steps of 0.001 that at most [share] of the questions reach."""
    allowed = int(math.floor(share * len(best_scores)))
    ordered = sorted(best_scores, reverse=True)
    t = math.floor(ordered[allowed] * 1000) / 1000
    while sum(s >= t for s in ordered) > allowed:
        t = round(t + 0.001, 3)
    return t


def rank(scores, works, wanted, floor=None):
    """1-based rank of the best wanted work among the works scoring at least [floor]; None when none is there."""
    best = {}
    for s, w in zip(scores, works):
        if (floor is None or s >= floor) and s > best.get(w, -1e9):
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
    a = ap.parse_args()
    vb, gvec = cards.vectors_module("build"), cards.vectors_module("gvec")
    catalog = json.loads(cards.CATALOG.read_text(encoding="utf-8"))
    rows = [json.loads(l) for l in (Path(a.work) / "intros.jsonl").open(encoding="utf-8")]
    work_of = {r["id"]: "Q%d" % r["qid"] if r["qid"] else r["id"] for r in rows}
    dev = json.loads((HERE / "dataset/describe-dev.json").read_text(encoding="utf-8"))
    questions = factual(json.loads((HERE / "dataset/dev.json").read_text(encoding="utf-8")))

    from sentence_transformers import SentenceTransformer
    model = SentenceTransformer(vb.MODEL, device="mps")
    model.max_seq_length = 2048

    def embed(texts):
        return gvec.truncate(vb.encode(model, texts), 256)

    qv = embed([QUERY % stripped(x["query"]) for x in dev])
    raw = embed([QUERY % x["query"] for x in dev])
    fv = embed([QUERY % stripped(x["question"]) for x in questions])

    body, body_ids = body_scores(catalog, a.vectors, list(qv) + list(raw), gvec, vb.sha256)
    body_works = [work_of[i] for i in body_ids]
    wanted = [{work_of[b] for b in x["books"]} for x in dev]
    body_rank = [rank(body[i], body_works, wanted[i]) for i in range(len(dev))]

    have_intro = {r["id"] for r in rows if r["intro"]}
    neal = next(i for i, x in enumerate(dev) if x["id"] == NEAL)
    queries = [i for i in range(len(dev)) if i != neal]
    matched = [i for i in queries if have_intro & set(dev[i]["books"])]
    results = []
    for titles in (False, True):
        for n in (2, 4, None):
            chosen = [r for r in rows if r["intro"] or titles]
            texts = [cards.card_text(vb.doc_text, r["title"], r["author"], cards.cut(r["intro"], n) if r["intro"] else "")
                     for r in chosen]
            q, scales = gvec.quantize(embed(texts))
            works = [work_of[r["id"]] for r in chosen]
            score = lambda v: gvec.int8_scores(v, q, scales)
            t = threshold([float(score(v).max()) for v in fv])
            res = {"titles": titles, "sentences": n, "t": t, "cards": len(chosen),
                   "rank": [rank(score(qv[i]), works, wanted[i], t) for i in range(len(dev))],
                   "free": [rank(score(qv[i]), works, wanted[i]) for i in range(len(dev))],
                   "raw": [rank(score(raw[i]), works, wanted[i], t) for i in range(len(dev))],
                   "shown": [q_["group"] for v, q_ in zip(fv, questions) if score(v).max() >= t],
                   "best_neal": float(score(qv[neal])[[w in wanted[neal] for w in works]].max())}
            results.append(res)

    def count(ranks, ids):
        return "%2d/%2d" % (at([ranks[i] for i in ids], 3), at([ranks[i] for i in ids], 10))

    print("factual questions: %d; description queries: %d, %d with an article card" % (len(questions), len(queries), len(matched)))
    print("counts are top-3/top-10")
    print("\nvariant               cards  thresh  all(%d)  matched(%d)  unfiltered-all  Neal  shown" % (len(queries), len(matched)))
    for r in results:
        print("%-5s %-15s %5d  %.3f   %s   %s       %s           %s     %d" % (
            r["sentences"] or "whole", "+title cards" if r["titles"] else "", r["cards"], r["t"], count(r["rank"], queries),
            count(r["rank"], matched), count(r["free"], queries), r["rank"][neal], len(r["shown"])))
    print("body text                              %s   %s                       %s" % (
        count(body_rank, queries), count(body_rank, matched), body_rank[neal]))

    best = max(at([r["rank"][i] for i in queries], 3) for r in results)
    pick = next(r for r in results if at([r["rank"][i] for i in queries], 3) >= best - 2)
    print("\nchosen: %s sentences, title cards %s, threshold %.3f" % (pick["sentences"] or "whole", pick["titles"], pick["t"]))
    print("\ngroup          queries  cards@3 cards@10  body@3 body@10")
    groups = [("kind " + k, lambda x, k=k: x["kind"] == k) for k in ("plot", "theme", "character", "setting")]
    groups += [("lang " + k, lambda x, k=k: x["language"] == k) for k in ("en", "es")]
    groups += [("fame " + k, lambda x, k=k: x["fame"] == k) for k in ("known", "minor")]
    groups += [("framed %s" % k, lambda x, k=k: x["framed"] == k) for k in (True, False)]
    for scope, ids in (("all queries", queries), ("matched queries", matched)):
        print("-- " + scope)
        for name, keep in groups + [("total", lambda x: True)]:
            g = [i for i in ids if keep(dev[i])]
            print("%-14s %4d     %4d %6d    %5d %6d" % (name, len(g), at([pick["rank"][i] for i in g], 3),
                  at([pick["rank"][i] for i in g], 10), at([body_rank[i] for i in g], 3), at([body_rank[i] for i in g], 10)))

    shown = len(pick["shown"]) / len(questions)
    by_group = {g: "%d/%d" % (pick["shown"].count(g), sum(q_["group"] == g for q_ in questions))
                for g in sorted({q_["group"] for q_ in questions})}
    print("\nfactual questions showing a book: %.1f%% %s" % (100 * shown, by_group))
    body_neal_raw = rank(body[len(dev) + neal], body_works, wanted[neal])
    print("Peter Pan for Neal's words: cards rank %s (unfiltered %s, as typed %s, best score %.3f); body rank %s (as typed %s)" % (
        pick["rank"][neal], pick["free"][neal], pick["raw"][neal], pick["best_neal"], body_rank[neal], body_neal_raw))
    print("as typed, all queries: cards %s, body %s" % (count(pick["raw"], queries), count(
        [rank(body[len(dev) + i], body_works, wanted[i]) for i in range(len(dev))], queries)))
    a3, b3 = at([pick["rank"][i] for i in matched], 3), at([body_rank[i] for i in matched], 3)
    ok = a3 > b3 and pick["rank"][neal] is not None and pick["rank"][neal] <= 3
    print("\nGATE %s: matched top-3 cards %d vs body %d; Peter Pan rank %s" % ("PASS" if ok else "FAIL", a3, b3, pick["rank"][neal]))
    (Path(a.work) / "eval.json").write_text(json.dumps({"chosen": {"sentences": pick["sentences"], "titles": pick["titles"],
        "threshold": pick["t"]}, "ids": [x["id"] for x in dev], "cards": pick["rank"], "body": body_rank}) + "\n")


if __name__ == "__main__":
    main()
