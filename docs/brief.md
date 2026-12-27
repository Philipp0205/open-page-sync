# brief: open-page-sync

status: draft, waiting for philipp's ok. no app code before that.

## goal

a native android app, open source (apache-2.0), that photographs a page of a paper book or e-reader and jumps your own audiobook file to that spot. everything runs on the phone. the method is reimplemented from andreas' post [a deep dive into page sync](https://dev.to/arcadianalpaca/a-deep-dive-into-page-sync-d5a), which describes how earleaf does it. no earleaf code, name or branding.

## core flows

**page to audio**
1. pick the book in the library (or it is the last used one).
2. take a photo, or pick an image or screenshot from the gallery (useful for e-reader screenshots).
3. ocr reads the page. heuristics drop headers, footers and bleed-through from the facing page.
4. the matcher finds the best positions in the book's word index.
5. the result shows the top matches with their time and a short transcript snippet. tapping one seeks the audio there. if there is one clear best match, it can seek right away (setting).

**audio to page** (reverse, feasible)
1. from the current playback position, look up the words around that time in the index.
2. show the transcript around it, so he can find the passage on the page by eye.
3. show the position as a percentage of the book, plus a page estimate if the book's page count is known (entered by hand or from the last photographed page number). the transcript is speech-recognition output, so it has errors, but it is good enough to recognize a passage.

## import

- the user's own drm-free files: a single m4b or mp3, or a folder of mp3/m4a files (one per chapter).
- picked with the storage access framework, so no broad storage permission is needed. files are read in place or copied into app storage.
- for multi-file books, files are sorted naturally and a running offset turns chapter-relative times into absolute book time.
- drm-protected files (audible aa/aax) are out of scope.
- each book gets a language (english or german), which picks the vosk model.

## transcription pipeline

runs once per book, in the background, and streams so the whole book is never in memory:

1. **decode**: `MediaExtractor` + `MediaCodec` decode the compressed audio to pcm, one buffer at a time.
2. **resample** to 16 kHz mono, the format vosk expects. use cumulative frame counting, as the post's drift fix does: the target frame count is computed from the total source frames so far, not rounded per chunk. this keeps drift under one sample for any book length. per-chunk rounding drifted about 30 s over a 12-hour book.
3. **vosk** with word timestamps on. each word is stored with start and end in milliseconds, in absolute book time.
4. **index**: sqlite with an fts4 table over the words (fts4 is what the post uses and is available on all supported android versions; fts5 is an option if the spike shows a reason).

a 10-hour book gives roughly 72,000 words and 5-6 mb of index. the post reports 4-7 hours of transcription for a 10-hour book.

- **resumable**: progress is checkpointed per file and by the last stored timestamp. after the app is killed or the phone reboots, it continues from there.
- **background**: a foreground service with a progress notification, scheduled and restarted through workmanager, with a charging-only option. transcription is slow and cpu-heavy, so it should be pausable.

## ocr: ml kit vs tesseract

| | ml kit text recognition | tesseract (tesseract4android) |
|---|---|---|
| license | proprietary, free to use | apache-2.0 |
| f-droid | not allowed (non-free dependency) | fine |
| quality | generally stronger on photos, skew and low light | good on clean, flat pages; needs preprocessing (grayscale, deskew, binarize) |
| languages | latin script covers english and german | per-language trained data (eng, deu), bundled or downloaded |
| size | small with the bundled model | engine plus ~10-15 mb trained data |

**recommendation: tesseract for v1.** the project is meant to be open source, and tesseract keeps it fully free and f-droid compatible. the trade-off is likely lower accuracy on poor photos, which the fuzzy matcher partly absorbs. the spike measures both on the same page images. if tesseract's hit rate is clearly worse, a second build flavor with ml kit (play build) is the fallback. the ocr engine sits behind one interface so swapping is cheap.

## matching

**page filtering** (from the ocr blocks and their bounding boxes):
- find the main text column from the 5 largest blocks. drop blocks far left or right of it (bleed-through).
- header: in the top 30% of the page, if there is a vertical gap at least 2.5x the normal block spacing, drop everything above it.
- footer: drop short text in the bottom 10%, especially if it contains a digit.
- conservative: keeping a header is better than losing the first line of body text.

**query words**: normalize (lowercase, strip punctuation, collapse whitespace), split into words, pick up to 20 words of at least 4 characters that are not stopwords. shorter and common words stay as fallbacks, ranked last. stopword lists for english and german.

**three phases**:
1. **fts prefix search**: each query word as a prefix query (`castle*`), which covers plurals and partial reads without a stemmer. about 15 words give 200-500 hits in a 10-hour book.
2. **window grouping**: group hits into 30-second windows, score each by the number of distinct query words in it, keep windows with at least 4 distinct words. this leaves about 5-15 candidates.
3. **fuzzy sliding window**: for each candidate, slide a window over the surrounding transcript and score the fraction of query words that have a match with at least 70% levenshtein similarity. keep results with a score of at least 0.5, deduplicate within 30 seconds, return the top 5 by score.

