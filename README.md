# MangaJisho

MangaJisho is an Android Japanese dictionary for reading manga and other Japanese text. It uses OCR to find text, then shows dictionary entries in a popup or in the app.

![MangaJisho app screens](blob/readme/screens.png)

## Features

- **Look up text anywhere** — use the always-on-top edge tab to select text on screen and open a dictionary popup. You can also drag the tab over selectable text in supported apps, or use Android's text-selection action.
- **OCR for manga** — select a region on screen, or open a photo from the camera or gallery. OCR is split into reading blocks where possible, with navigation between sentences in longer blocks.
- **Choose an OCR engine** — on-device options include Manga OCR Lite, Baberu OCR, PP-OCRv6 Manga and Hayai OCR. Google Lens is available as an online option. Text detection can be configured independently for compatible engines.
- **Furigana support** — detect readings in manga text, show or hide them, and use the recognized readings when creating Anki cards.
- **Yomitan dictionaries** — import dictionary `.zip` files compatible with Yomitan, including term, frequency and pitch-accent dictionaries. Reorder and disable dictionaries to control lookup priority.
- **Yomitan-style results** — definitions support structured content, dictionary styles, frequency information, pitch accents, audio and links between entries.
- **Anki integration** — add and manage cards with AnkiDroid or AnkiConnect, customize card fields with Handlebars templates, and include sentence text, screenshots and audio.
- **Reading tools and customization** — browse created cards, play pronunciation audio, choose from light/dark and color themes, and configure the popup and edge tab.
- **Reader source detection** — optionally detect manga, chapter and page information from supported Tachiyomi-family reader apps for Anki cards.

## Download and setup

