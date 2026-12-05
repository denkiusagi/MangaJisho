package app.mangajisho.webview

import android.webkit.WebResourceResponse
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream
import java.net.URI
import java.util.Locale
import java.net.URLDecoder

/**
 * Base URL result pages are loaded with. It must be a real absolute URL (not
 * null): with a null base the document's origin is opaque (`about:blank`),
 * and tapping a relative `?query=…` link is then treated as a blocked popup
 * (`about:blank#blocked`) instead of reaching [shouldOverrideUrlLoading] with
 * the link URL. Using Yomitan's own `search.html` shape also means absolute
 * Yomitan links copied into dictionaries resolve as internal automatically.
 */
const val RESULT_BASE_URL = "https://mangajisho.local/search.html"

/** [RESULT_BASE_URL]'s host — the only absolute form internal links accept. */
const val RESULT_HOST = "mangajisho.local"

/**
 * Handles link taps in Yomitan-faithful result pages (used by both the Search
 * tab and the floating dictionary popup).
 *
 * Yomitan renders two kinds of links, and the renderer keeps both verbatim:
 * - internal "see also" links in Yomitan search-URL form,
 *   `?query=<urlencoded>&wildcards=off&...` (see
 *   `StructuredContentGenerator._createLinkElement`), which Yomitan resolves
 *   into a new dictionary search — [onInternalLookup] receives the decoded
 *   `query` term so the host can look it up recursively;
 * - external links (`https://…`, e.g. JMdict/Tatoeba attribution), opened
 *   outside the app via [onExternalLink].
 *
 * No JavaScript is involved; everything is driven by URL interception.
 */
class DictionaryWebViewClient(
    private val onInternalLookup: (query: String) -> Unit,
    private val onExternalLink: (url: String) -> Unit,
    // Null (default) = Anki taps are swallowed so the page never blanks;
    // hosts pass a handler to run the add flow.
    private val onAnkiAction: ((entryIndex: Int, formatIndex: Int) -> Unit)? = null,
    // Null (default) = tapping the ADDED note-card icon is swallowed; hosts
    // pass a handler to show the matched duplicate card.
    private val onAnkiDuplicate: ((entryIndex: Int, formatIndex: Int) -> Unit)? = null,
    // Null (default) = audio taps are swallowed; hosts pass a handler to
    // play the entry's pronunciation audio.
    private val onAudioAction: ((entryIndex: Int) -> Unit)? = null,
    // Null (default) = debug taps are swallowed; hosts open the per-source
    // audio debug view (`onAudioDebugOpen`) and play single debug items
    // (`onAudioDebugPlay`).
    private val onAudioDebugOpen: ((entryIndex: Int) -> Unit)? = null,
    private val onAudioDebugPlay: ((entryIndex: Int, sourceId: String, urlIndex: Int) -> Unit)? = null,
    // Fired when a page finishes loading; hosts use it to restore a saved
    // scroll position after state-only re-renders (button throbbers etc.).
    private val onPageFinished: (() -> Unit)? = null,
    /** Whether imported dictionary CSS may fetch HTTP(S) subresources. */
    private val allowExternalResources: () -> Boolean = { false }
) : WebViewClient() {

    override fun shouldInterceptRequest(
        view: WebView,
        request: WebResourceRequest
    ): WebResourceResponse? {
        if (!shouldBlockDictionaryResource(request.url.toString(), allowExternalResources())) {
            return null
        }
        return WebResourceResponse(
            "text/plain",
            "UTF-8",
            ByteArrayInputStream(ByteArray(0))
        )
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        return handleUrl(request.url.toString())
    }

    override fun onPageFinished(view: WebView, url: String?) {
        onPageFinished?.invoke()
    }

    private fun handleUrl(url: String): Boolean {
        val anki = app.mangajisho.anki.AnkiButtonRenderer.parseAnkiAction(url)
        if (anki != null) {
            onAnkiAction?.invoke(anki.first, anki.second)
            return true
        }
        val duplicate =
            app.mangajisho.anki.AnkiButtonRenderer.parseAnkiDuplicateAction(url)
        if (duplicate != null) {
            onAnkiDuplicate?.invoke(duplicate.first, duplicate.second)
            return true
        }
        when (val debug = app.mangajisho.audio.AudioButtonRenderer.parseAudioDebugAction(url)) {
            is app.mangajisho.audio.AudioButtonRenderer.DebugAction.Open -> {
                onAudioDebugOpen?.invoke(debug.entry)
                return true
            }
            is app.mangajisho.audio.AudioButtonRenderer.DebugAction.Play -> {
                onAudioDebugPlay?.invoke(debug.entry, debug.sourceId, debug.index)
                return true
            }
            null -> Unit
        }
        val audioEntry = app.mangajisho.audio.AudioButtonRenderer.parseAudioAction(url)
        if (audioEntry != null) {
            onAudioAction?.invoke(audioEntry)
            return true
        }
        val query = extractYomitanQuery(url)
        if (query != null) {
            onInternalLookup(query)
            return true
        }
        if (url.startsWith("http://", ignoreCase = true) ||
            url.startsWith("https://", ignoreCase = true)
        ) {
            onExternalLink(url)
            return true
        }
        // Anything else (fragments, unknown schemes, unresolvable relative
        // links): swallow the tap. Letting the WebView navigate to these
        // replaces the results with a blank/error page.
        return true
    }
}

