package com.du.mangajisho.source

import android.graphics.Point
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Reads the manga title and chapter out of a Tachiyomi-family reader
 * (Tachiyomi, Mihon, Komikku, and any other fork) while a chapter is open.
 *
 * ## Why this works on every fork
 *
 * A fork rebrands the *package* (`eu.kanade.tachiyomi` → `app.komikku`) and
 * nothing else that matters here. The reader is still driven by the layout in
 * `activity_reader.xml` and hosted by `ReaderActivity`, so the node ids
 * `reader_pager` / `viewer_container` and the activity class
 * `…ui.reader.ReaderActivity` survive verbatim. Matching on those — rather than
 * on a package allowlist — is what keeps this working for forks that do not
 * exist yet, and is why [matches] never looks at a package name.
 *
 * The title/chapter pair lives in the reader's top bar. Every fork also hides
 * that bar while you read (it auto-hides a few seconds after you open a
 * chapter), and when it is hidden the nodes are gone from the tree entirely —
 * not present-but-invisible. That is the whole reason [read] can return null on
 * a window this integration has already matched, and the reason
 * [toggleVisibility] exists: one `ACTION_CLICK` on the page reveals the bar,
 * and the same click puts it back.
 *
 * ## Verified on device
 *
 * Komikku 1.14.1 (emulator, API 37) with the bar shown exposes:
 * `TextView "Kagura Bachi"` at y 112–210 and `TextView "Ch.134"` directly below
 * it at y 210–280. With the bar hidden only the page counter `8 / 16` remains,
 * which never matches [CHAPTER_PATTERN] — that is precisely how the hidden bar
 * is detected without any heuristics.
 */
class TachiyomiReaderDetector : SourceDetector {

    override val id: String = ID

    override val displayName: String = "Tachiyomi Forks"

    override val description: String = "Extract manga metadata from app"

    /**
     * Structural match, with the activity class as a second opinion.
     *
     * The primary signal is the reader's own widget: a `ViewPager` filling the
     * window. It needs no view ids, no package name and no activity name, so it
     * holds for Tachiyomi, Mihon, Komikku and any fork that has not rewritten
     * its reader — including one that ships after this was written.
     *
     * The reader layout ids and the `…ui.reader.ReaderActivity` class are also
     * accepted when the framework happens to expose them: on some builds
     * `viewIdResourceName` comes back null throughout, which is why the widget
     * match has to stand alone, and on others no window-state event has fired
     * yet, so the class cannot be relied on either. Either signal alone is
     * enough.
     */
    override fun matches(context: SourceContext, snapshot: TreeSnapshot): Boolean =
        snapshot.hasClass(PAGER_CLASS) ||
            snapshot.hasViewId(READER_PAGER_ID) ||
            snapshot.hasViewId(VIEWER_CONTAINER_ID) ||
            isTachiyomiReaderActivity(context.activityClass)

    /**
     * Whether a tap is safe here.
     *
     * Two independent ways to be sure we are on the reader screen:
     *
     *  * the cached activity class is a Tachiyomi-family `ReaderActivity` — the
     *    strongest signal, and fork-proof, but absent whenever the accessibility
     *    service bound before any window-state event fired (e.g. the user
     *    launched MangaJisho with the reader already open). It is also why a
     *    user sitting on the reader's *library* or *browse* screen is refused:
     *    those are a different activity, and tapping there would open something
     *    instead of revealing the chapter title.
     *  * the tree already showed a page counter or a chapter — which the
     *    persistent `10 / 20` bottom bar always does, even with the chrome
     *    hidden. This survives the cold-start case and needs no cached state.
     *
     * Either alone is enough. Both are checked here, after recognition has
     * already established that this really is a Tachiyomi-family window, so the
     * tap can only ever land inside a reader — never in a generic tabbed UI
     * that happened to contain a `ViewPager`.
     */
    override fun canReveal(context: SourceContext, current: MangaSourceInfo): Boolean =
        isTachiyomiReaderActivity(context.activityClass) ||
            current.pageCount > 0 ||
            current.hasChapter

