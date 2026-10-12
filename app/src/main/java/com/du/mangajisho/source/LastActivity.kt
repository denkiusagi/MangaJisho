package com.du.mangajisho.source

import java.util.concurrent.ConcurrentHashMap

/**
 * Remembers the last-seen activity class per package, fed by
 * `TYPE_WINDOW_STATE_CHANGED` events the accessibility service already receives
 * for free.
 *
 * ## Why this is a map and not a single value
 *
 * An earlier version kept one `(package, class)` pair for the whole service.
 * That reads a chapter in Komikku, opens Chrome, then comes back to Komikku:
 * resuming an already-open activity does **not** re-fire
 * `TYPE_WINDOW_STATE_CHANGED`, so the single pair still described Chrome, and
 * the package-mismatch guard threw the (now stale) activity class away — the
 * right answer was on screen the whole time, just cached one app behind.
 *
 * Keying by package fixes that: switching apps never invalidates what we know
 * about a package we are not currently looking at, and the newest event for the
 * package in question always wins.
 *
 * ## What it is *not* authoritative for
 *
 * This is a cache of what the framework last told us, not a live query. It can
 * be absent (no event since the service bound — e.g. the reader was already
 * open) and it is bounded (the oldest entries are dropped). Both are fine,
 * because no consumer treats it as the only signal: see
 * `SourceDetector.canReveal`, which also accepts a corroborating read off the
 * tree. The map is a fast *name* signal; the tree is the slow *content* one.
 *
 * Kept separate from [SourceManager] (and pure of Android types) so its
 * behaviour under switches and eviction is unit-testable on the JVM.
 */
class LastActivity(private val capacity: Int = DEFAULT_CAPACITY) {

    private val byPackage = ConcurrentHashMap<String, String>()

    /**
     * Records the activity class now in front for [packageName]. Blank input is
     * ignored; there is nothing to learn from an event without both halves.
     */
    fun record(packageName: String, className: String) {
        if (packageName.isEmpty() || className.isEmpty()) return
        evictIfFull()
        byPackage[packageName] = className
    }

    /**
     * The activity class last seen for [packageName], or null when we have never
     * seen one (the service bound mid-session) or it has been evicted.
     */
    fun classFor(packageName: String): String? =
        if (packageName.isEmpty()) null else byPackage[packageName]

    /** Forgets everything. Used by tests and by the Settings preview reset. */
    fun clear() = byPackage.clear()

    /**
     * Keeps the map from growing without bound as the user moves between many
     * apps over a long session.
     *
     * `ConcurrentHashMap` has no LRU, so this drops an arbitrary entry once the
     * map is at capacity. That is fine: the entries are a cache keyed to a
     * handful of reader apps, and anything evicted is simply re-learned the next
     * time that app comes to the front.
     */
    private fun evictIfFull() {
        if (byPackage.size < capacity) return
        val oldest = byPackage.keys.firstOrNull() ?: return
        byPackage.remove(oldest)
    }

    private companion object {
        /**
         * Far more than the handful of apps a reader session moves between, so
         * eviction is a safety net rather than something that happens in
         * practice.
         */
        const val DEFAULT_CAPACITY = 64
    }
}