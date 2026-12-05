# MangaJisho

An Android OCR Japanese floating dictionary — a Yomitan-style popup dictionary
with on-device manga OCR, like PopLingo. Point the side tab at manga text, and
get definitions in a floating window over any app.

## Features

- **Yomitan dictionary support** — import and query any `.zip` dictionary that
  works with Yomitan (terms, frequency, pitch).
- **Floating dictionary window** — a popup showing definitions over any app.
- **Always-on-top side tab** — an edge handle to start a lookup from any screen.
- **On-device OCR** — a choice of engines (Manga OCR Lite, Baberu OCR,
  PP-OCRv6 Manga, Hayai OCR) plus optional Google Lens.
- **In-place screen selection** — draw a region on the live screen and OCR it.
- **Anki mining** — Yomitan-compatible Handlebars templates, media, audio.
- **Themes** — light/dark/system, dynamic colour, a large set of fixed themes
  ported from Komikku, and a seed-colour Custom theme.

## Build

Gradle (Kotlin DSL), single `:app` module, package `app.mangajisho`.

```sh
./gradlew assembleDebug
```

The debug build bundles the OCR model weights by default (large APK). On the first
bundled build, Gradle downloads missing model files into `app/src/models/assets`
from pinned upstream revisions and verifies their expected size and SHA-256.
The `.onnx` and `.tflite` files are ignored by Git; small vocabulary,
dictionary, tokenizer, and position-table support files remain tracked. Run
`./gradlew :app:downloadOcrModels` to populate the local directory explicitly.
Use `-PmjModelsDir=<path>` for another directory or `-PmjVerifyModels=true` to
hash-check files already present.

Pass `-PmjBundleModels=false` for the download-only build used by release; the
app downloads selected models at runtime in that build.

### App versioning

Tag release versions on `master` as `vMAJOR.MINOR.PATCH` (for example,
`v0.4.2`). Gradle reads the nearest reachable version tag during the build.
Builds on `master` use the tag as-is; other branches append the sanitized
branch name and short commit hash, such as `v0.4.2-dev-8a96265` or
`v0.4.2-feature-reader-fix-8a96265`. Before the first version tag, the base is
`v0.0.0`. Android's `versionCode` is the git commit count.

When adding GitHub Actions builds, fetch full history and tags (`fetch-depth: 0`)
so Gradle can derive the same version from CI checkouts.

## Credits

- **Yomitan** (https://github.com/yomidevs/yomitan) — the result rendering, Anki
  field templates/helpers and audio logic are ports of Yomitan, used under the
  GNU GPL v3.0 or later.
- **Komikku** (https://github.com/komikku-app/komikku), itself built on
  TachiyomiSY / Mihon / Tachiyomi (`Copyright 2015 Javier Tomás`) — the fixed
  app colour themes are ported 1:1, used under the Apache License 2.0. Per-theme
  credits (LuftVerbot, ghostbear, ztimms73, CarlosEsco/Jays2Kings/CrepeTF, Osyx,
  CrepeTF, Soitora, NahutabDevelop, Riztard) are listed in
  `THIRD_PARTY_NOTICES.md`.
- **Catppuccin** (MIT), **Nord** (MIT), **Tokyo Night** (MIT) — colour palettes.
- **hoshidicts** (MIT), **MaterialKolor / material-color-utilities** (MIT),
  **colorpicker-compose** (Apache-2.0), **Handlebars.java** (Apache-2.0),
  **AndroidX / Jetpack Compose** (Apache-2.0), **Google AI Edge LiteRT**
  (Apache-2.0), **ONNX Runtime** (MIT).

The full text of every third-party license is in
[`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md), and is also bundled in the
app under Settings → About → Open-source licenses.

## License

Copyright (C) 2026 MangaJisho contributors

MangaJisho is free software: you can redistribute it and/or modify it under the
terms of the **GNU General Public License, version 3 or later** (see
[`LICENSE`](LICENSE)).

Because the app includes GPL-3.0-or-later portions derived from Yomitan, the
combined work is distributed under the GPL. The **Corresponding Source** is this
repository, including the exact revision the binary was built from.
