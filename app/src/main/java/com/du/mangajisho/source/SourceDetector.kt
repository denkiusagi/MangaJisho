package com.du.mangajisho.source

import android.accessibilityservice.AccessibilityService
import android.graphics.Point
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/**
 * Reads the "which manga / which chapter am I looking at" question out of the
 * app that is currently in the foreground, using the accessibility node tree
 * the [AccessibilityService] already has permission for.
 *
 * An integration is written against *structure*, never against a list of
 * package names. Forks of the same reader rebrand the package (Komikku,
 * Mihon, Tachiyomi, …) but keep the reader's layout ids and activity class, so
 * a detector that keys off those covers the whole family without a list that
 * goes stale on the next fork. See [TachiyomiReaderDetector].
 *
 * That applies to *recognition* ([matches]) only. Injecting a tap into another
 * app is a stronger claim, so it is gated separately — on an explicit list of
 * apps the user has named ([SupportedApps]) plus [canReveal]. Reading a tree is
 * free and side-effect-free; tapping is not.
 */
interface SourceDetector {

    /** Stable id, persisted in settings. Never change an existing one. */
    val id: String

    /** Name shown in Settings → Integrations. */
    val displayName: String

    /** One-line explanation shown under [displayName]. */
    val description: String

    /**
     * True when this window belongs to the app this integration reads.
     *
     * Runs on an already-scanned [snapshot] so matching and reading cost one
     * tree walk between them, not two.
     */
    fun matches(context: SourceContext, snapshot: TreeSnapshot): Boolean

    /**
     * Extracts the source from an already-matched window.
     *
     * The result is a [SourceRead.Partial] whenever the app is recognised, and
     * it is allowed to be only *partly* filled: a reader reveals the page
     * counter and the title bar at different moments, so one pass over one
     * state routinely yields only the page, or only the series and chapter.
     * [SourceManager] merges the halves and re-runs after a toggle while the
     * result is not [MangaSourceInfo.isComplete].
     */
    fun read(context: SourceContext, snapshot: TreeSnapshot): SourceRead

    /**
     * Whether injecting a tap into this window is safe *for this integration*.
     *
     * Reaching into another app's UI is a much stronger claim than reading its
     * tree, and the two deserve different standards. Recognition ([matches]) is
     * deliberately permissive and structural so a new fork is covered without a
     * release; a tap is gated separately, on evidence that this really is the
     * reader screen and not, say, a library or browse tab.
     *
     * [SourceManager] calls this once per reveal, with the reading it already
     * took from the tree ([current]). Implementations may additionally use the
     * cached activity class in [SourceContext], but must not require it: it is
     * absent whenever the service bound mid-session and no window-state event
     * has fired yet, and requiring it would leave those users permanently
     * unable to read the series and chapter.
     *
     * The default refuses unless the tree itself already showed a page or a
     * chapter, so an integration that forgets to override errs towards *not*
     * touching another app rather than towards tapping it.
     */
    fun canReveal(context: SourceContext, current: MangaSourceInfo): Boolean =
        current.pageCount > 0 || current.hasChapter

    /**
     * Where a tap would toggle whatever UI carries the data, in screen pixels,
     * or null when this integration has no way to ask for it.
     *
     * The point is dispatched as a real gesture by [SourceManager] rather than
     * through `AccessibilityNodeInfo.ACTION_CLICK`: readers handle the
     * tap-to-show/hide in a touch listener or gesture detector, not in an
     * `OnClickListener`, so a synthesised click is accepted by the node and then
     * silently dropped. Verified on Komikku 1.14.1 — `performAction(ACTION_CLICK)`
     * returns true against the page view and nothing happens.
     *
     * The caller owns the returned node and must recycle it.
     */
    fun togglePoint(root: AccessibilityNodeInfo): Point?
}

