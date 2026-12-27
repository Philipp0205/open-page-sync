# spike results: page <-> audio matcher

hit = result within 15 s of the true position. truth = time of the page's first sentence (first sentence that starts on the page) from aligning the gutenberg text to the vosk transcript. `pagestart` columns use the time of the page's first word instead.

OCR engine: tesseract 5 (eng/deu), one thread, jpeg pages 1200x1800. ML Kit text recognition could not be measured: it is android-only and does not run on a Linux JVM, and no emulator is available here.

matcher latency: desktop JVM, warm (the page list is run twice in one process and the second pass is measured), from OCR text/tsv to results, including page filtering and query-word selection; it is not a phone number. pages marked unreliable have text that runs past the end of the audio or poorly aligned first sentences, so they have no trustworthy truth.

## en

- audio 777 s, model `vosk-model-small-en-us-0.15`, transcription 54 s, 2376 transcript words, index 2376 words
- chapter 2353 words, 20 pages laid out, 20 rendered; alignment: 87.9% of book words matched exactly to a transcript word
- OCR: mean 0.56 s/page, mean word-level similarity to the clean text 0.983

| variant | pages | top-1 | top-5 | top-1 (page start) | top-5 (page start) | reliable pages | top-1 / top-5 on reliable | top-1 / top-5 on reliable (page start) | matcher p50 ms | p95 ms | max ms |
|---|---|---|---|---|---|---|---|---|---|---|---|
| OCR text, no filter | 20 | 85% | 85% | 100% | 100% | 20 | 85% / 85% | 100% / 100% | 4.6 | 7.5 | 9.9 |
| tsv + page filter | 20 | 85% | 85% | 100% | 100% | 20 | 85% / 85% | 100% / 100% | 7.0 | 12.4 | 14.9 |

reverse lookup (audio to page), position = middle of a page by ground truth:

| page | position ms | percent | content words in snippet | shared with page | ok |
|---|---|---|---|---|---|
| en_p001 | 34440 | 4.43 | 31 | 28 (90%) | yes |
| en_p006 | 231975 | 29.85 | 31 | 29 (94%) | yes |
| en_p011 | 417887 | 53.78 | 29 | 26 (90%) | yes |
| en_p015 | 565925 | 72.83 | 24 | 18 (75%) | yes |
| en_p020 | 749925 | 96.5 | 29 | 24 (83%) | yes |

misses (plain variant, top-5 miss):

- `en_p011` true 406290 ms (page start 399724), returned [386130], alignment reliable: True, degraded: True (rot -0.27 deg), ocr similarity 0.98
  - OCR excerpt: PRIDE AND PREJUDICE expressed myself uncommonly well just now, when I was teasing Colonel Forster to give us a ball at Meryton?” “With great energy; but it is a subject which always makes a lady energ
- `en_p013` true 487470 ms (page start 475680), returned [465960], alignment reliable: True, degraded: True (rot -0.05 deg), ocr similarity 0.99
  - OCR excerpt: PRIDE AND PREJUDICE Mary had neither genius nor taste; and though vanity had given her application, it had given her likewise a pedantic air and conceited manner, which would have injured a higher deg
- `en_p014` true 524460 ms (page start 511440), returned [500130], alignment reliable: True, degraded: True (rot -1.13 deg), ocr similarity 0.99
  - OCR excerpt: PRIDE AND PREJUDICE the evening, to the exclusion of all conversation, and was too much engrossed by his own thoughts to perceive that Sir William Lucas was his neighbour, till Sir William thus began:

misses with page filtering (top-5):

- `en_p011` true 406290 ms, returned [386130]
- `en_p013` true 487470 ms, returned [465960]
- `en_p014` true 524460 ms, returned [502080]

## de

- audio 2466 s, model `vosk-model-small-de-0.15`, transcription 504 s, 6221 transcript words, index 6221 words
- chapter 6104 words, 26 pages laid out, 18 rendered; alignment: 90.6% of book words matched exactly to a transcript word
- OCR: mean 1.08 s/page, mean word-level similarity to the clean text 0.991

| variant | pages | top-1 | top-5 | top-1 (page start) | top-5 (page start) | reliable pages | top-1 / top-5 on reliable | top-1 / top-5 on reliable (page start) | matcher p50 ms | p95 ms | max ms |
|---|---|---|---|---|---|---|---|---|---|---|---|
| OCR text, no filter | 18 | 61% | 61% | 89% | 89% | 18 | 61% / 61% | 89% / 89% | 4.7 | 8.8 | 16.5 |
| tsv + page filter | 18 | 61% | 61% | 94% | 94% | 18 | 61% / 61% | 94% / 94% | 7.5 | 14.6 | 15.2 |

