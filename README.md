# open-page-sync

open-source page sync for android. you photograph a page of a paper book or an e-reader, and the app jumps your own audiobook file to that spot. everything runs on the phone: no server, no account, no third-party apis.

it works with your own drm-free audiobook files (m4b, mp3, or a folder of files). the app transcribes the audiobook once on the device with [vosk](https://alphacephei.com/vosk/), an offline speech recognizer, and stores every word with its timestamp. a photo is read with ocr, and the text is fuzzy-matched against that word index to find the time in the audio.

## status

slice 1, slice 2 and slice 3 are in. slice 1: the android app (`:app`) imports an audiobook, downloads the vosk model for its language, and transcribes it in the background into the word index that the `:matcher` module searches. slice 2: the "sync" button of a transcribed book opens the camera (or an image picker), reads the page with tesseract on the device, matches it and hands the result to the audiobook player you already use. slice 3: the reverse "where to read" view. the plan is in [docs/brief.md](docs/brief.md).

slice 3 in detail:
- "where to read" on a book row reads the position of your player through the same media session access as sync (never seeks), maps it to book time (multi-file books: chapter offsets) and shows the words of roughly the last 30 s, ending at the current word, the percent of the book (book duration, or the index audio length as fallback) and, if you set a page count for the book, "about page n of m". a refresh button re-reads the player.
- the optional page count is set or cleared in a small dialog on that screen and stored in the library json (older libraries load unchanged).
- without notification access it shows the same onboarding as sync; it also handles no active player, several players to choose from, and a book that is not transcribed yet.

slice 2 in detail:
- camera (camerax) with a runtime permission rationale and a denied state, plus "pick image" through the photo picker (no storage permission), so e-reader screenshots work.
- ocr: tesseract4android behind a small `OcrEngine` interface. the eng/deu traineddata for the book's language is downloaded once from tessdata_fast into `filesDir/tessdata` (language allowlist, `.part` file renamed when complete, progress and retry). together with the vosk model this is the only network use; photos and text are never uploaded. photos are downscaled, rotated upright from exif, read at line level, page-filtered and matched, all off the main thread.
- results: up to 8 candidates with time (h:mm:ss), score and a transcript snippet. a no-match state offers another photo or an image. the result screen shows "audio is at x, page is at y" with the difference, and "jump audio here" seeks the player only when you tap it.
- player handoff: no player of our own. the position is read, and seeks are sent, through the active media session. this needs notification access (an onboarding screen explains why and opens the settings; results still show without it). the session is picked by title/album against the book, or you choose. for multi-file books the position is mapped to book time from the chapter the session names, and the assumption used is shown.
- matcher: the reported start is now the start of the chain of matches in page order (spike misses were 15-25 s early because stray matches pulled it earlier), german compound splits/joins are matched in both directions, and 8 candidates are returned. spike hit rates (within 15 s of the first sentence, top-1): en 17/20 to 20/20, de 11/18 to 15/18 (16/18 with the page filter).

slice 1 in detail:
- library screen: add a single m4b/mp3/m4a file or a folder of chapter files (storage access framework, chapters in natural order), pick english or german per book (default from the device language), see the transcription status and progress, start, pause and delete.
- the vosk small model (english or german) is downloaded once on first use. that download is the only network use.
- transcription runs as a work manager foreground job. audio is decoded with MediaCodec one buffer at a time, resampled to 16 kHz mono with a drift-free cumulative resampler, recognized by vosk with word timestamps, and stored in one sqlite fts4 index per book. it resumes from the last stored word after a pause or a kill.

## build

needs jdk 21 and the android sdk (`ANDROID_HOME`, or `sdk.dir` in `local.properties`). use the wrapper only:

```
./gradlew :app:assembleDebug      # debug apk
scripts/check.sh                  # matcher tests, app unit tests, lint, debug build, screenshots
```

the screenshot tests (roborazzi, on the jvm) write the library and sync screens in their states to `app/screenshots/`.

## install via f-droid

repo url: https://philipp0205.github.io/open-page-sync/fdroid/repo

fingerprint: `AEF8DC7069710041F8EDC93BCE932D1C361260CE68B8F3D5CF4F5951A352FEDF`

in the f-droid app: settings > repositories > + > enter the url (or scan the qr code). or open the add-repo link, which carries the fingerprint:

```
https://fdroid.link/#https://philipp0205.github.io/open-page-sync/fdroid/repo?fingerprint=AEF8DC7069710041F8EDC93BCE932D1C361260CE68B8F3D5CF4F5951A352FEDF
```

release apks are split per abi (arm64-v8a for most phones; armeabi-v7a and x86_64 as well, plus a universal apk) and signed with the release key. `scripts/publish-fdroid.sh` builds and signs them, generates the repo with fdroidserver and pushes it to the gh-pages branch (`--no-push` for a dry run). the signing keys live outside the repo.

## credit

the method comes from andreas' blog post [a deep dive into page sync](https://dev.to/arcadianalpaca/a-deep-dive-into-page-sync-d5a), which describes how the page sync feature in the earleaf app works. this project reimplements that method from the post's description. it is not affiliated with earleaf, and it contains none of earleaf's code, name or branding.

## license

[apache-2.0](LICENSE)
