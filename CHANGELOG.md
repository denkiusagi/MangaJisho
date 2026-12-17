# Changelog

## 0.1.1

A small follow-up to the first release, adding in-app updates and fixing several popup, OCR and Anki issues.

### New features

- **In-app updates:** release builds now check GitHub Releases on app start and offer to download and install a newer version. You can choose Update, Not now or Skip this version, and after updating a What's New dialog summarises the changes. **Settings → About** gains a manual **Check for updates** action and a **Release history** screen. Development builds never install updates, but still show the release history.

### Fixes

- **Anki furigana-plain fields:** `{sentence-furigana-plain}` and `{furigana-plain}` now keep the boundary spaces Anki's `{{furigana:}}` filter needs, so exported cards no longer glue kana onto the start of ruby bases. Cards exported before this fix need to be re-added or overwritten once to refresh their fields.
- **Anki add feedback:** add confirmations and errors are now delivered through one app-wide channel, so they appear whether the card was added from the app or from the overlay popup. Failed adds that previously gave no message now report the reason.
- **Default Handlebars template:** corrected the `glossary-stripped` partial name (previously misspelled `glossary-striped`), matching the template's picker entry.
- **OCR timeout and cancellation:** a single OCR request now times out after 30 seconds, and a new lookup cancels any superseded one, so a slow or stuck engine can no longer block later lookups.
- **Screen-selection popup:** the popup now keeps the complete OCR passage instead of only its first detected text block, and no longer splits a screen selection into sentence pages.
- **Popup system back:** pressing the system back button or using the predictive-back gesture now closes the dictionary popup. This works on Android 13+ and on older versions, without affecting the selection or screenshot overlay.

## 0.1.0

First public release.

### Highlights

- **Look up Japanese text anywhere:** an always-on-top edge handle opens a screen-area selection and shows a dictionary popup over the current app. The handle can also be dragged over selectable text in supported apps, and Android's text-selection menu includes a MangaJisho action.
- **Yomitan dictionary support:** import Yomitan-compatible `.zip` dictionaries (term, frequency and pitch-accent), reorder them, and disable the ones you don't want.
- **Yomitan-style results:** structured content, per-dictionary CSS, frequency information, pitch accents, pronunciation audio, cross-entry links and Anki buttons, rendered in the app and in the popup.
- **Manga OCR:** on-device engines (Manga OCR Lite, Baberu OCR, PP-OCRv6 Manga, Hayai OCR) plus Google Lens as an online option, with an independently selectable line detector.
- **Furigana:** detect furigana in manga text, show or hide readings in the popup, and use the recognised readings in Anki cards.
- **Camera and gallery OCR:** photograph a page or pick an image, split it into reading blocks, and tap a balloon to look it up. Results can open in the popup or the Dictionary tab.
- **Anki integration:** add cards with AnkiDroid or AnkiConnect, customise fields with Yomitan-compatible Handlebars templates, and include sentence text with furigana, screenshots, pronunciation audio and detected manga/chapter/page source information.
- **Anki card browser:** browse, preview, edit, re-screenshot and delete cards, with configurable swipe actions.
- **Reader source detection:** detect manga, chapter and page metadata from supported Tachiyomi-family readers for Anki cards.
- **Reading and appearance options:** light/dark and custom colour themes, AMOLED black, popup style (floating window or bottom sheet), trim slider, and a configurable edge handle.

### Notes

- Release builds do not bundle OCR model weights; download only the packs you need from **Settings → OCR**.
- Dictionaries are not included. Import Yomitan-compatible `.zip` files.
- Requires Android 8.0 (API 26) or later. Builds target `arm64-v8a` devices and `x86_64` emulators.
- See the **Known limitations** section in the README for OCR, Anki, network, backup and accessibility caveats.
