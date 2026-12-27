# agents.md

open-page-sync: open-source native android app that matches a photo of a book page to a position in the user's own audiobook, all on the device. design: docs/brief.md.

## workflow

1. branch from main. never commit to main after the initial commit.
2. code the change.
3. run scripts/check.sh until it is green.
4. screenshots of every changed screen at phone size, before and after. they come from the roborazzi jvm screenshot tests (written to app/screenshots/ by scripts/check.sh); there is no emulator on the box.
5. open a pr with the screenshots.
6. merge only on philipp's ok, and only with green checks.

## rules

- everything stays on the device. no server, no third-party apis, no uploads of photos, audio or book text.
- never commit copyrighted books or audio. fixtures are public domain only, e.g. librivox and project gutenberg.
- never commit secrets, keystores or signing keys.
- keep dependencies minimal.
- build only through ./gradlew in the repo; never inspect or call anything in ~/.gradle.
- write code and docs yourself. do not copy earleaf code, name, branding or wording.
