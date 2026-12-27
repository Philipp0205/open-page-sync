#!/usr/bin/env python3
"""open-page-sync matcher spike: render pages, OCR them, match against the transcript index, report.

usage: spike/run_spike.py [--data DIR] [--langs en,de]
Needs: tesseract (eng, deu), pillow, numpy, and the matcher installed (./gradlew installDist).
Everything is deterministic (fixed seed) except timings.
"""
import argparse
import difflib
import json
import os
import random
import re
import shutil
import statistics
import subprocess
import sys
import time
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFilter, ImageFont

ROOT = Path(__file__).resolve().parent.parent
SPIKE = ROOT / "spike"
WORK = SPIKE / "work"
FIXTURES = SPIKE / "fixtures"
CLI = ROOT / "matcher/build/install/matcher/bin/matcher"
SEED = 20241227
TOLERANCE_MS = 15_000
FONT = "/usr/share/fonts/truetype/dejavu/DejaVuSerif.ttf"
PAGE_W, PAGE_H = 1200, 1800

LANGS = {
    "en": dict(book="pg1342.txt", start="CHAPTER VI.", end="CHAPTER VII.", title="PRIDE AND PREJUDICE",
               tess="eng", font=44, line_h=64, lines_per_page=18, max_pages=20, body_top=260),
    "de": dict(book="pg22367.txt", start="I.", end="II.", title="DIE VERWANDLUNG",
               tess="deu", font=32, line_h=46, lines_per_page=29, max_pages=18, body_top=260),
}


# ---------------------------------------------------------------- text

def norm_words(text):
    """same rules as the kotlin matcher: lowercase, drop apostrophes, other non-alnum -> space."""
    out = []
    for ch in text.lower():
        if ch.isalnum():
            out.append(ch)
        elif ch in "'\u2019\u2018`":
            continue
        else:
            out.append(" ")
    return "".join(out).split()


def chapter_paragraphs(path, start, end):
    lines = Path(path).read_text(encoding="utf-8-sig").replace("\r\n", "\n").split("\n")
    # the heading line is unique in these two files; the text after it up to the next heading is the chapter
    s = next(i for i, l in enumerate(lines) if l.strip() == start)
    e = next(i for i in range(s + 1, len(lines)) if lines[i].strip() == end)
    body = "\n".join(lines[s + 1:e])
    body = re.sub(r"\[Illustration[^\]]*\]", "", body)
    body = body.replace("_", "")
    paras = [" ".join(p.split()) for p in re.split(r"\n\s*\n", body)]
    return [p for p in paras if p]


# ---------------------------------------------------------------- rendering

def layout(paras, cfg):
    font = ImageFont.truetype(FONT, cfg["font"])
    margin, indent = 140, 40
    width = PAGE_W - 2 * margin
    tokens, flags = [], []
    for p in paras:
        for k, t in enumerate(p.split()):
            tokens.append(t)
            flags.append(k == 0)
    lines, cur, cur_w = [], [], 0
    space = font.getlength(" ")
    for ti, t in enumerate(tokens):
        tw = font.getlength(t)
        first_in_para = flags[ti]
        if cur and (first_in_para or cur_w + space + tw > width - (indent if flags[cur[0]] else 0)):
            lines.append(cur)
            cur, cur_w = [], 0
        cur.append(ti)
        cur_w = tw if len(cur) == 1 else cur_w + space + tw
    if cur:
        lines.append(cur)
    pages = [lines[i:i + cfg["lines_per_page"]] for i in range(0, len(lines), cfg["lines_per_page"])]
    # drop a nearly empty last page
    if len(pages) > 1 and len(pages[-1]) < cfg["lines_per_page"] // 2:
        pages.pop()
    return tokens, flags, pages