    /**
     * Reads whichever of the three fields the reader is showing right now.
     *
     * The reader shows the page counter and the title bar at *different* times,
     * and the two are mutually exclusive in practice:
     *
     *  * chrome hidden — the persistent bottom counter `8 / 16` is the only text
     *    left in the tree, so this pass yields the page and nothing else;
     *  * chrome visible — the top bar yields the series and chapter, and the
     *    counter is replaced by the seekbar's two end labels (`16`, `16`),
     *    which give the page count but not the current page.
     *
     * So a complete read genuinely needs both states, which is what
     * [SourceManager] merges them for. Returning a partially filled
     * [SourceRead.Partial] rather than null is the whole point.
     */
    override fun read(context: SourceContext, snapshot: TreeSnapshot): SourceRead {
        val page = readPage(snapshot)
        // Only the reader's *chrome* carries the title and the chapter. The
        // manga page itself is a view in the same window and its text is in the
        // same tree: a chapter-final page reading "Previous: Chapter 48 /
        // Current: Chapter 49" would otherwise be picked up as a perfectly good
        // `Ch.49` with `Previous:` as the series title — and, being complete,
        // it would short-circuit the reveal and quietly give Anki a wrong
        // source. The top bar is the top sliver of the window, so the band is
        // positional and expressed as a fraction of the window height rather
        // than in pixels.
        val band = (snapshot.windowHeight * TOP_BAND_FRACTION).toInt()
        val candidates = snapshot.texts
            .filterNot { isPageCounter(it.text) }
            .filter { band <= 0 || it.top <= band }
        val chapterIndex = candidates.indexOfFirst { CHAPTER_PATTERN.matches(it.text.trim()) }

        if (chapterIndex >= 0) {
            val chapter = CHAPTER_PATTERN.find(candidates[chapterIndex].text.trim())
                ?: return SourceRead.Empty
            return partial(
                context,
                page = page,
                mangaTitle = titleAround(candidates, chapterIndex),
                chapterNumber = chapter.groupValues[1],
                chapterName = chapter.groupValues[2].trim().trim('-', '–', '—', ':', '·')
            )
        }
        return readUnnumberedChapter(context, candidates, page)
    }

    /**
     * The current page and the chapter's length.
     *
     * Only the `current / total` form can give a page number — a bare number is
     * the seekbar's total-page label in the visible chrome and means nothing in
     * the hidden one, where no bare number appears at all.
     */
    private fun readPage(snapshot: TreeSnapshot): Pair<Int, Int> {
        var page = 0
        var total = 0
        for (node in snapshot.texts) {
            val pair = PAGE_PAIR.matchEntire(node.text.trim()) ?: continue
            val current = pair.groupValues[1].toIntOrNull() ?: continue
            val count = pair.groupValues[2].toIntOrNull() ?: continue
            // "8 / 16" is current / total; a mirrored "16 / 8" would be a
            // right-to-left fork, so take whichever side is smaller as the page.
            if (current < count) {
                page = current
                total = count
            } else {
                page = count
                total = current
            }
            break
        }
        if (total == 0) {
            // Visible chrome shows the total twice, once on each end of the
            // seekbar; there is no current page to read.
            total = snapshot.texts.firstNotNullOfOrNull { node ->
                node.text.trim().toIntOrNull()?.takeIf { PAGE_COUNT.matches(node.text.trim()) }
            } ?: 0
        }
        return page to total
    }

    /**
     * Fallback for an unnumbered chapter (a prologue, an extra), which these
     * readers label with its title instead of a number.
     *
     * The discriminator that makes this safe is the text *count*: a hidden top
     * bar leaves exactly the page counter behind, so once counters are filtered
     * out there is nothing left and requiring two non-counter texts cannot be
     * satisfied by a hidden bar.
     */
    private fun readUnnumberedChapter(
        context: SourceContext,
        candidates: List<TextNode>,
        page: Pair<Int, Int>
    ): SourceRead {
        if (candidates.size < 2) {
            return partial(context, page = page)
        }
        val titleIndex = candidates.indices.minByOrNull { candidates[it].top }
            ?: return SourceRead.Empty
        val titleNode = candidates[titleIndex]
        // Searched by index, not identity: the title is itself the topmost
        // candidate, so an identity-based "the node below the title" filter
        // finds the title and rejects the read.
        val nameIndex = (titleIndex + 1 until candidates.size)
            .firstOrNull { candidates[it].top <= titleNode.bottom + titleNode.height }
            ?: return SourceRead.Empty
        return partial(
            context,
            page = page,
            mangaTitle = titleNode.text,
            chapterName = candidates[nameIndex].text
        )
    }

