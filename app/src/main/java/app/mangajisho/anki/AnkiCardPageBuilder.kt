package app.mangajisho.anki

/**
 * Renders one stored card as a self-contained HTML preview for the Anki tab's
 * detail view. Field values are the exact HTML sent to Anki, so ruby and
 * structured content render as on the card; the local screenshot copy shares
 * the `{screenshot}` filename, so its `<img src>` resolves against the WebView
 * base URL (the store's media dir).
 */
object AnkiCardPageBuilder {

    fun build(
        record: AnkiCardRecord,
        dark: Boolean,
        backgroundHex: String,
        textHex: String,
        mutedHex: String,
        borderHex: String
    ): String {
        val body = StringBuilder()
        if (record.fields.isEmpty()) {
            body.append("<div class=\"empty\">No fields</div>")
        }
        record.fields.forEach { (name, value) ->
            body.append("<div class=\"field\">")
            body.append("<div class=\"field-name\">").append(escape(name)).append("</div>")
            body.append("<div class=\"field-value\">")
            if (value.isBlank()) {
                body.append("<span class=\"empty\">(empty)</span>")
            } else {
                // Card fields are stored HTML that may have been authored in
                // AnkiDroid / imported from a shared deck, and this page is
                // loaded into a JS-enabled WebView with file access, so the
                // active-content vectors are stripped exactly as the duplicate
                // preview does. Legitimate markup (ruby, tables, img, inline
                // styles) is untouched.
                body.append(DuplicateCardPageBuilder.sanitizeFieldValue(value))
            }
            body.append("</div></div>")
        }
        return """
            <!DOCTYPE html>
            <html>
            <head>
            <meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=1">
            <style>
            :root { color-scheme: ${if (dark) "dark" else "light"}; }
            html, body { margin: 0; padding: 0; background: $backgroundHex; }
            body {
                color: $textHex;
                font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
                font-size: 16px;
                line-height: 1.55;
                padding: 12px 16px 20px 16px;
                -webkit-text-size-adjust: 100%;
                overflow-wrap: anywhere;
            }
            .field {
                padding: 10px 0 12px 0;
                border-bottom: 1px solid $borderHex;
            }
            .field:last-child { border-bottom: none; }
            .field-name {
                font-size: 11px;
                letter-spacing: 0.04em;
                text-transform: uppercase;
                color: $mutedHex;
                margin-bottom: 6px;
            }
            .field-value img { max-width: 100%; height: auto; border-radius: 6px; cursor: pointer; }
            .field-value table { border-collapse: collapse; }
            .field-value td, .field-value th { border: 1px solid $borderHex; padding: 2px 6px; }
            .field-value ruby rt { font-size: 0.55em; }
            .empty { color: $mutedHex; font-style: italic; }
            a { color: $textHex; }
            </style>
            </head>
            <body>$body
            <script>
            (function () {
                document.addEventListener('click', function (e) {
                    var el = e.target;
                    while (el && el.tagName !== 'IMG') el = el.parentElement;
                    if (el) {
                        e.preventDefault();
                        window.location.href = '${IMAGE_OPEN_URL}';
                    }
                }, true);
            })();
            </script>
            </body>
            </html>
        """.trimIndent()
    }

    /** Custom-scheme URL the detail WebView intercepts for image taps. */
    const val IMAGE_OPEN_URL = "mangajisho-card-image://open"

    private fun escape(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}