/**
 * The window a detection is running against.
 *
 * [activityClass] is best-effort: it comes from the last
 * `TYPE_WINDOW_STATE_CHANGED` event, which does not fire when an already-open
 * activity is simply resumed. It is only ever trusted when its package matches
 * [packageName], so a stale value from another app can never leak through.
 */
data class SourceContext(
    val packageName: String,
    val activityClass: String?,
    val appLabel: String
)

/** What a [SourceDetector.read] made of the window it was given. */
sealed interface SourceRead {

    /**
     * The app is recognised but the pass found nothing usable. Treated as an
     * empty [Partial] — it still means "toggle me and look again", never
     * "leave this app alone".
     */
    data object Empty : SourceRead

    /** Recognised; [info] may be partially filled. See [SourceDetector.read]. */
    data class Partial(val info: MangaSourceInfo) : SourceRead
}

/** The [MangaSourceInfo] a read yielded, or an empty one when it found nothing. */
val SourceRead.infoOrEmpty: MangaSourceInfo
    get() = (this as? SourceRead.Partial)?.info ?: MangaSourceInfo()

/**
 * A text-bearing node and where it sits vertically.
 *
 * Deliberately not an `android.graphics.Rect`: the detectors only ever reason
 * about vertical position, and keeping this free of framework types is what
 * lets the parsing rules be unit-tested on the JVM
 * ([TachiyomiReaderDetectorTest]) instead of only on a device.
 */
class TextNode(
    val text: String,
    val top: Int,
    val bottom: Int
) {
    val height: Int get() = bottom - top
}

/**
 * One bounded pass over a window's accessibility node tree.
 *
 * Deliberately cheap and deliberately lossy: the tree is walked once, depth and
 * node count are capped, and every child is recycled as it is consumed. A reader
 * screen is a few dozen nodes, so this is sub-millisecond — fast enough to run
 * on every Anki add without being noticeable.
 */