def render_clean(tokens, flags, page_lines, cfg, page_no):
    img = Image.new("L", (PAGE_W, PAGE_H), 246)
    d = ImageDraw.Draw(img)
    font = ImageFont.truetype(FONT, cfg["font"])
    small = ImageFont.truetype(FONT, 26)
    title = cfg["title"]
    d.text(((PAGE_W - d.textlength(title, font=small)) / 2, 90), title, font=small, fill=90)
    y = cfg["body_top"]
    for ln in page_lines:
        x = 140 + (40 if flags[ln[0]] else 0)
        d.text((x, y), " ".join(tokens[i] for i in ln), font=font, fill=25)
        y += cfg["line_h"]
    num = str(page_no)
    d.text(((PAGE_W - d.textlength(num, font=small)) / 2, 1690), num, font=small, fill=90)
    return img


def degrade(img, rng, nprng):
    """rotation up to 2 deg, blur, uneven lighting, noise."""
    angle = rng.uniform(-2.0, 2.0)
    img = img.rotate(angle, resample=Image.BICUBIC, fillcolor=246)
    img = img.filter(ImageFilter.GaussianBlur(rng.uniform(0.5, 1.1)))
    a = np.asarray(img, dtype=np.float32)
    yy, xx = np.mgrid[0:PAGE_H, 0:PAGE_W].astype(np.float32)
    th = rng.uniform(0, 2 * np.pi)
    grad = (xx / PAGE_W - 0.5) * np.cos(th) + (yy / PAGE_H - 0.5) * np.sin(th)  # -0.7..0.7
    light = 1.0 - rng.uniform(0.12, 0.30) * (grad + 0.7) / 1.4
    a = a * light + nprng.normal(0, rng.uniform(4, 9), a.shape)
    return Image.fromarray(np.clip(a, 0, 255).astype(np.uint8)), angle


def sentence_start(tokens, page_tokens):
    """index (within page) of the first token that starts a sentence; 0 if the page has none."""
    for k, ti in enumerate(page_tokens[:-1]):
        if re.search(r"[.!?]['\"\u2019\u201d\u00ab\u00bb]*$", tokens[ti]) and not re.fullmatch(r"(Mrs|Mr|Dr|St|Miss)\.", tokens[ti]):
            return k + 1
    return 0


def build_pages(lang, cfg, data):
    paras = chapter_paragraphs(data / cfg["book"], cfg["start"], cfg["end"])
    tokens, flags, pages = layout(paras, cfg)
    cnt = [len(norm_words(t)) for t in tokens]
    prefix = np.concatenate([[0], np.cumsum(cnt)])
    book_words = [w for t in tokens for w in norm_words(t)]
    n = len(pages)
    k = min(cfg["max_pages"], n)
    picks = sorted({round(i * (n - 1) / (k - 1)) for i in range(k)}) if k > 1 else [0]
    pdir = WORK / lang / "pages"
    pdir.mkdir(parents=True, exist_ok=True)
    first_tok = [pg[0][0] for pg in pages]
    metas = []
    for pi in picks:
        page_lines = pages[pi]
        ptoks = [ti for ln in page_lines for ti in ln]
        rng = random.Random(f"{SEED}-{lang}-{pi}")
        nprng = np.random.default_rng(SEED + pi * 7 + (1 if lang == "de" else 0))
        img = render_clean(tokens, flags, page_lines, cfg, 12 + pi + 1)
        degraded = len(metas) % 5 != 4  # most pages degraded, every 5th stays clean
        angle = 0.0
        if degraded:
            img, angle = degrade(img, rng, nprng)
        name = f"{lang}_p{pi + 1:03d}"
        img.save(pdir / f"{name}.jpg", quality=88)
        text = "\n".join(" ".join(tokens[i] for i in ln) for ln in page_lines)
        (pdir / f"{name}.txt").write_text(text, encoding="utf-8")
        fs = sentence_start(tokens, ptoks)
        first_word = int(prefix[ptoks[0]])
        fs_word = int(prefix[ptoks[fs]])
        end_word = int(prefix[ptoks[-1] + 1]) - 1
        metas.append(dict(name=name, page=pi + 1, degraded=degraded, angle=round(angle, 2),
                          clean_text=text, words=int(prefix[ptoks[-1] + 1] - prefix[ptoks[0]]),
                          first_word=first_word, first_sentence_word=fs_word, last_word=end_word,
                          first_sentence_char=len(" ".join(tokens[i] for i in ptoks[:fs])) + (1 if fs else 0),
                          first_sentence_excerpt=" ".join(tokens[i] for i in ptoks[fs:fs + 8])))
    return book_words, metas, n