/** Pure policy for subresources in dictionary result pages. */
internal fun shouldBlockDictionaryResource(url: String, allowExternal: Boolean): Boolean {
    val uri = runCatching { URI(url) }.getOrNull() ?: return true
    val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return true
    if (scheme == "data" || (scheme == "about" && url == "about:blank")) return false
    if (scheme == "https" && uri.host.equals(RESULT_HOST, ignoreCase = true)) return false
    if (scheme == "http" || scheme == "https") return !allowExternal
    // In particular, never let imported stylesheet URLs read local files or
    // arbitrary content-provider resources from either result WebView.
    return true
}

/**
 * Extracts the `query` term from a Yomitan internal link, or null when [url]
 * is not one. Only links without a host (the `?...` form our renderer emits)
 * or Yomitan `search.html` URLs count as internal, so an external URL that
 * happens to carry a `query` parameter still opens in the browser.
 *
 * Pure JVM logic (no Android APIs) so it can be unit-tested; decoding mirrors
 * the single form-decoding pass browsers apply to such links.
 */
internal fun extractYomitanQuery(url: String): String? {
    val withoutFragment = url.substringBefore('#')
    val qIndex = withoutFragment.indexOf('?')
    if (qIndex < 0) return null
    val beforeQuery = withoutFragment.substring(0, qIndex)
    if (beforeQuery.contains("://")) {
        // Absolute URL: internal only for Yomitan search pages — and only our
        // own host, so `https://evil.example/search.html?query=x` is not
        // hijacked into a local lookup (hoshidicts runs it as a dictionary
        // query); it opens in the browser.
        if (!beforeQuery.startsWith("https://$RESULT_HOST/") &&
            beforeQuery != "https://$RESULT_HOST"
        ) {
            return null
        }
        val path = beforeQuery.substringAfter("://").substringAfter('/', "")
        if (!path.endsWith("search.html")) return null
    }
    val queryString = withoutFragment.substring(qIndex + 1)
    for (param in queryString.split('&')) {
        if (!param.startsWith("query=")) continue
        val raw = param.substring("query=".length)
        if (raw.isEmpty()) return null
        return runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
            .takeIf { it.isNotBlank() }
    }
    return null
}

/**
 * Back-stack of result pages for the floating popup's local back button.
 * Pure logic (no Android dependencies) so it can be unit-tested.
 */
internal class PopupHistory {
    /**
     * Bounded: each entry is a full rendered results page, and chase-your-tail
     * "see also" sessions (or a loop between two linked pages) would otherwise
     * grow this without limit. Dropping the *oldest* allocation matches how
     * the back button is actually used — recent pages stay reachable.
     */
    private val stack = ArrayDeque<String>()
    private var current: String? = null

    /** Shows [html], remembering the page it replaces (unless it's the first). */
    fun show(html: String) {
        current?.let {
            stack.addLast(it)
            while (stack.size > MAX_HISTORY) stack.removeFirst()
        }
        current = html
    }

    /**
     * Replaces the current page without pushing the old one — for in-place
     * updates (e.g. refining a lookup as the OCR text selection changes).
     */
    fun replaceCurrent(html: String) {
        current = html
    }

    /** Pops back to the previous page, or null when the stack is empty. */
    fun goBack(): String? {
        if (stack.isEmpty()) return null
        current = stack.removeLast()
        return current
    }

    fun clear() {
        stack.clear()
        current = null
    }

    private companion object {
        /** Results pages are large; 16 deep is far past any real back trail. */
        const val MAX_HISTORY = 16
    }
}