class TreeSnapshot internal constructor(
    /** Every visible node carrying text, in tree order. */
    val texts: List<TextNode>,
    /** Every non-blank `viewIdResourceName` seen, fully qualified (`pkg:id/foo`). */
    val viewIds: Set<String>,
    /** Simple class name of every visited node, e.g. `DirectionalViewPager`. */
    val classNames: Set<String>,
    /** Nodes visited before the budget ran out (capped at [MAX_NODES]). */
    val nodeCount: Int,
    /**
     * Height of the window in pixels, or 0 when the root reported no bounds.
     *
     * Detectors use it as the denominator for a positional band. Without it the
     * only alternative is absolute pixels, which would silently break on a
     * different screen — and the band is what keeps a detector from reading the
     * *page* as the reader's own chrome.
     */
    val windowHeight: Int,
    /** True when the walk hit its node or depth cap. */
    val truncated: Boolean,
    /** `class#id` per visited node, for the detection log only. */
    private val outline: List<String>
) {

    /**
     * True when any node's view id ends with [suffix].
     *
     * Matching on the `:id/name` tail rather than a fully-qualified id is what
     * would make a detector fork-proof — the prefix is the rebranded package,
     * the tail is the stable part of the layout — but `viewIdResourceName` is
     * only populated for services the framework trusts with it, and it comes
     * back null throughout on some builds. Prefer [hasClass]; treat this as a
     * bonus signal when it happens to be available.
     */
    fun hasViewId(suffix: String): Boolean = viewIds.any { it.endsWith(suffix) }

    /**
     * True when any visited node's simple class name contains [fragment].
     *
     * The primary structural signal, because it needs nothing from the
     * framework: a Tachiyomi-family reader is a horizontal `ViewPager` filling
     * the window, whatever the fork is called.
     */
    fun hasClass(fragment: String): Boolean = classNames.any { it.contains(fragment) }

    /** Compact one-line tree dump for `adb logcat`. */
    fun describeOutline(): String = outline.joinToString(" > ")

    companion object {
        /**
         * Node budget. A reader screen is well under 100; 400 leaves room for
         * a fork that wraps the pager more deeply without letting a pathological
         * tree (a long settings list, say) stall the lookup.
         */
        const val MAX_NODES = 400

        /** Depth cap; the reader hierarchy nests about 6 deep. */
        const val MAX_DEPTH = 24

        fun scan(
            root: AccessibilityNodeInfo,
            maxNodes: Int = MAX_NODES,
            maxDepth: Int = MAX_DEPTH
        ): TreeSnapshot {
val texts = ArrayList<TextNode>()
            val viewIds = HashSet<String>()
            val classNames = HashSet<String>()
            val outline = ArrayList<String>()
            val bounds = Rect()
            val rootBounds = Rect()
            val windowHeight =
                if (runCatching { root.getBoundsInScreen(rootBounds) }.isSuccess) {
                    rootBounds.height()
                } else {
                    0
                }
            var count = 0
            var truncated = false

            val stack = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
            stack.addLast(root to 0)
            while (stack.isNotEmpty()) {
                val (node, depth) = stack.removeLast()
                try {
                    if (count >= maxNodes) {
                        truncated = true
                        continue
                    }
                    count++
                    val cls = runCatching { node.className }.getOrNull()?.toString()
                        ?.substringAfterLast('.').orEmpty()
                    if (cls.isNotEmpty()) classNames.add(cls)
                    val id = runCatching { node.viewIdResourceName }.getOrNull()
                    if (!id.isNullOrEmpty()) viewIds.add(id)
                    if (outline.size < OUTLINE_LIMIT) {
                        outline.add(if (id.isNullOrEmpty()) cls else "$cls#$id")
                    }

                    val text = runCatching { node.text }.getOrNull()?.toString()?.trim().orEmpty()
                    if (text.isNotEmpty() &&
                        runCatching { node.isVisibleToUser }.getOrDefault(true) &&
                        runCatching { node.getBoundsInScreen(bounds) }.isSuccess
                    ) {
                        texts.add(TextNode(text, bounds.top, bounds.bottom))
                    }

                    if (depth >= maxDepth) {
                        truncated = true
                        continue
                    }
                    val children = runCatching { node.childCount }.getOrDefault(0)
                    for (i in 0 until children) {
                        val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                        stack.addLast(child to depth + 1)
                    }
                } finally {
                    // The root belongs to the caller; everything else is ours.
                    if (node !== root) runCatching { node.recycle() }
                }
            }
            return TreeSnapshot(texts, viewIds, classNames, count, windowHeight, truncated, outline)
        }

        /** Nodes listed by [describeOutline]; the log only needs the shape. */
        private const val OUTLINE_LIMIT = 20
    }
}

/**
 * Screen centre of the largest clickable node covering at least
 * [minAreaFraction] of the window, or of the window itself when nothing
 * qualifies.
 *
 * Preferring the clickable node keeps the tap on the reader's page rather than
 * on a piece of chrome that happens to sit in the middle; the window centre is
 * the fallback because "tap the middle to show the controls" is universal in
 * these readers and a clickable ancestor is not always reported.
 *
 * [AccessibilityNodeInfo.getChild] hands back a fresh object each call, so every
 * node is recycled as it is consumed — nothing is held past the walk.
 */
fun AccessibilityNodeInfo.toggleCenter(
    minAreaFraction: Float = DEFAULT_CLICK_AREA_FRACTION
): Point? {
    val rootBounds = Rect()
    if (runCatching { getBoundsInScreen(rootBounds) }.isFailure) return null
    if (rootBounds.width() <= 0 || rootBounds.height() <= 0) return null
    val rootArea = rootBounds.width().toDouble() * rootBounds.height().toDouble()
    val minArea = rootArea * minAreaFraction

    val bounds = Rect()
    var bestArea = 0.0
    var visited = 0

    val stack = ArrayDeque<AccessibilityNodeInfo>()
    stack.addLast(this)
    while (stack.isNotEmpty()) {
        val node = stack.removeLast()
        try {
            if (visited++ >= TreeSnapshot.MAX_NODES) continue
            val clickable = runCatching { node.isClickable }.getOrDefault(false)
            if (clickable && runCatching { node.getBoundsInScreen(bounds) }.isSuccess) {
                val area = bounds.width().toDouble() * bounds.height().toDouble()
                if (area >= minArea && area > bestArea) bestArea = area
            }
            val children = runCatching { node.childCount }.getOrDefault(0)
            for (i in 0 until children) {
                val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                stack.addLast(child)
            }
        } finally {
            if (node !== this) runCatching { node.recycle() }
        }
    }

    return Point(rootBounds.centerX(), rootBounds.centerY())
}