# ---------------------------------------------------------------- ground truth

def align(book_words, transcript):
    tr_words, tr_s, tr_e = [], [], []
    for w in transcript["words"]:
        for piece in norm_words(w["w"]):
            tr_words.append(piece)
            tr_s.append(w["s"])
            tr_e.append(w["e"])
    sm = difflib.SequenceMatcher(None, book_words, tr_words, autojunk=True)
    mi, ms, me = [], [], []
    matched = np.zeros(len(book_words), dtype=bool)
    for a, b, size in sm.get_matching_blocks():
        for k in range(size):
            mi.append(a + k)
            ms.append(tr_s[b + k])
            me.append(tr_e[b + k])
            matched[a + k] = True
    idx = np.arange(len(book_words))
    start = np.interp(idx, mi, ms) if mi else np.zeros(len(idx))
    end = np.interp(idx, mi, me) if mi else np.zeros(len(idx))
    return dict(start=start, end=end, matched=matched, book_words=len(book_words), tr_words=len(tr_words),
                matched_fraction=float(matched.mean()) if len(matched) else 0.0)


def attach_truth(metas, al):
    for m in metas:
        lo, hi = m["first_sentence_word"], m["first_word"] + m["words"]
        m["true_ms"] = int(al["start"][m["first_sentence_word"]])
        m["true_page_start_ms"] = int(al["start"][m["first_word"]])
        m["page_end_ms"] = int(al["end"][m["last_word"]])
        m["align_page_matched"] = float(al["matched"][m["first_word"]:m["last_word"] + 1].mean())
        m["align_first_sentence_matched"] = float(al["matched"][lo:lo + 12].mean())
        m["alignment_reliable"] = m["align_first_sentence_matched"] >= 0.5 and m["align_page_matched"] >= 0.5


# ---------------------------------------------------------------- tesseract + matcher

def run(cmd, **kw):
    return subprocess.run(cmd, check=True, capture_output=True, text=True, **kw)


def ocr_pages(lang, cfg, metas):
    pdir = WORK / lang / "pages"
    env = dict(os.environ, OMP_THREAD_LIMIT="1")
    for m in metas:
        base = pdir / m["name"]
        t0 = time.perf_counter()
        run(["tesseract", str(base) + ".jpg", str(base) + ".ocr", "-l", cfg["tess"], "txt", "tsv"], env=env)
        m["ocr_seconds"] = time.perf_counter() - t0
        ocr = (pdir / f"{m['name']}.ocr.txt").read_text(encoding="utf-8")
        m["ocr_text"] = ocr
        a, b = norm_words(m["clean_text"]), norm_words(ocr)
        m["ocr_word_ratio"] = difflib.SequenceMatcher(None, a, b, autojunk=False).ratio()


def cli_match(db, files, filt):
    # one JVM for the whole list; the list runs twice and only the second pass is measured (warm JIT).
    args = [str(CLI), "match", str(db)] + (["--filter"] if filt else []) + [str(f) for f in files] * 2
    out = json.loads(run(args).stdout)
    return out[len(files):]


