# spike: matcher + vosk/tesseract hit rate

proves the matching part before the app is built: a plain kotlin/jvm matcher, vosk word-timestamp
transcripts of one librivox chapter per language, rendered gutenberg pages, tesseract ocr, hit rate and latency.

## layout

- `matcher/`: kotlin/jvm module. query-word selection, optional page filtering (tesseract tsv), sqlite fts4 prefix search,
  30 s window grouping (>= 4 distinct query words), levenshtein sliding window (>= 0.7 similarity, score >= 0.5), top 5,
  reverse lookup (position -> snippet + book percent). cli: `matcher/build/install/matcher/bin/matcher`.
- `spike/run_spike.py`, `spike/run.sh`: render pages, ocr, match, evaluate, write `spike/results.md` and `spike/results.json`.
- `spike/fixtures/`: vosk transcripts (en, de) and 3 page images per language. all public domain (librivox, project gutenberg).

## reproduce

```
mkdir -p /tmp/ops-spike-data && cd /tmp/ops-spike-data
curl -sSLO https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip && unzip -q vosk-model-small-en-us-0.15.zip
curl -sSLO https://alphacephei.com/vosk/models/vosk-model-small-de-0.15.zip && unzip -q vosk-model-small-de-0.15.zip
curl -sSL -o en_ch06.mp3 https://archive.org/download/pride_and_prejudice_librivox/prideandprejudice_06_austen_64kb.mp3
curl -sSL -o de_ch01.mp3 https://archive.org/download/verwandlung_mw_0811_librivox/verwandlung_01_kafka_64kb.mp3
curl -sSL -o pg1342.txt https://www.gutenberg.org/cache/epub/1342/pg1342.txt
curl -sSL -o pg22367.txt https://www.gutenberg.org/cache/epub/22367/pg22367.txt
sudo apt-get install -y tesseract-ocr tesseract-ocr-eng tesseract-ocr-deu ffmpeg
python3 -m venv .venv && .venv/bin/pip install vosk pillow numpy
# transcribe.py: ffmpeg to 16 kHz mono wav, vosk with word timestamps -> en.json / de.json
.venv/bin/python transcribe.py en en_ch06.mp3 vosk-model-small-en-us-0.15 en
.venv/bin/python transcribe.py de de_ch01.mp3 vosk-model-small-de-0.15 de
cd /workspace/open-page-sync && spike/run.sh /tmp/ops-spike-data
```

if `/tmp/ops-spike-data/{en,de}.json` are missing, the committed fixtures in `spike/fixtures/` are used.

audio: pride and prejudice, chapter vi (jane austen, librivox, ~13 min). die verwandlung, part i (franz kafka, librivox, ~41 min).
