"""Cut a word slice out of a vosk transcript json (used for the small unit-test fixture)."""
import json
import sys

src, dst, first, count = sys.argv[1], sys.argv[2], int(sys.argv[3]), int(sys.argv[4])
d = json.load(open(src))
words = d["words"][first:first + count]
base = words[0]["s"]
out = {
    "language": d["language"],
    "audio_seconds": round((words[-1]["e"] - base) / 1000 + 1, 2),
    "model": d["model"],
    "source": "librivox, pride and prejudice ch. 6 (public domain), slice",
    "words": [{"w": w["w"], "s": w["s"] - base, "e": w["e"] - base} for w in words],
}
json.dump(out, open(dst, "w"), ensure_ascii=False)
