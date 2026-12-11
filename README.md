# Kokoro Reader

An Android app that reads your books (EPUB / TXT) aloud, entirely on the phone, with the
[Kokoro](https://huggingface.co/hexgrad/Kokoro-82M) voice model running through
[sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx).

- **Library & reader** — import EPUB or TXT, the current sentence is highlighted, tap to jump, progress is remembered.
- **Natural pacing** — punctuation-aware pauses, numbers/years/money/times spoken as words, abbreviations expanded.
- **Different voices for different people** — characters are found automatically ("…," said Alice) and each gets a voice; you can change any of them.
- **Voice Studio** — design your own voices by mixing the built-in ones (e.g. 60% Heart + 40% Emma) and shifting pitch.
- **Expressive reading** — shouts, whispers, sighs and excitement change the pace; game-style `[system messages]` get their own voice.
- **Built for ~4 GB phones** — the model is shrunk to int8 in the build and checked against the full model before it ships.

## Build (no PC needed)

Everything is built by GitHub Actions: open the **Actions** tab → **Build APK** → **Run workflow**.
After a few minutes, download `KokoroReader.apk` from **Releases → latest** and install it.
The release notes show the model that was shipped, its size, and its measured speed and memory.

## Updating the app

All builds are signed with the key in `ci/kokoro-reader.jks` (a personal-use key that is public in this repo) and get a
rising version number, so a new APK installs over the old one. Anyone with this key could sign an app that replaces yours,
so don't reuse it for anything you publish; make your own key for that.

## Layout

| Path | What it is |
|---|---|
| `app/src/main/kotlin/com/kittenml/kittentts/core` | Pure Kotlin logic (text, dialogue, numbers, emotion, voice mixing); unit-tested |
| `app/src/main/kotlin/com/kittenml/kittentts` | Android layer: engine, reading service, library |
| `app/src/main/kotlin/com/k2fsa/sherpa/onnx/Tts.kt` | sherpa-onnx Kotlin API (Apache-2.0, v1.13.8) |
| `ci/prepare_model.py` | Downloads Kokoro, quantizes, tests, packages `kokoro.zip` |
| `ci/build.sh` | The whole CI build |

## Licenses

App code: Apache-2.0. Kokoro model: Apache-2.0. sherpa-onnx: Apache-2.0. eSpeak-ng (pronunciation of unknown words,
bundled inside sherpa-onnx): GPL-3.0 — fine for personal use, but check it before you distribute the app.