the post reports 100-500 ms from ocr text to results, and the right spot about 90-95% of the time on standard prose. weak spots: invented names, very short pages, numbers and abbreviations, pages of short dialogue.

## german

vosk has german models ([model list](https://alphacephei.com/vosk/models)):

| model | size | license | note |
|---|---|---|---|
| vosk-model-small-de-0.15 | 45 mb | apache-2.0 | mobile model, the one to use |
| vosk-model-small-de-zamia-0.3 | 49 mb | lgpl-3.0 | marked "not recommended" |
| vosk-model-de-0.21 | 1.9 gb | apache-2.0 | server model, too big for a phone |
| vosk-model-de-tuda-0.6-900k | 4.4 gb | apache-2.0 | server model |

for comparison, the english mobile model vosk-model-small-en-us-0.15 is 40 mb. the small german model has a higher word error rate than the small english one (13.75 vs 9.85 on their test sets), so german matching may be weaker. german also has long compound words, which prefix search and the 70% similarity threshold should partly handle. the spike measures this.

models are downloaded once per language from the vosk model site on first use, or bundled. that download is the only network use.

## stack

- kotlin, jetpack compose, gradle.
- dependencies: vosk-android (apache-2.0, pulls in jna), tesseract4android, android sqlite (framework), workmanager, camerax or the system camera intent, compose ui libraries. nothing else without a reason.
- the matcher and text normalization are plain kotlin with no android imports, so they run in jvm unit tests.
- playback: media3 exoplayer, or hand off to the user's audiobook player. see open questions.

## v1

in:
- import drm-free m4b, mp3, m4a and folders of them
- background, resumable transcription with english and german models
- photo or image pick, ocr, filtering, matching, top matches, seek
- reverse view: transcript around the current position, percent, page estimate
- library with transcription progress

out:
- drm-protected files, streaming services, audible/spotify libraries
- sync with audiobookshelf, storyteller or other servers
- ios
- cloud transcription or cloud ocr
- editing transcripts

## tests and spike

**tests**: the matcher is jvm-only. unit tests use public-domain fixtures only: a librivox chapter (english and german) with its gutenberg text, plus rendered page images and a few phone photos of printed public-domain pages. tests cover normalization, filtering, query-word selection, the three phases, and the cumulative resampler (drift stays within one sample over many chunks). scripts/check.sh runs unit tests, lint and the debug build.

**spike**, before the app ui:
1. transcribe one librivox chapter in english and one in german with the small vosk models (desktop vosk, same models as on android). check timestamps against the audio length for drift.
2. ocr a few page images (paper photos and rendered or e-reader pages) with tesseract, and with ml kit if a device is available.
3. run the matcher and report hit rate (right 30-second window, top 1 and top 5) and latency per language and per ocr engine.

## can the box build and run it?

- **build: yes.** jdk 21 (temurin), gradle 8.11.1 in the cache, and the android sdk at /home/box/android-sdk with platforms 35 and 36, build-tools 34-36, platform-tools and cmdline-tools. enough for unit tests, lint and debug apks.
- **emulator: not now.** no emulator or system image is installed, and the box has no /dev/kvm and no virtualization flags in the cpu, so an emulator would run in slow software mode. emulator packages are downloadable from the sdk manager. screenshots at phone size would need either a software emulator (slow, untested here), compose screenshot tests on the jvm (paparazzi or roborazzi), or philipp's phone.
- spike tools: ffmpeg is installed. tesseract and vosk are not, but both can be installed with apt or pip.

## open questions

1. ocr: ok with tesseract for v1, with ml kit only as a fallback flavor?
2. playback: should the app play the audiobook itself, or only find the position and hand it to his current player? handing off only works if that player accepts a seek intent.
3. distribution: f-droid, github releases, or both? this also decides whether ml kit is acceptable at all.
4. models: download on first use (needs network once) or bundle them in the apk (~45 mb per language)?
5. screenshots for prs: software emulator, jvm screenshot tests, or his phone?
6. minimum android version? proposal: android 8 (api 26).
7. reverse direction in v1, or after page-to-audio works?

## decisions (philipp, 2026-12-27)

- ocr: tesseract. compare with ml kit in the spike if it can run on the box.
- the reverse direction (audio to page) is in v1.
- no player of our own, see player handoff.

## player handoff

- the app has no player of its own. it reads the current position and seeks through android mediasession / mediacontroller, which needs notification listener access that the user grants in system settings.
- the player must be playing the same local file (or files) the app transcribed. the app matches the active session by title and metadata against its library. if it cannot tell which book is playing, it asks the user to pick the book instead of guessing.
- seeking happens only when the user taps a match.
- the reverse direction uses the position read from the player's session, then shows the transcript snippet around it and the book percent.