def evaluate(metas, results, key, truth_key):
    for m, r in zip(metas, results):
        starts = [x["startMs"] for x in r["results"]]
        truth = m[truth_key]
        m[f"{key}_starts"] = starts
        m[f"{key}_latency_ms"] = r["latencyMs"]
        m[f"{key}_top1"] = bool(starts) and abs(starts[0] - truth) <= TOLERANCE_MS
        m[f"{key}_top5"] = any(abs(s - truth) <= TOLERANCE_MS for s in starts)
        m[f"{key}_top1_pagestart"] = bool(starts) and abs(starts[0] - m["true_page_start_ms"]) <= TOLERANCE_MS
        m[f"{key}_top5_pagestart"] = any(abs(s - m["true_page_start_ms"]) <= TOLERANCE_MS for s in starts)


def pct(vals, p):
    s = sorted(vals)
    return s[min(len(s) - 1, int(round(p / 100 * (len(s) - 1))))]


def summarize(metas, key):
    n = len(metas)
    rel = [m for m in metas if m["alignment_reliable"]]
    lat = [m[f"{key}_latency_ms"] for m in metas]
    return dict(
        pages=n,
        top1=sum(m[f"{key}_top1"] for m in metas) / n,
        top5=sum(m[f"{key}_top5"] for m in metas) / n,
        top1_pagestart=sum(m[f"{key}_top1_pagestart"] for m in metas) / n,
        top5_pagestart=sum(m[f"{key}_top5_pagestart"] for m in metas) / n,
        reliable_pages=len(rel),
        top1_reliable=(sum(m[f"{key}_top1"] for m in rel) / len(rel)) if rel else None,
        top5_reliable=(sum(m[f"{key}_top5"] for m in rel) / len(rel)) if rel else None,
        top1_reliable_pagestart=(sum(m[f"{key}_top1_pagestart"] for m in rel) / len(rel)) if rel else None,
        top5_reliable_pagestart=(sum(m[f"{key}_top5_pagestart"] for m in rel) / len(rel)) if rel else None,
        latency_p50_ms=pct(lat, 50), latency_p95_ms=pct(lat, 95), latency_max_ms=max(lat),
    )


def reverse_check(db, metas, lang):
    metas = [m for m in metas if m["alignment_reliable"]]  # pages past the end of the audio have no truth
    pick = [metas[i] for i in sorted({round(i * (len(metas) - 1) / 4) for i in range(5)})]
    positions = [int((m["true_page_start_ms"] + m["page_end_ms"]) / 2) for m in pick]
    out = json.loads(run([str(CLI), "reverse", str(db)] + [str(p) for p in positions]).stdout)
    stop = {"that", "with", "this", "have", "from", "were", "they", "been", "their", "which", "would",
            "nicht", "sich", "auch", "eine", "einen", "einem", "seine", "seinem", "aber", "noch", "wenn", "dass"}
    rows = []
    for m, pos, r in zip(pick, positions, out):
        page_vocab = set(norm_words(m["clean_text"]))
        snip = [w for w in r["snippet"].split() if len(w) >= 4 and w not in stop]
        shared = [w for w in snip if w in page_vocab]
        frac = len(shared) / len(snip) if snip else 0.0
        rows.append(dict(page=m["name"], position_ms=pos, percent=round(r["percent"], 2),
                         content_words=len(snip), shared=len(shared), shared_fraction=round(frac, 2),
                         ok=frac >= 0.5, snippet=r["snippet"]))
    return rows


# ---------------------------------------------------------------- report