Download the latest APK from [GitHub Releases](https://github.com/denkiusagi/MangaJisho/releases). MangaJisho requires **Android 8.0 (API 26) or later**. See [CHANGELOG.md](CHANGELOG.md) for release notes and known limitations.

For a first lookup:

1. Import one or more Yomitan-compatible `.zip` dictionaries from **Settings → Dictionaries**. Dictionary files are not included with the app; use dictionaries whose licenses permit your use.
2. In **Settings → OCR**, choose an OCR engine and, if needed, a text-detection model. Download the model packs you want to use. This requires an internet connection and enough free storage; the app downloads only the selected models.
3. To look up text over other apps, enable the MangaJisho accessibility service when Android prompts you. It powers the edge tab, screen selection, and text reading. You can turn it off again in Android's Accessibility settings.

Camera access is only needed for taking a photo inside the app; gallery OCR does not require it. Anki and reader integrations are optional.

### Model downloads and network use

Released builds do not bundle the large OCR model weights. Downloaded models are stored on the device and can be removed from **Settings → OCR**. Most OCR engines run locally after their models are installed. Google Lens is an online engine and sends the selected image to Google for recognition. Model downloads, online OCR and pronunciation audio require network access.

## How to use it

- **On-screen lookup:** tap the edge tab, draw a rectangle around Japanese text, and confirm. In the popup, tap a different character or use the underline picker to choose where the dictionary lookup begins.
- **Camera or gallery:** open the OCR tab, take a photo or choose an image, then tap a detected text block to read it. The image can be zoomed and panned.
- **Search:** enter Japanese text in the Dictionary tab for a regular in-app lookup.
- **Anki:** connect AnkiDroid or configure AnkiConnect in **Settings → Anki**, then add a card from a dictionary result or the card browser.

## Known limitations

- **Dictionaries and OCR models are not bundled.** Import Yomitan-compatible `.zip` dictionaries and download the OCR model packs you need. Dictionaries are user-supplied; use ones whose licenses permit your use.
- **OCR accuracy depends on the engine, detector and image.** When text detection is disabled, recogniser-only engines have no "no text" class, so blank, screentone or artwork selections can produce plausible-looking but incorrect text. Keep line detection on for best results.
- **Online features send data to third parties.** Google Lens uploads the selected image to Google for recognition. Model downloads and pronunciation audio (jpod101, Jisho, Jotoba) also require network access.
- **Anki supports term cards only.** Kanji cards and some Yomitan-specific note data (real part-of-speech classes, nasal/devoice pitch positions, some cloze/media markers) are unavailable, so stock templates may render those parts empty. AnkiDroid users must enable AnkiDroid's API and grant access.
- **The AnkiConnect API key is device-bound.** It is encrypted with the Android Keystore, excluded from backups and settings export, and must be re-entered after moving to a new device or reinstall.
- **Reader source detection is limited to supported Tachiyomi-family apps** (Settings → Integrations) and requires the accessibility service.
- **Screen and camera OCR rely on the accessibility service** for the overlay and screenshot capability. Some OEMs restrict overlays or screenshots.
- **CPU support:** `arm64-v8a` devices and `x86_64` emulators only. There are no 32-bit (`armeabi-v7a`/`x86`) builds.
- **Accessibility must be re-enabled after an update/reinstall** if Android turns the service off.
- **In-app updates are release-build only.** Release builds check GitHub Releases on launch and offer to download and install newer versions; development builds never install updates. You can also check manually or view release history in **Settings → About**.
- **Model downloads are pinned to specific upstream revisions.** If a host removes a file, downloading that model may fail until the catalogue is updated.

## Building from source

MangaJisho is an Android Studio / Gradle project written in Kotlin with Jetpack Compose. It has two Gradle modules: `:app` and the vendored `:hoshidicts` dictionary engine.

### Requirements

- Android Studio with the Android SDK Platform 37 installed
- JDK 17 (Android Studio's bundled runtime is suitable)
- Android NDK and CMake for the native `:hoshidicts` module; Gradle/Android Gradle Plugin will prompt to install required components

The app supports `arm64-v8a` devices and `x86_64` emulators. Its minimum Android version is API 26.

### Build commands

From the project root, build a debug APK with Android Studio or the Gradle wrapper. To install it, use Android Studio's Run action or install the APK from `app/build/outputs/apk/debug/` on a device.

```sh
# macOS / Linux
./gradlew assembleDebug

# Windows PowerShell
.\gradlew.bat assembleDebug
```

The default debug build bundles OCR model assets and is large (about 389 MB).
Gradle downloads missing model files into `app/src/models/assets` from pinned
upstream revisions and verifies their expected size and SHA-256. These `.onnx`
and `.tflite` files are ignored by Git; small vocabulary, dictionary, tokenizer,
and position-table support files remain tracked. You can populate the local directory explicitly with
`./gradlew :app:downloadOcrModels`. Set `-PmjModelsDir=<path>` to use another
directory, or `-PmjVerifyModels=true` to hash-check files already present.

To build a smaller APK that downloads models from within the app instead:

```sh
# macOS / Linux
./gradlew assembleDebug -PmjBundleModels=false

# Windows PowerShell
.\gradlew.bat assembleDebug -PmjBundleModels=false
```

The download-only APK is about 136.5 MB. Release builds always exclude the model weights. APKs are written under `app/build/outputs/apk/`.

Release builds produce two ABI-split assets named with the app version:
- `MangaJisho-<version>-arm64-v8a.apk` - arm64 phones (smaller)
- `MangaJisho-<version>-universal.apk` - arm64 phones and x86_64 emulators

Upload both to GitHub Releases. Debug builds keep a single universal `app-debug.apk`.

Debug builds use the separate application ID `app.mangajisho.dev` and appear as
**MJ-Dev**, so they can be installed alongside the release app
(`app.mangajisho`). App data, accessibility-service state, and permissions are
separate between the two installs.

### Helper scripts

PowerShell and bash versions live in `scripts/`:

```powershell
.\scripts\build.ps1        # build dev and deploy to the emulator
.\scripts\build.ps1 -d     # build dev and deploy to all connected devices
.\scripts\build.ps1 -r     # build release and deploy to the emulator
.\scripts\build.ps1 -rn    # build release, do not deploy
.\scripts\test.ps1         # run JVM unit tests
.\scripts\test.ps1 -i      # run full instrumentation suite on the emulator
.\scripts\test.ps1 -s      # run instrumentation smoke suite on the emulator
```

```sh
./scripts/build -rd        # build release and deploy to all connected devices
./scripts/build -n         # build dev, do not deploy
./scripts/test -u          # JVM unit tests (same as no flags)
```

Flags can be combined in any order (`-rd`, `-dr`, `-rn`, `-dn`, ...). Use `-h`
on either script for the full help text.

### Signing release builds

Debug builds use Gradle's local debug key and need no signing setup. A release
build also works without a key, but Gradle produces an **unsigned** APK that
cannot be installed until it is signed. To make a locally signed release:

1. Create the ignored `secrets/` directory (PowerShell:
   `New-Item -ItemType Directory -Force secrets`; macOS/Linux: `mkdir -p secrets`),
   then create a private signing key:

   ```sh
   keytool -genkeypair -v \
     -keystore secrets/mangajisho-release.jks \
     -storetype PKCS12 -alias mangajisho \
     -keyalg RSA -keysize 4096 -validity 10000
   ```

   `keytool` prompts for the passwords and certificate details. PKCS12 uses the
   same password for the store and key; use that value for both password fields
   in the properties file. Keep the keystore and passwords backed up securely;
   losing them prevents future updates signed with that key.

2. Copy `keystore.properties.example` to `secrets/keystore.properties` and set
   the passwords. The example uses a repository-root-relative keystore path.
   The whole `secrets/` directory is git-ignored.

3. Build with `./gradlew assembleRelease` (Windows:
   `.\gradlew.bat assembleRelease`). The signed APKs are
   `app/build/outputs/apk/release/MangaJisho-<version>-arm64-v8a.apk` and
   `app/build/outputs/apk/release/MangaJisho-<version>-universal.apk`.

For CI, set `RELEASE_STORE_FILE`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`
and `RELEASE_KEY_PASSWORD` as environment variables. Decode a base64-encoded
keystore secret to a temporary file on the runner and set `RELEASE_STORE_FILE`
to that file's path. Never commit the keystore or its passwords.

Forks can create and use their own signing key. If distributing a fork
separately from MangaJisho, change `applicationId` in `app/build.gradle.kts` so
both apps can be installed together. Android only allows an installed app to
be updated by a build signed with the same key. Forks distributing binaries
must also follow the GPL and third-party notice requirements below.

Run the local JVM unit tests with:

```sh
./gradlew :app:testDebugUnitTest
```

### Versioning

Release versions use Git tags in the form `vMAJOR.MINOR.PATCH` (for example, `v0.4.2`). Gradle derives the app version from the nearest reachable version tag. Development builds include the branch name and short commit hash; before the first version tag, the base version is `v0.0.0`. CI builds should fetch full Git history and tags (`fetch-depth: 0`) so version derivation works consistently.

### Releases and in-app updates

Release builds check the repository's GitHub Releases (`denkiusagi/MangaJisho` by default) on app start and offer to download and install a newer version. The release process must:

1. Add a `## MAJOR.MINOR.PATCH` section for the new version to `CHANGELOG.md` before tagging. The app reads release notes from `CHANGELOG.md` at the latest release tag (the GitHub release body is only a fallback).
2. Create the tag on the tip of `master`, so the commit-count `versionCode` keeps increasing. Android refuses to install an APK with a lower `versionCode` than the installed app.
3. Attach both release-signed APKs to the GitHub release, keeping the names `MangaJisho-v<version>-arm64-v8a.apk` and `MangaJisho-v<version>-universal.apk`. The installer requires the same signing key as the installed app.

Development builds (`app.mangajisho.dev`) never check for or install updates; their About screen still shows the release history. To test the updater end to end against a scratch GitHub repository, build a release variant with `-PmjUpdateRepo=<owner>/<repo>` (signed with the same release key as the installed test build).

## License and acknowledgements

MangaJisho is licensed under the [GNU General Public License v3 or later](LICENSE). The repository is the Corresponding Source for builds of the app.

The app incorporates work from [Yomitan](https://github.com/yomidevs/yomitan), including its result rendering, Anki templates/helpers and audio logic. It also uses hoshidicts, Komikku/Tachiyomi theme work, and other open-source libraries. Full attributions and license texts are in [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md), also available in the app under **Settings → About → Open-source licenses**.