reverse lookup (audio to page), position = middle of a page by ground truth:

| page | position ms | percent | content words in snippet | shared with page | ok |
|---|---|---|---|---|---|
| de_p001 | 74865 | 3.04 | 34 | 24 (71%) | yes |
| de_p007 | 631550 | 25.61 | 36 | 31 (86%) | yes |
| de_p013 | 1178672 | 47.8 | 36 | 29 (81%) | yes |
| de_p020 | 1819073 | 73.78 | 32 | 27 (84%) | yes |
| de_p026 | 2377675 | 96.43 | 35 | 32 (91%) | yes |

misses (plain variant, top-5 miss):

- `de_p001` true 36950 ms (page start 28110), returned [2790], alignment reliable: True, degraded: True (rot 1.24 deg), ocr similarity 1.00
  - OCR excerpt: DIE VERWANDLUNG Als Gregor Samsa eines Morgens aus unruhigen Träumen erwachte, fand er sich in seinem Bett zu einem ungeheueren Ungeziefer verwandelt. Er lag auf seinem panzerartig harten Rücken und s
- `de_p007` true 597840 ms (page start 585750), returned [582720], alignment reliable: True, degraded: False (rot 0.0 deg), ocr similarity 0.99
  - OCR excerpt: DIE VERWANDLUNG streckte; und gelang es ihm endlich, mit diesem Bein das auszuführen, was er wollte, so arbeiteten inzwischen alle anderen, wie freigelassen, in höchster, schmerzlicher Aufregung. »Nur
- `de_p008` true 703960 ms (page start 678340), returned [676866], alignment reliable: True, degraded: True (rot 1.59 deg), ocr similarity 0.99
  - OCR excerpt: DIE VERWANDLUNG Aber als er wieder nach gleicher Mühe aufseufzend so dalag wie früher, und wieder seine Beinchen womöglich noch ärger gegeneinander kämpfen sah und keine Möglichkeit fand, in diese Wil
- `de_p022` true 1963045 ms (page start 1957090), returned [1947790], alignment reliable: True, degraded: False (rot 0.0 deg), ocr similarity 0.98
  - OCR excerpt: DIE VERWANDLUNG schlimmen, aufihre Ursachen hin nicht mehr zu durchschauenden Folgen am eigenen Leibe zu spüren bekommt. Herr Prokurist, gehen Sie nicht weg, ohne mir ein Wort gesagt zu haben, das mir
- `de_p023` true 2057680 ms (page start 2050030), returned [2033350], alignment reliable: True, degraded: True (rot 0.55 deg), ocr similarity 1.00
  - OCR excerpt: DIE VERWANDLUNG gehalten, beruhigt, überzeugt und schließlich gewonnen werden; die Zukunft Gregors und seiner Familie hing doch davon ab! Wäre doch die Schwester hier gewesen! Sie war klug; sie hatte 
- `de_p025` true 2255140 ms (page start 2235340), returned [2223940], alignment reliable: True, degraded: True (rot 0.03 deg), ocr similarity 1.00
  - OCR excerpt: DIE VERWANDLUNG nicht zu hindern, packte er mit der Rechten den Stock des Prokuristen, den dieser mit Hut und Überzieher auf einem Sessel zurückgelassen hatte, holte mit der Linken eine große Zeitung 
- `de_p026` true 2335720 ms (page start 2329810), returned [2319850], alignment reliable: True, degraded: True (rot 1.02 deg), ocr similarity 0.99
  - OCR excerpt: DIE VERWANDLUNG Vater, sich nach Möglichkeit rasch, in Wirklichkeit aber doch nur sehr langsam umzudrehen. Vielleicht merkte der Vater seinen guten Willen, denn er störte ihn hierbei nicht, sondern di

misses with page filtering (top-5):

- `de_p007` true 597840 ms, returned [581970]
- `de_p008` true 703960 ms, returned [676866]
- `de_p013` true 1142710 ms, returned [1127110]
- `de_p022` true 1963045 ms, returned [1947790]
- `de_p023` true 2057680 ms, returned [2033350]
- `de_p025` true 2255140 ms, returned [2223940]
- `de_p026` true 2335720 ms, returned [2319850]