def md_report(res):
    L = ["# spike results: page <-> audio matcher", "",
         f"hit = result within {TOLERANCE_MS // 1000} s of the true position. truth = time of the page's first sentence "
         "(first sentence that starts on the page) from aligning the gutenberg text to the vosk transcript. "
         "`pagestart` columns use the time of the page's first word instead.", "",
         "OCR engine: tesseract 5 (eng/deu), one thread, jpeg pages 1200x1800. ML Kit text recognition could not be "
         "measured: it is android-only and does not run on a Linux JVM, and no emulator is available here.", "",
         "matcher latency: desktop JVM, warm (the page list is run twice in one process and the second pass is "
         "measured), from OCR text/tsv to results, including page filtering and query-word selection; it is not "
         "a phone number. pages marked unreliable have text that runs past the end of the audio or poorly aligned "
         "first sentences, so they have no trustworthy truth.", ""]
    for lang, r in res["languages"].items():
        if r.get("skipped"):
            L += [f"## {lang}", "", f"skipped: {r['skipped']}", ""]
            continue
        al = r["alignment"]
        L += [f"## {lang}", "",
              f"- audio {r['audio_seconds']:.0f} s, model `{r['model']}`, transcription {r['transcribe_seconds']:.0f} s, "
              f"{al['tr_words']} transcript words, index {r['index_words']} words",
              f"- chapter {al['book_words']} words, {r['pages_total']} pages laid out, {len(r['pages'])} rendered; "
              f"alignment: {al['matched_fraction']:.1%} of book words matched exactly to a transcript word",
              f"- OCR: mean {r['ocr_seconds_mean']:.2f} s/page, mean word-level similarity to the clean text "
              f"{r['ocr_word_ratio_mean']:.3f}", "",
              "| variant | pages | top-1 | top-5 | top-1 (page start) | top-5 (page start) | reliable pages | top-1 / top-5 on reliable | top-1 / top-5 on reliable (page start) | matcher p50 ms | p95 ms | max ms |",
              "|---|---|---|---|---|---|---|---|---|---|---|---|"]
        for key, label in (("plain", "OCR text, no filter"), ("filtered", "tsv + page filter")):
            s = r["summary"][key]
            rel = "n/a" if s["top1_reliable"] is None else f"{s['top1_reliable']:.0%} / {s['top5_reliable']:.0%}"
            relp = "n/a" if s["top1_reliable"] is None else f"{s['top1_reliable_pagestart']:.0%} / {s['top5_reliable_pagestart']:.0%}"
            L.append(f"| {label} | {s['pages']} | {s['top1']:.0%} | {s['top5']:.0%} | {s['top1_pagestart']:.0%} | "
                     f"{s['top5_pagestart']:.0%} | {s['reliable_pages']} | {rel} | {relp} | {s['latency_p50_ms']:.1f} | "
                     f"{s['latency_p95_ms']:.1f} | {s['latency_max_ms']:.1f} |")
        L += ["", "reverse lookup (audio to page), position = middle of a page by ground truth:", "",
              "| page | position ms | percent | content words in snippet | shared with page | ok |", "|---|---|---|---|---|---|"]
        for x in r["reverse"]:
            L.append(f"| {x['page']} | {x['position_ms']} | {x['percent']} | {x['content_words']} | "
                     f"{x['shared']} ({x['shared_fraction']:.0%}) | {'yes' if x['ok'] else 'NO'} |")
        L += ["", f"misses (plain variant, top-5 miss):", ""]
        miss = [m for m in r["pages"] if not m["plain_top5"]]
        if not miss:
            L.append("none")
        for m in miss:
            ex = " ".join(m["ocr_text"].split())[:200]
            L.append(f"- `{m['name']}` true {m['true_ms']} ms (page start {m['true_page_start_ms']}), "
                     f"returned {m['plain_starts']}, alignment reliable: {m['alignment_reliable']}, "
                     f"degraded: {m['degraded']} (rot {m['angle']} deg), ocr similarity {m['ocr_word_ratio']:.2f}")
            L.append(f"  - OCR excerpt: {ex}")
        miss1 = [m for m in r["pages"] if not m["plain_top1"] and m["plain_top5"]]
        if miss1:
            L += ["", "top-1 wrong but in top-5 (plain):", ""]
            for m in miss1:
                L.append(f"- `{m['name']}` true {m['true_ms']} ms, returned {m['plain_starts']}")
        missf = [m for m in r["pages"] if not m["filtered_top5"]]
        L += ["", "misses with page filtering (top-5):", ""]
        if not missf:
            L.append("none")
        for m in missf:
            L.append(f"- `{m['name']}` true {m['true_ms']} ms, returned {m['filtered_starts']}")
        L.append("")
    return "\n".join(L)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--data", default=os.environ.get("OPS_SPIKE_DATA", "/tmp/ops-spike-data"))
    ap.add_argument("--langs", default="en,de")
    args = ap.parse_args()
    data = Path(args.data)
    if not CLI.exists():
        sys.exit(f"matcher cli missing: run ./gradlew installDist first ({CLI})")
    WORK.mkdir(exist_ok=True)
    res = dict(tolerance_ms=TOLERANCE_MS, seed=SEED, languages={})
    for lang in args.langs.split(","):
        cfg = LANGS[lang]
        src = data / f"{lang}.json"
        if not src.exists():
            src = FIXTURES / f"{lang}.json"
        if not src.exists():
            res["languages"][lang] = dict(skipped=f"no transcript for {lang} ({data / (lang + '.json')} missing)")
            print(f"[{lang}] no transcript, skipped", flush=True)
            continue
        if src.parent != FIXTURES:
            FIXTURES.mkdir(exist_ok=True)
            shutil.copy(src, FIXTURES / f"{lang}.json")
        transcript = json.loads(src.read_text(encoding="utf-8"))
        print(f"[{lang}] pages...", flush=True)
        book_words, metas, pages_total = build_pages(lang, cfg, data)
        al = align(book_words, transcript)
        attach_truth(metas, al)
        print(f"[{lang}] alignment {al['matched_fraction']:.1%}; ocr {len(metas)} pages...", flush=True)
        ocr_pages(lang, cfg, metas)
        db = WORK / f"{lang}.db"
        built = json.loads(run([str(CLI), "build", str(src), str(db)]).stdout)
        pdir = WORK / lang / "pages"
        txts = [pdir / f"{m['name']}.ocr.txt" for m in metas]
        tsvs = [pdir / f"{m['name']}.ocr.tsv" for m in metas]
        evaluate(metas, cli_match(db, txts, False), "plain", "true_ms")
        evaluate(metas, cli_match(db, tsvs, True), "filtered", "true_ms")
        r = dict(
            audio_seconds=transcript["audio_seconds"], model=transcript.get("model"),
            transcribe_seconds=transcript.get("transcribe_seconds", 0), index_words=built["words"],
            pages_total=pages_total,
            alignment={k: v for k, v in al.items() if k in ("book_words", "tr_words", "matched_fraction")},
            ocr_seconds_mean=statistics.mean(m["ocr_seconds"] for m in metas),
            ocr_word_ratio_mean=statistics.mean(m["ocr_word_ratio"] for m in metas),
            summary=dict(plain=summarize(metas, "plain"), filtered=summarize(metas, "filtered")),
            reverse=reverse_check(db, metas, lang), pages=metas,
        )
        res["languages"][lang] = r
        # fixtures: 3 page images per language
        (FIXTURES / "pages").mkdir(parents=True, exist_ok=True)
        for m in (metas[2], metas[len(metas) // 2], metas[-3]):
            shutil.copy(pdir / f"{m['name']}.jpg", FIXTURES / "pages" / f"{m['name']}.jpg")
        print(f"[{lang}] plain top1 {r['summary']['plain']['top1']:.0%} top5 {r['summary']['plain']['top5']:.0%}; "
              f"filtered top1 {r['summary']['filtered']['top1']:.0%} top5 {r['summary']['filtered']['top5']:.0%}", flush=True)
    (SPIKE / "results.json").write_text(json.dumps(res, indent=1, ensure_ascii=False), encoding="utf-8")
    (SPIKE / "results.md").write_text(md_report(res), encoding="utf-8")
    print("wrote spike/results.md and spike/results.json")


if __name__ == "__main__":
    main()
