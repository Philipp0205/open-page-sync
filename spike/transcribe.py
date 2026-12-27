#!/usr/bin/env python3
"""transcribe an audiobook file with vosk and write word timestamps.
usage: transcribe.py <lang> <audio> <vosk-model-dir> <out-prefix>  -> <out-prefix>.json
needs: ffmpeg, pip vosk."""
import json, subprocess, sys, time, wave
from vosk import Model, KaldiRecognizer, SetLogLevel
SetLogLevel(-1)
lang, audio, model_dir, out = sys.argv[1:5]
wav = out + ".wav"
subprocess.run(["ffmpeg", "-y", "-v", "error", "-i", audio, "-ac", "1", "-ar", "16000", "-sample_fmt", "s16", wav], check=True)
wf = wave.open(wav, "rb")
audio_s = wf.getnframes() / wf.getframerate()
t0 = time.time()
model = Model(model_dir)
load_s = time.time() - t0
rec = KaldiRecognizer(model, wf.getframerate())
rec.SetWords(True)
words = []
t1 = time.time()
while True:
    data = wf.readframes(4000)
    if not data:
        break
    if rec.AcceptWaveform(data):
        words += json.loads(rec.Result()).get("result", [])
words += json.loads(rec.FinalResult()).get("result", [])
decode_s = time.time() - t1
json.dump({"language": lang, "audio_seconds": round(audio_s, 2), "model": model_dir,
           "model_load_seconds": round(load_s, 2), "transcribe_seconds": round(decode_s, 2),
           "words": [{"w": w["word"], "s": round(w["start"] * 1000), "e": round(w["end"] * 1000)} for w in words]},
          open(out + ".json", "w"), ensure_ascii=False)
print(lang, "audio", round(audio_s, 1), "s, load", round(load_s, 1), "s, transcribe", round(decode_s, 1),
      "s, rtf", round(decode_s / audio_s, 3), "words", len(words), flush=True)
