package com.du.mangajisho.source

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.view.Display
import android.graphics.Path
import android.graphics.Point
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * Entry point for source detection: owns the registry of [SourceDetector]s,
 * their enabled state, and the reveal-then-restore dance an integration may
 * need when the app it reads keeps its metadata hidden.
 *
 * Nothing here caches a result on purpose. The chapter changes as you turn
 * pages, and a stale chapter in an Anki card is worse than a slightly slower
 * lookup: the fast path is a single tree walk, and even the slow path (one
 * reveal + one restore, two animation waits) is well under a second and only
 * paid when the reader has hidden its chrome.
 */
class SourceManager(
    private val context: Context,
    private val prefs: SharedPreferences
) {

/** Every integration, in the order they are tried. */
    val detectors: List<SourceDetector> = listOf(TachiyomiReaderDetector())

    /**
     * The supported-app list per integration id, resolved once. This is the
     * gate a foreground package has to clear before anything is read or tapped.
     */
    private val appLists: Map<String, SupportedApps> = detectors.associate { detector ->
        detector.id to SupportedApps(
            store = SharedPrefsStringSetStore(prefs),
            integrationId = detector.id,
            prebaked = AppCatalogue.prebakedFor(detector.id)
        )
    }

    private val _enabled = kotlinx.coroutines.flow.MutableStateFlow(loadEnabled())
    val enabled: kotlinx.coroutines.flow.StateFlow<Set<String>> = _enabled

    /** The supported-app list for [integrationId], for the settings UI. */
    fun appList(integrationId: String): SupportedApps? = appLists[integrationId]

    /**
     * Last activity seen per package, so a reader's activity class survives the
     * user switching to another app and back (resuming does not re-fire a
     * window-state event). See [LastActivity].
     */
    private val lastActivity = LastActivity()

    /** True when [id] is a known integration that the user has left on. */
    fun isEnabled(id: String): Boolean = id in _enabled.value

    fun setEnabled(id: String, on: Boolean) {
        val next = detectors.map { it.id }.filterTo(LinkedHashSet()) { it != id || on }
        prefs.edit().putStringSet(KEY_ENABLED, next).apply()
        _enabled.value = next
    }

    /**
     * Last activity seen in a `TYPE_WINDOW_STATE_CHANGED` event, with its package.
     *
     * `lastForeignWindow` deliberately skips MangaJisho's own events, so it keeps
     * pointing at the app the user was last in — which is the reader a
     * Settings → Integrations probe wants even though MangaJisho is the one in
     * front when the probe runs.
     */
@Volatile
    var lastForeignWindow: Pair<String, String>? = null
        private set

    /**
     * Records the foreground activity for [SourceContext.activityClass] and for
     * the tap gate.
     *
     * Called from the accessibility service for every window-state change, so it
     * is free — no tree is touched here. The package is kept alongside the
     * class so a stale value from a previously-foregrounded app can be ignored,
     * and the class is stored per package by [LastActivity] so switching apps
     * and coming back does not lose the reader's identity.
     */
    fun onWindowStateChanged(packageName: String?, className: String?) {
        val pkg = packageName?.toString().orEmpty()
        val cls = className?.toString().orEmpty()
        if (pkg.isEmpty() || cls.isEmpty()) return
        lastActivity.record(pkg, cls)
        if (pkg != context.packageName) lastForeignWindow = pkg to cls
    }

/**
 * Reads the series, chapter and page the foreground app is showing.
     *
     * The intended flow, in order, with the reader's chrome shown **at most
     * once**:
     *
     *  1. read what is on screen now — most of the time that is all it takes,
     *     because the page counter is always visible even while the bar is not;
     *  2. only if something is still missing, tap to show the bar, read it, and
     *  3. tap once more to put the bar back.
     *
     * A reader does not show all of it at once: while you read, the title bar
     * is hidden and only the persistent page counter is left; tapping the page
     * swaps them around. Hence a complete read may need both states, which is
     * what the merge is for.
     *
     * Before any of that, two cheap gates run in order, so a window that is not
     * a supported reader never costs a tree walk or a tap:
     *
     *  * **which app** — the foreground package must be on one integration's
     *    supported-app list. This is a package read off the root, before the
     *    tree is walked, so an unrelated app costs nothing. It is what stops a
     *    generic `ViewPager` (tabbed UIs are everywhere) from ever being read
     *    as a reader;
     *  * **is it a tap** — [SourceDetector.canReveal], checked only once we
     *    actually need to tap, so the common no-tap path pays for neither the
     *    gate nor the gesture.
     *
     * Each pass is one bounded tree walk and at most one injected gesture —
     * never a capture — and the reader is always left showing what it showed
     * before, including when the coroutine is cancelled mid-way.
     *
     * [preferPackage] overrides which window is read. The service passes nothing
     * (the reader is in front); Settings → Integrations passes the last app the
     * user was in, because MangaJisho itself is in front while probing.
     *
     * Returns null when no enabled integration recognises the window, or when
     * none of them could read anything from it.
     */
    suspend fun detect(
        service: AccessibilityService,
        preferPackage: String? = null
    ): MangaSourceInfo? {
        // Which app is in front, read off the root's package before anything
        // else. A window outside every supported-app list is rejected here,
        // before the tree is walked.
        val packageName = foregroundPackage(service, preferPackage) ?: run {
            log("no foreign window${preferPackage?.let { " for $it" } ?: ""}")
            return null
        }
        val detector = detectors.firstOrNull { isEnabled(it.id) && appLists[it.id]?.supports(packageName) == true }
        if (detector == null) {
            log("package=$packageName is not on any enabled integration's app list")
            return null
        }

        // Pass 0 also confirms we really are a reader window, on top of the
        // package check.
        val (context, firstSnapshot) = readWindow(service, preferPackage) ?: return null
        if (!detector.matches(context, firstSnapshot)) {
            log(
                "window=${context.appLabel} (${context.packageName}) " +
                    "activity=${context.activityClass} nodes=${firstSnapshot.nodeCount} " +
                    "matched=${detector.id} (structure did not match)"
            )
            return null
        }
        log(
            "window=${context.appLabel} (${context.packageName}) " +
                "activity=${context.activityClass} nodes=${firstSnapshot.nodeCount} " +
                "texts=${firstSnapshot.texts.map { "${it.text}@${it.top}" }} " +
                "matched=${detector.id}"
        )

        var merged = detector.read(context, firstSnapshot).infoOrEmpty
        // The state before we touched anything. Every restore aims at *this*,
        // not at the round's own baseline: an earlier round's restore may have
        // left the reader somewhere else, and aiming at the wrong target is how
        // a lookup ends up leaving the chrome open.
        val original = merged
        log("pass 0 -> ${merged.describe()} (chrome ${chromeVisibility(original)})")
        if (merged.isComplete) {
            log("read ${merged.summary}")
            return merged.takeIf { !it.isEmpty }
        }

        // Something is missing. Before reaching into another app's UI, check the
        // integration agrees it is safe to — otherwise return what we already
        // have (usually just the page) rather than tapping.
        if (!detector.canReveal(context, merged)) {
            log("not revealing: canReveal=false for ${context.packageName}")
            log("read ${merged.summary.ifBlank { "<nothing>" }}")
            return merged.takeIf { !it.isEmpty }
        }

// The app is ours but is hiding half of the answer. Tap, read, merge, and
        // always restore. Every pass re-targets the same package: revealing a
        // reader's chrome can change which window is "active".
        for (round in 1..MAX_ROUNDS) {
            var extra: MangaSourceInfo? = null
            try {
                extra = reveal(service, preferPackage, detector, chromeVisibility(merged))
                log("pass $round -> ${extra?.describe() ?: "<no change>"}")
            } finally {
                // Restore unconditionally: a cancellation between the reveal and
                // the read must not strand the reader with its chrome open.
                withContext(NonCancellable) {
                    restoreState(
                        service, preferPackage, detector, original,
                        chromeWasFlipped = extra != null
                    )
                }
            }
            merged = merged.mergedWith(extra ?: MangaSourceInfo())
            if (merged.isComplete || round == MAX_ROUNDS) break
        }

        log("read ${merged.summary.ifBlank { "<nothing>" }}")

        // One last read of the reader, after the last restore has settled. This
        // is the state the user is actually left in, and saying it out loud is
        // what makes "did the lookup leave the reader alone?" checkable in
        // logcat instead of guessable.
        delay(FINAL_VERIFY_SETTLE_MS)
        val final = readNow(service, preferPackage, detector)
        log("final reader state: ${final?.describe() ?: "<unreadable>"}")

        return merged.takeIf { !it.isEmpty }
    }

    /**
     * Taps until the reader's chrome flips away from [from], and returns the
     * settled reading.
     *
     * The tap is retried rather than simply waited out, because these readers
     * are asymmetric: a tap reliably *hides* a visible chrome, but reliably
     * showing a hidden one takes a second tap a good share of the time — the
     * gesture is accepted (`dispatchGesture` completes) and the reader simply
     * does nothing with it. Measured on the emulator against Komikku 1.14.1, a
     * tap that is going to work lands and settles in 400–600 ms, and one that
     * is not produces no change at all for the full 4 s.
     *
     * So each attempt gets a short window and a refused reader is asked again
     * straight away, instead of burning the whole budget on a tap that has
     * already been shown to be ignored. The total stays inside
     * [POST_TOGGLE_TIMEOUT_MS] either way.
     *
     * Re-tapping is safe: the worst case is a double toggle, which simply reads
     * as "no change", and the verified restore puts the reader back regardless.
     */
    private suspend fun reveal(
        service: AccessibilityService,
        preferPackage: String?,
        detector: SourceDetector,
        from: Boolean
    ): MangaSourceInfo? {
        val deadline = SystemClock.elapsedRealtime() + POST_TOGGLE_TIMEOUT_MS
        repeat(REVEAL_ATTEMPTS) { attempt ->
            val left = deadline - SystemClock.elapsedRealtime()
            if (left <= 0) return null
            if (!tapOnce(service, preferPackage, detector)) return null
            val settled = awaitState(
                service,
                preferPackage,
                detector,
                timeoutMs = minOf(REVEAL_ATTEMPT_MS, left)
            ) { chromeVisibility(it) != from }
            if (settled != null) return settled
            log("reveal tap ${attempt + 1} was ignored; asking again")
        }
        return null
    }

    /**
     * Puts the reader back the way it was found.
     *
     * Getting this wrong is visible to the user: leaving the chrome open covers
     * the page, and a tap mistaken for a double-tap zooms it. So this is not a
     * blind "tap once at the end".
     *
     * The reader's chrome is a two-state toggle, which makes the restore
     * deterministic instead of hopeful: each tap is *confirmed* by watching the
     * chrome visibility flip, and the loop stops as soon as the reader matches
     * the state pass 0 found. Tapping blindly and then comparing whole reads
     * could not tell a landed tap from a dropped one — both leave the tree
     * looking "unchanged" — and once fooled by that, the next tap toggles the
     * reader the wrong way and it is left open.
     *
     * The "is it already correct?" test requires the state to *repeat* before it
     * believes it. A single read taken while the chrome is still animating can
     * report "hidden" for a bar that is halfway through appearing, and acting on
     * that ends the restore with the bar left open — observed on the emulator
     * when the reveal tap had only just landed, so the very next read still saw
     * the pre-tap state. Stability is what turns "it looks right" into "it is
     * right", and the wait costs one poll interval in the common case.
     *
     * Bounded: at most [RESTORE_ATTEMPTS] taps, and every path terminates.
     */
    private suspend fun restoreState(
        service: AccessibilityService,
        preferPackage: String?,
        detector: SourceDetector,
        original: MangaSourceInfo,
        /**
         * True when [reveal] just flipped the chrome, which means the reader is
         * certainly not in [original]'s state and the "is it already correct?"
         * wait below can be skipped.
         *
         * Without this the common path pays a full [RESTORE_CHECK_MS] proving a
         * thing it already knows, before the tap that undoes the reveal. Only
         * the unknown case (a reveal that returned nothing) needs the stable
         * read, which is exactly the case the race was found in.
         */
        chromeWasFlipped: Boolean
    ) {
        val want = chromeVisibility(original)
        repeat(RESTORE_ATTEMPTS) { attempt ->
            // Only the *first* pass may skip the check: `chromeWasFlipped`
            // described the state on entry, and after a tap of our own it is no
            // longer true. Reusing it on the next pass made the restore tap
            // twice — once to hide the chrome, once to show it again.
            if (!chromeWasFlipped || attempt > 0) {
                val settled = awaitState(
                    service,
                    preferPackage,
                    detector,
                    requireStable = true,
                    timeoutMs = RESTORE_CHECK_MS
                ) { chromeVisibility(it) == want }
                if (settled != null) {
                    log("restored (attempt ${attempt + 1})")
                    return
                }
            }
            val now = readNow(service, preferPackage, detector) ?: return
            val from = chromeVisibility(now)
            if (!tapOnce(service, preferPackage, detector)) return
            // No stability needed here: any sign the chrome started moving is
            // enough. The bar is already on its way off the screen, and waiting
            // for it to come to rest is time the user spends looking at it.
            val moved = awaitState(service, preferPackage, detector, requireStable = false) {
                chromeVisibility(it) != from
            }
            if (moved == null) log("restore tap ${attempt + 1} did not flip the chrome")
        }
        log("could not restore the reader's original state")
    }

    /**
     * Whether the reader is currently showing its chrome.
     *
     * Read off the data rather than off a node: the title/chapter live in the
     * chrome and the page counter is the only thing left when it is hidden, so
     * "has a title or a chapter" is a direct, fork-independent signal for it.
     */
    private fun chromeVisibility(info: MangaSourceInfo): Boolean =
        info.mangaTitle.isNotBlank() || info.hasChapter

/**
 * Polls the target window until [isDone] accepts a reading **and that reading
     * repeats**, and returns it.
     *
     * Returns **null** when the deadline passes without a match — and that null
     * is the whole point of the distinction. An earlier version returned the
     * last reading seen either way, which made every timeout look like success:
     * a restore whose tap never landed timed out, reported the *unchanged*
     * pre-tap state, matched "are we back to normal?", and declared victory
     * while the reader was sitting there with its chrome open.
     *
     * The stability requirement is not optional. The chrome slides in, so a
     * single poll mid-animation can catch the bar with the chapter line already
     * laid out and the title not yet: returning that as "changed" yields
     * `Ch.134` with no series name, which is worse than reading nothing because
     * it looks like an answer. Two consecutive identical readings means the
     * animation is done.
     *
     * Polling rather than a fixed delay because a reader's response to a tap has
     * several unpredictable parts — the `onSingleTapConfirmed` double-tap wait,
     * the chrome animation, and the framework's own lag before it publishes an
     * invalidated node tree — and it passes through real intermediate states
     * (the page counter reads as `0 / 0` mid-fade) that are neither the old
     * state nor the new one. A single read at a guessed delay kept landing on
     * one of those.
     */
    private suspend fun awaitState(
        service: AccessibilityService,
        preferPackage: String?,
        detector: SourceDetector,
        requireStable: Boolean = true,
        timeoutMs: Long = POST_TOGGLE_TIMEOUT_MS,
        isDone: (MangaSourceInfo) -> Boolean
    ): MangaSourceInfo? {
        val started = SystemClock.elapsedRealtime()
        val deadline = started + timeoutMs
        var previous: MangaSourceInfo? = null
        while (SystemClock.elapsedRealtime() < deadline) {
            delay(POST_TOGGLE_POLL_MS)
            val read = readNow(service, preferPackage, detector) ?: continue
            // Stability is what makes a *read* safe: the chrome slides in, so a
            // single poll can catch the bar with the chapter line laid out and
            // the title not yet, and returning that yields `Ch.134` with no
            // series name. It is not needed to confirm a *flip* — knowing the
            // chrome started moving is enough to tap again or stop — so the
            // restore skips it and hides the bar sooner.
            if (isDone(read) && (!requireStable || read == previous)) {
                log("settled after ${SystemClock.elapsedRealtime() - started}ms: ${read.describe()}")
                return read
            }
            previous = read
        }
        log("no ${if (requireStable) "stable " else ""}state within ${timeoutMs}ms; last was ${previous?.describe() ?: "<unreadable>"}")
        return null
    }

    /** A single read of the target window, no polling. */
    private suspend fun readNow(
        service: AccessibilityService,
        preferPackage: String?,
        detector: SourceDetector
    ): MangaSourceInfo? =
        readWindow(service, preferPackage)?.let { (context, snapshot) ->
            detector.read(context, snapshot).infoOrEmpty
        }

/**
 * Reads the target window repeatedly until it reports something other than
     * [baseline], or [POST_TOGGLE_TIMEOUT_MS] runs out.
     *
     * Polling rather than a fixed delay: the reader's response to the tap has
     * two unpredictable parts — the `onSingleTapConfirmed` double-tap wait and
     * the chrome animation — plus the framework's own delay before it publishes
     * an invalidated node tree. A single read at a guessed delay was reading the
     * pre-tap state; this returns as soon as the new state is actually visible.
     *
     * "Different" is exact equality against [baseline]. Comparing merged results
     * would be wrong in both directions: the merge keeps every field the
     * baseline already had, so a reveal that swaps `page 8/16` for
     * `Kagura Bachi / Ch.134 / page 0 of 16` can never look like a change.
     */
    private suspend fun readAfterToggle(
        service: AccessibilityService,
        preferPackage: String?,
        detector: SourceDetector,
        baseline: MangaSourceInfo
    ): MangaSourceInfo? {
        val deadline = SystemClock.elapsedRealtime() + POST_TOGGLE_TIMEOUT_MS
        var last: MangaSourceInfo? = null
        while (SystemClock.elapsedRealtime() < deadline) {
            delay(POST_TOGGLE_POLL_MS)
            val read = readNow(service, preferPackage, detector) ?: continue
            last = read
            if (read != baseline) {
                log("settled after ${POST_TOGGLE_TIMEOUT_MS - (deadline - SystemClock.elapsedRealtime())}ms")
                return read
            }
        }
        log("no change within ${POST_TOGGLE_TIMEOUT_MS}ms")
        return last
    }

/**
     * One toggle on the target window, recycling the root it borrows.
     *
     * Never throws: a refused gesture is a normal outcome (the window vanished,
     * or the service is not allowed to inject one), not an error.
     */
    private suspend fun tapOnce(
        service: AccessibilityService,
        preferPackage: String?,
        detector: SourceDetector
    ): Boolean {
        val root = rootOf(service, preferPackage) ?: return false
        val point = try {
            detector.togglePoint(root)
        } finally {
            runCatching { root.recycle() }
        } ?: return false

        awaitTapGap()
        val tappedAt = SystemClock.elapsedRealtime()
        val result = dispatchTap(service, point)
        lastTapAtMs = tappedAt
        log("tap at $point -> ${if (result) "sent" else "refused"}")
        return result
    }

    /**
     * Waits until enough time has passed since the previous injected tap.
     *
     * This is not cosmetic: two taps on the same view inside the double-tap
     * window are a **double-tap**, and these readers bind that to zoom. Reveal
     * then restore can be as little as a few hundred milliseconds apart — the
     * restore fires as soon as the reveal has settled — which is well inside
     * the window, so without this gap the lookup leaves the page zoomed in.
     *
     * [ViewConfiguration.getDoubleTapTimeout] is 300 ms; 450 ms leaves margin
     * for a reader using a longer one.
     */
    private suspend fun awaitTapGap() {
        if (lastTapAtMs == 0L) {
            // Nothing injected yet. The input system drops a gesture that
            // arrives in the immediate aftermath of a real touch — exactly the
            // case when detection was started by tapping MangaJisho's own side
            // tab — so the first one waits too.
            delay(FIRST_TAP_HEAD_START_MS)
            return
        }
        val wait = MIN_TAP_GAP_MS - (SystemClock.elapsedRealtime() - lastTapAtMs)
        if (wait > 0) delay(wait)
    }

/**
     * Injects a single tap at [point] through
     * [AccessibilityService.dispatchGesture].
     *
     * A gesture rather than `ACTION_CLICK` because these readers implement
     * tap-to-toggle in a touch listener / gesture detector: the node accepts
     * the synthesised click and then does nothing with it (verified on Komikku
     * 1.14.1). `dispatchGesture` is the accessibility API for exactly this, and
     * requires `canPerformGestures` in the service config — without it the call
     * returns true and the callback never arrives.
     *
     * The timeout is what makes that last case survivable: a lost callback would
     * otherwise hang the lookup forever, which is why this is bounded even
     * though the normal path answers in milliseconds.
     */
    private suspend fun dispatchTap(
        service: AccessibilityService,
        point: Point
    ): Boolean {
        val answered = withTimeoutOrNull(GESTURE_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                val path = Path().apply {
                    moveTo(point.x.toFloat(), point.y.toFloat())
                    lineTo(point.x.toFloat(), point.y.toFloat())
                }
                // A tap is a zero-length stroke: down and up at the same point.
                // The convenience `SimpleTouchGestureDescription` is a hidden
                // API and is not in the compile SDK, so the stroke is built
                // directly.
                val gesture = GestureDescription.Builder()
                    .setDisplayId(Display.DEFAULT_DISPLAY)
                    .addStroke(GestureDescription.StrokeDescription(path, 0, TAP_MS))
                    .build()
                val settled = AtomicBoolean(false)
                fun answer(result: Boolean) {
                    if (settled.compareAndSet(false, true)) cont.resume(result)
                }
                val accepted = runCatching {
                    service.dispatchGesture(
                        gesture,
                        object : AccessibilityService.GestureResultCallback() {
                            override fun onCompleted(description: GestureDescription?) =
                                answer(true)

                            override fun onCancelled(description: GestureDescription?) =
                                answer(false)
                        },
                        Handler(Looper.getMainLooper())
                    )
                }.getOrDefault(false)
                // Declined outright: no callback is coming.
                if (!accepted) answer(false)
            }
        }
        return answered ?: false
    }