    private fun partial(
        context: SourceContext,
        page: Pair<Int, Int>,
        mangaTitle: String = "",
        chapterNumber: String = "",
        chapterName: String = ""
    ): SourceRead {
        val info = MangaSourceInfo(
            integrationId = ID,
            appPackage = context.packageName,
            appLabel = context.appLabel,
            mangaTitle = mangaTitle,
            chapterNumber = chapterNumber,
            chapterName = chapterName,
            page = page.first,
            pageCount = page.second
        )
        return if (info.isEmpty) SourceRead.Empty else SourceRead.Partial(info)
    }

    /**
     * Taps the page itself, which is how these readers show and hide their
     * chrome.
     *
     * Only ever called for a window [matches] already accepted, and only ever
     * as a real gesture at the middle of that window — see
     * [SourceDetector.togglePoint] for why `ACTION_CLICK` is not enough.
     */
    override fun togglePoint(root: AccessibilityNodeInfo): Point? = root.toggleCenter()

    /**
     * The series title is the text immediately above the chapter line, unless
     * the fork stacks them the other way round.
     */
    private fun titleAround(candidates: List<TextNode>, chapterIndex: Int): String {
        val chapterTop = candidates[chapterIndex].top
        val chapterHeight = candidates[chapterIndex].height.coerceAtLeast(1)

        val above = candidates.withIndex()
            .filter { (i, node) -> i != chapterIndex && node.top < chapterTop }
            .minByOrNull { (_, node) -> node.top }
        if (above != null) return above.value.text

        val below = candidates.withIndex()
            .filter { (i, node) -> i != chapterIndex && node.top >= chapterTop }
            .filter { (_, node) -> node.top <= chapterTop + chapterHeight * 2 }
            .minByOrNull { (_, node) -> node.top }
        return below?.value?.text.orEmpty()
    }

    /** `"16"`, `"8 / 16"`, `"8/16"` — the bottom-bar page counters. */
    private fun isPageCounter(text: String): Boolean = PAGE_COUNTER.matches(text.trim())

    private fun isTachiyomiReaderActivity(activityClass: String?): Boolean {
        val name = activityClass?.substringBefore('$').orEmpty()
        if (!name.contains(READER_ACTIVITY_TAIL)) return false
        // Guard against an unrelated app whose activity happens to end the same
        // way: every fork keeps the eu.kanade.tachiyomi.ui.reader ancestry.
        return name.contains(READER_ACTIVITY_NAMESPACE)
    }

    companion object {
        const val ID = "tachiyomi_reader"

        /**
         * The reader's own paging widget. Matched as a fragment of the simple
         * class name so `androidx.viewpager.widget.DirectionalViewPager` and the
         * plain `ViewPager` a fork might revert to both hit.
         */
        const val PAGER_CLASS = "ViewPager"

        /**
         * How far down the window the reader's chrome may reach, as a fraction
         * of its height.
         *
         * Generous on purpose: on a 3040 px screen the title/chapter sit at
         * y 112–280, so anything below ~20% is page content. A fork with a
         * taller bar, or a tablet in landscape, still fits; and when the bar is
         * not there the read simply finds nothing and the reveal runs, which is
         * the safe direction to fail in.
         */
        const val TOP_BAND_FRACTION = 0.25f

        /** Stable layout id of the pager, matched as a `:id/…` tail. */
        const val READER_PAGER_ID = ":id/reader_pager"

        /** Fallback layout id, for forks that renamed the pager. */
        const val VIEWER_CONTAINER_ID = ":id/viewer_container"

        /**
         * Every fork keeps the upstream activity class name and only rebrands the
         * package in front of it.
         */
        const val READER_ACTIVITY_TAIL = ".ui.reader.ReaderActivity"

        /** And the upstream namespace behind it. */
        const val READER_ACTIVITY_NAMESPACE = "eu.kanade.tachiyomi"

        /**
         * `Ch.134`, `Ch134`, `Chapter 134`, `Chp.12.5`, `#134`, each optionally
         * followed by the chapter title after a dash or colon.
         */
        private val CHAPTER_PATTERN = Regex(
            """^\s*(?:Chp?\.?|Chapter|#)\s*(\d+(?:\.\d+)*)\s*(?:[-–—:·]\s*)?(.*?)\s*$""",
            RegexOption.IGNORE_CASE
        )

        private val PAGE_COUNTER = Regex("""\d+\s*(?:/\s*\d+)?""")

        /** `8 / 16` — the persistent counter, current page and chapter length. */
        private val PAGE_PAIR = Regex("""(\d+)\s*/\s*(\d+)""")

        /** `16` — a bare end-of-seekbar label, i.e. the chapter length only. */
        private val PAGE_COUNT = Regex("""\d+""")
    }
}