# open-page-sync

open-source page sync for android. you photograph a page of a paper book or an e-reader, and the app jumps your own audiobook file to that spot. everything runs on the phone: no server, no account, no third-party apis.

it works with your own drm-free audiobook files (m4b, mp3, or a folder of files). the app transcribes the audiobook once on the device with [vosk](https://alphacephei.com/vosk/), an offline speech recognizer, and stores every word with its timestamp. a photo is read with ocr, and the text is fuzzy-matched against that word index to find the time in the audio.

## status

design phase. there is no app code yet. the plan is in [docs/brief.md](docs/brief.md), and it needs philipp's ok before implementation starts.

## credit

the method comes from andreas' blog post [a deep dive into page sync](https://dev.to/arcadianalpaca/a-deep-dive-into-page-sync-d5a), which describes how the page sync feature in the earleaf app works. this project reimplements that method from the post's description. it is not affiliated with earleaf, and it contains none of earleaf's code, name or branding.

## license

[apache-2.0](LICENSE)