/** The window to read, honouring [preferPackage]. Caller must recycle it. */
    private fun rootOf(
        service: AccessibilityService,
        preferPackage: String?
    ): AccessibilityNodeInfo? =
        preferPackage?.let { service.foreignRootOfPackage(it) }
            ?: service.foreignRootOrNull()

    /**
     * The package of the window we would read, or null when there is no usable
     * foreign window.
     *
     * Read straight off the root and the root is recycled immediately, so this
     * is the cheapest possible gate — a window belonging to an app we do not
     * support never costs a tree walk.
     */
    private fun foregroundPackage(
        service: AccessibilityService,
        preferPackage: String?
    ): String? {
        val root = rootOf(service, preferPackage) ?: return null
        return try {
            runCatching { root.packageName?.toString() }.getOrNull()?.takeIf { it.isNotEmpty() }
        } finally {
            runCatching { root.recycle() }
        }
    }

    /**
     * Snapshot of the window to read, honouring [preferPackage].
     *
     * The [SourceContext] is built from the root's own package rather than from
     * the requested one, so a failed targeted lookup can never be reported as
     * having read some other app.
     */
    private fun readWindow(
        service: AccessibilityService,
        preferPackage: String?
    ): Pair<SourceContext, TreeSnapshot>? {
        val root = rootOf(service, preferPackage) ?: return null
        return try {
            contextFor(service, root.packageName?.toString().orEmpty()) to TreeSnapshot.scan(root)
        } finally {
            runCatching { root.recycle() }
        }
    }

    private fun contextFor(service: AccessibilityService, packageName: String): SourceContext =
        SourceContext(
            packageName = packageName,
            // Keyed by this window's own package, so switching to another app
            // and back cannot make us read the wrong reader's activity. Absent
            // when no event has ever fired for this package; the tap gate does
            // not require it.
            activityClass = lastActivity.classFor(packageName),
            appLabel = AppCatalogue.labelFor(packageName).takeIf { it != packageName }
                ?: appLabel(packageName)
        )

    private fun appLabel(packageName: String): String {
        if (packageName.isEmpty()) return ""
        return labels.getOrPut(packageName) {
            runCatching {
                val pm = context.packageManager
                pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
            }.getOrDefault(packageName)
        }
    }

    /**
     * Missing until the user disables an integration, which is also how a new
     * integration added in a later release turns itself on without a migration.
     */
    private fun loadEnabled(): Set<String> =
        prefs.getStringSet(KEY_ENABLED, null)?.toSet() ?: detectors.map { it.id }.toSet()

    /**
     * Every line carries the elapsed time since the first pass: this feature is
     * bounded by other apps' animations, so the timings are what make a
     * misbehaving lookup diagnosable rather than mysterious.
     */
    private val startedAtMs = SystemClock.elapsedRealtime()

