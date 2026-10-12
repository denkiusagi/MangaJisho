package com.du.mangajisho.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Unit tests for the per-package activity cache.
 *
 * The behaviour that matters is what happens across an app switch, because that
 * is the case a single `(package, class)` pair got wrong: the framework does not
 * re-send `TYPE_WINDOW_STATE_CHANGED` when an already-open activity is simply
 * resumed, so a reader that was in front, then hidden behind another app, then
 * brought back would otherwise have its own identity attributed to the app that
 * briefly covered it.
 */
class LastActivityTest {

    @Test
    fun remembersTheActivityForAPackage() {
        val last = LastActivity()
        last.record("app.komikku", "eu.kanade.tachiyomi.ui.reader.ReaderActivity")
        assertEquals(
            "eu.kanade.tachiyomi.ui.reader.ReaderActivity",
            last.classFor("app.komikku")
        )
    }

    @Test
    fun survivesAnAppSwitchAndComesBack() {
        // The regression: read in Komikku, switch to Chrome, come back. A single
        // cached value would now say Chrome and the reader would be unrecognised.
        val last = LastActivity()
        last.record("app.komikku", "eu.kanade.tachiyomi.ui.reader.ReaderActivity")
        last.record("com.android.chrome", "com.google.android.apps.chrome.Main")
        assertEquals(
            "eu.kanade.tachiyomi.ui.reader.ReaderActivity",
            last.classFor("app.komikku")
        )
        assertEquals(
            "com.google.android.apps.chrome.Main",
            last.classFor("com.android.chrome")
        )
    }

    @Test
    fun aLaterActivityForTheSamePackageWins() {
        val last = LastActivity()
        last.record("app.komikku", "eu.kanade.tachiyomi.ui.reader.ReaderActivity")
        last.record("app.komikku", "eu.kanade.tachiyomi.ui.browse.BrowseActivity")
        assertEquals(
            "eu.kanade.tachiyomi.ui.browse.BrowseActivity",
            last.classFor("app.komikku")
        )
    }

    @Test
    fun isNullForAPackageItHasNeverSeen() {
        // Cold start: the service bound with the reader already open, so no event
        // has fired for it. Consumers must tolerate this.
        val last = LastActivity()
        assertNull(last.classFor("app.komikku"))
    }

    @Test
    fun ignoresBlankInput() {
        val last = LastActivity()
        last.record("", "some.Activity")
        last.record("app.komikku", "")
        assertNull(last.classFor("app.komikku"))
        assertNull(last.classFor(""))
    }

    @Test
    fun staysBoundedAsManyAppsAreVisited() {
        // A long session can move between a lot of apps; the map is a cache, not
        // a log, so it must not grow without limit.
        val last = LastActivity(capacity = 4)
        repeat(50) { i -> last.record("pkg$i", "act$i") }
        // Still answers for whatever it kept, and never threw.
        val known = (0 until 50).mapNotNull { last.classFor("pkg$it") }
        assertEquals(known.size, known.distinct().size)
        assertEquals(4, known.size)
    }

    @Test
    fun clearDropsEverything() {
        val last = LastActivity()
        last.record("app.komikku", "act")
        last.clear()
        assertNull(last.classFor("app.komikku"))
    }
}