/**
 * Fraction of the window a node must cover to count as "the page itself".
 * The reader's page view fills the screen; the chrome's buttons do not.
 */
const val DEFAULT_CLICK_AREA_FRACTION = 0.6f

/**
 * The foreground app's node tree, skipping MangaJisho's own overlay windows,
 * paired with a short label naming where it came from.
 *
 * `rootInActiveWindow` is preferred, but it is transiently null on some builds
 * and is *always* one of our own windows whenever a focusable overlay (the
 * dictionary popup, the source prompt) is up, so the window list is walked as a
 * fallback.
 *
 * The fallback only considers `TYPE_APPLICATION` windows while any exist: a
 * status bar, navigation bar or IME window is not "the app in front", and
 * picking one silently returned SystemUI's clock instead of the reader. Window
 * `layer` then `id` break the remaining ties — a task keeps its background
 * activities' windows listed, and the most recently raised one is the answer.
 *
 * A null root means no window exposes a tree at all (e.g. a secure/DRM window,
 * or a reader with its "secure screen" option on).
 *
 * The caller owns the returned node and must recycle it.
 */
fun AccessibilityService.foreignRoot(): Pair<AccessibilityNodeInfo?, String> {
    fun isOwn(node: AccessibilityNodeInfo): Boolean =
        runCatching { node.packageName }.getOrNull()?.toString() == packageName

    runCatching { rootInActiveWindow }.getOrNull()?.let {
        if (!isOwn(it)) return it to "active-root"
        runCatching { it.recycle() }
    }

    val windows = runCatching { windows }.getOrNull().orEmpty()
        .sortedWith(
            compareByDescending<AccessibilityWindowInfo> { it.isActive }
                .thenByDescending { it.isFocused }
                .thenByDescending { it.layer }
                .thenByDescending { it.id }
        )
    val candidates = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        .ifEmpty { windows }
    for (window in candidates) {
        val root = runCatching { window.root }.getOrNull() ?: continue
        if (isOwn(root)) {
            runCatching { root.recycle() }
            continue
        }
        return root to "window-${window.id}"
    }
    return null to ""
}

/** [foreignRoot] without the diagnostic label, for callers that just need the tree. */
fun AccessibilityService.foreignRootOrNull(): AccessibilityNodeInfo? = foreignRoot().first

/**
 * The node tree of the newest window belonging to [packageName].
 *
 * Used by the Settings → Integrations probe, which runs while MangaJisho is in
 * front and therefore has to look past its own window to reach the reader
 * behind it. Null when that app exposes no window we can read.
 *
 * The caller owns the returned node and must recycle it.
 */
fun AccessibilityService.foreignRootOfPackage(packageName: String): AccessibilityNodeInfo? {
    if (packageName.isBlank() || packageName == this.packageName) return null
    val windows = runCatching { windows }.getOrNull().orEmpty()
        .sortedWith(
            compareByDescending<AccessibilityWindowInfo> { it.isActive }
                .thenByDescending { it.isFocused }
                .thenByDescending { it.layer }
                .thenByDescending { it.id }
        )
    for (window in windows) {
        val root = runCatching { window.root }.getOrNull() ?: continue
        val matches = runCatching { root.packageName }.getOrNull()?.toString() == packageName
        if (matches) return root
        runCatching { root.recycle() }
    }
    return null
}