private fun log(message: String) {
        Log.d(TAG, "[+" + (SystemClock.elapsedRealtime() - startedAtMs) + "ms] " + message)
    }

    private val labels = ConcurrentHashMap<String, String>()

    /**
     * When the last gesture this manager injected, so the next one can be spaced
     * far enough apart not to read as a double-tap. Instance state rather than
     * local to a detection: the taps of one detection must be spaced from the
     * taps of the next.
     */
    @Volatile
    private var lastTapAtMs = 0L

    companion object {
        const val PREFS_NAME = "mangajisho_prefs"
        const val KEY_ENABLED = "integrations_enabled"

/**
 * How long to keep checking for a new state after a tap before giving up on it.
         *
         * Polling, not a fixed delay: check every [POST_TOGGLE_POLL_MS] and stop
         * as soon as the new state appears, so the common case costs only as
         * long as the reader actually takes. The ceiling is just the "nothing
         * happened, move on" line.
         *
         * Deliberately generous (4 s) because giving up early is not a cheap
         * mistake: it costs a whole extra reveal/restore round, and the reader's
         * chrome visibly flickers a second time. Waiting costs nothing in the
         * common case, since the poll returns the moment the state appears —
         * measured settle times on the emulator are 440–670 ms — and detection
         * runs concurrently with OCR rather than in front of it.
         *
         * Comfortably above the reader's own latency: these readers toggle their
         * chrome from a `GestureDetector`'s `onSingleTapConfirmed`, which waits
         * out the double-tap window (~300 ms after the tap ends), and the
         * fade/slide runs for a further 150–250 ms.
         */
        const val POST_TOGGLE_TIMEOUT_MS = 4_000L

        /** Gap between those polls. */
        private const val POST_TOGGLE_POLL_MS = 50L

        /**
         * How long one reveal tap is given before the reader is asked again.
         *
         * Comfortably above a tap that is going to work (observed 400-600 ms)
         * and well below the point where a second tap could catch the first one
         * still animating.
         */
        private const val REVEAL_ATTEMPT_MS = 1_200L

        /**
         * Taps allowed per reveal before settling for a partial answer. Bounded
         * so this can never spin; each one is at least [REVEAL_ATTEMPT_MS] and
         * [MIN_TAP_GAP_MS] apart from the last.
         */
        private const val REVEAL_ATTEMPTS = 3

        /** Settle time after the restore tap, before moving on. */
        private const val RESTORE_SETTLE_MS = 250L

        /**
         * How long to watch for the reader to *already* be in the state we want
         * before tapping again.
         *
         * Short, because the common case is that it already is and this is just
         * the two identical polls that prove it. Generous enough to outlast the
         * chrome animation, which is what made a single read unsafe.
         */
        private const val RESTORE_CHECK_MS = 1_200L

        /**
         * How many taps the restore is allowed. Two covers the normal case
         * (first tap lands) plus one dropped gesture; a third would start
         * fighting a reader that simply refuses to go back.
         */
        private const val RESTORE_ATTEMPTS = 2

        /**
         * Pause before the closing state read, so a chrome animation started by
         * the last restore has finished being reported.
         */
        private const val FINAL_VERIFY_SETTLE_MS = 400L

        /**
         * Duration of the synthesised tap. Long enough for the framework to
         * treat it as a tap rather than a stray touch, short enough not to be
         * read as a long press.
         */
        private const val TAP_MS = 100L

        /**
         * Upper bound on one injected tap. A completed gesture answers in a few
         * milliseconds; anything past this means the callback was lost (a missing
         * canPerformGestures, or the gesture being refused), and waiting longer
         * would only hang the lookup.
         */
        private const val GESTURE_TIMEOUT_MS = 1_500L

        /**
         * Minimum spacing between two injected taps on the same reader, so the
         * reveal/restore pair is never mistaken for a double-tap (which these
         * readers bind to zoom). ViewConfiguration.getDoubleTapTimeout is
         * 300 ms; 450 ms leaves margin for a reader using a longer one.
         */
        private const val MIN_TAP_GAP_MS = 450L

/**
 * Delay before the first injected tap.
         *
         * Detection is always started by a real touch on MangaJisho's own UI —
         * the side tab, or the Anki button in the dictionary popup — and a
         * gesture injected in the immediate aftermath of one is **silently
         * dropped by the input system**: `dispatchGesture` reports it as
         * completed, and the reader simply never sees it. Measured on the
         * emulator against Komikku 1.14.1, a 250 ms wait still lost the tap and
         * cost a whole extra reveal/restore cycle (the chrome flickered twice);
         * 700 ms lands it first time.
         *
         * Not on the critical path: detection runs concurrently with OCR, so
         * this is time the reader spends waiting anyway.
         */
        private const val FIRST_TAP_HEAD_START_MS = 700L

        /**
         * How many times detection may toggle the app's UI before settling for
         * a partial answer.
         *
         * Two is exactly enough for the readers we support: the page counter and
         * the title bar are shown in mutually exclusive states, so pass 0 gets
         * one and the single toggled pass gets the other. A higher cap would
         * only ever fire on an app that cannot answer, at the cost of clicks in
         * someone else's UI.
         */
        const val MAX_ROUNDS = 2

        private const val TAG = "MangaSource"
    }
}