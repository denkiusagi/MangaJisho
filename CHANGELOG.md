# Changelog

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
