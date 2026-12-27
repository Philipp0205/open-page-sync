# open-page-sync

open-source page sync for android. you photograph a page of a paper book or an e-reader, and the app jumps your own audiobook file to that spot. everything runs on the phone: no server, no account, no third-party apis.

it works with your own drm-free audiobook files (m4b, mp3, or a folder of files). the app transcribes the audiobook once on the device with [vosk](https://alphacephei.com/vosk/), an offline speech recognizer, and stores every word with its timestamp. a photo is read with ocr, and the text is fuzzy-matched against that word index to find the time in the audio.

## status

slice 1 is in: the android app (`:app`) can import an audiobook, download the vosk model for its language, and transcribe it in the background into the word index that the `:matcher` module searches. the plan is in [docs/brief.md](docs/brief.md). not built yet: camera and ocr, the media session handoff, and the reverse (audio to page) view. the "sync" button is a placeholder.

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

the screenshot tests (roborazzi, on the jvm) write the library screen in its states to `app/screenshots/`.

## credit

the method comes from andreas' blog post [a deep dive into page sync](https://dev.to/arcadianalpaca/a-deep-dive-into-page-sync-d5a), which describes how the page sync feature in the earleaf app works. this project reimplements that method from the post's description. it is not affiliated with earleaf, and it contains none of earleaf's code, name or branding.

## license

[apache-2.0](LICENSE)
