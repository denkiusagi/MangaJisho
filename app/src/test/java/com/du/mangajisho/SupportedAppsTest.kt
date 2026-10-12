package com.du.mangajisho.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for how one integration's supported-app list is resolved.
 *
 * This list is the gate that decides which apps detection may read from and,
 * crucially, inject taps into — so the resolution has to be right in the cases
 * that would otherwise put a tap somewhere unexpected: a shipped app the user
 * turned off, and an app that left the catalogue between releases.
 */
class SupportedAppsTest {

    private val store = MemoryStore()
    private val prebaked = listOf(
        SupportedApp("eu.kanade.tachiyomi", "Tachiyomi / Mihon", prebaked = true, enabled = true),
        SupportedApp("app.komikku", "Komikku", prebaked = true, enabled = true)
    )

    private fun list(prebaked: List<SupportedApp> = this.prebaked) =
        SupportedApps(store, TachiyomiReaderDetector.ID, prebaked)

    // ---- Defaults --------------------------------------------------------

    @Test
    fun shipsWithEveryKnownAppEnabled() {
        // Out of the box the integration has to work, or the feature looks
        // broken before the user has touched anything.
        assertEquals(setOf("eu.kanade.tachiyomi", "app.komikku"), list().enabledPackages())
    }

    @Test
    fun anUnlistedAppIsNotSupported() {
        assertFalse(list().supports("com.android.chrome"))
        assertTrue(list().supports("app.komikku"))
    }

    // ---- User edits ------------------------------------------------------

    @Test
    fun turningAShippedAppOffRemovesItFromTheGate() {
        val apps = list()
        apps.setEnabled("app.komikku", false)
        assertFalse(apps.supports("app.komikku"))
        assertEquals(setOf("eu.kanade.tachiyomi"), apps.enabledPackages())
    }

    @Test
    fun aRemovedShippedAppStaysRemovedAcrossRelaunches() {
        // The bug this pins: with the choice stored only in the UI, the app
        // would silently come back on the next launch and start receiving taps.
        list().setEnabled("app.komikku", false)
        val relaunched = list()
        assertFalse(relaunched.supports("app.komikku"))
    }

    @Test
    fun turningItBackOnWorks() {
        val apps = list()
        apps.setEnabled("app.komikku", false)
        apps.setEnabled("app.komikku", true)
        assertTrue(list().supports("app.komikku"))
    }

    @Test
    fun turningEverythingOffIsAllowed() {
        // Detection then simply finds nothing, which is the user's choice to
        // make; it must not be impossible.
        val apps = list()
        apps.setEnabled("app.komikku", false)
        apps.setEnabled("eu.kanade.tachiyomi", false)
        assertEquals(emptySet<String>(), apps.enabledPackages())
    }

    @Test
    fun refusesToAddAnAppItDoesNotOffer() {
        // The list is surfaced to the user in Settings, so there is nothing
        // legitimate to add from outside — and silently accepting one would let
        // any caller open the gate on an arbitrary app.
        val apps = list()
        apps.setEnabled("com.evil.app", true)
        assertFalse(apps.supports("com.evil.app"))
    }

    // ---- Manual entry (a fork this build does not ship) ------------------

    @Test
    fun addingAPackageByHandMakesItSupported() {
        val apps = list()
        assertTrue(apps.add("org.mangareader"))
        assertTrue(apps.supports("org.mangareader"))
        assertEquals("org.mangareader", AppCatalogue.labelFor("org.mangareader"))
    }

    @Test
    fun anAddedAppSurvivesRelaunch() {
        list().add("org.mangareader")
        assertTrue(list().supports("org.mangareader"))
    }

    @Test
    fun anAddedAppIsListedAsNotPrebaked() {
        // The dialog renders its delete affordance off this, so it has to be
        // right for a typed entry and false for a shipped one.
        val apps = list()
        apps.add("org.mangareader")
        val added = apps.entries.value.single { it.packageName == "org.mangareader" }
        val shipped = apps.entries.value.first { it.packageName == "app.komikku" }
        assertFalse(added.prebaked)
        assertTrue(shipped.prebaked)
    }

    @Test
    fun removingAnAddedAppForgetsIt() {
        val apps = list()
        apps.add("org.mangareader")
        apps.remove("org.mangareader")
        assertFalse(apps.supports("org.mangareader"))
        assertTrue(apps.entries.value.none { it.packageName == "org.mangareader" })
        assertFalse(list().supports("org.mangareader"))
    }

    @Test
    fun addingTrimsWhitespaceFromAPastedValue() {
        assertTrue(list().add("  org.mangareader  "))
        assertTrue(list().supports("org.mangareader"))
    }

    @Test
    fun normalisesFullWidthInput() {
        // A Japanese IME is the default keyboard for this app's users and
        // readily commits full-width characters next to ASCII. Without folding,
        // typing the correct package next to that keyboard silently adds an
        // entry that can never match anything.
        val apps = list()
        assertTrue(apps.add("app．komikku"))
        assertTrue(apps.supports("app.komikku"))
        assertEquals("app.komikku", apps.entries.value.last().packageName)
    }

    @Test
    fun normalisesCaseAndStrayWhitespace() {
        assertTrue(list().add("  App.Komikku\t"))
        assertTrue(list().supports("app.komikku"))
    }

    @Test
    fun normalisationIsIdempotent() {
        assertEquals("app.komikku", normalizePackageName(normalizePackageName("Ａｐｐ．Ｋｏｍｉｋｋｕ ")))
        assertEquals("", normalizePackageName("   "))
    }

    @Test
    fun aRejectedNameReportsFailureRatherThanAdding() {
        // The bug this pins: `add` used to return Unit-ish silence, so a
        // rejected name produced no row, no error, and no way to tell the tap
        // had done anything at all.
        val apps = list()
        assertFalse(apps.add("Komikku"))
        assertTrue(apps.entries.value.none { !it.prebaked })
        assertFalse(apps.supports("Komikku"))
    }

    @Test
    fun rejectsThingsThatAreNotPackageNames() {
        // What a user actually types by mistake. This runs without
        // package-visibility access, so it cannot check the app is installed -
        // it only rejects the obviously-wrong shapes and lets the user try.
        val apps = list()
        for (bad in listOf("", "   ", "word", "app", "com..reader", ".com.reader", "com.reader.", "app.komikku/x", "app komikku")) {
            assertFalse("should reject '$bad'", apps.add(bad))
        }
        assertTrue(apps.entries.value.none { !it.prebaked })
    }

    @Test
    fun acceptsRealLookingPackageNames() {
        assertTrue(isPackageName("app.komikku"))
        assertTrue(isPackageName("eu.kanade.tachiyomi"))
        assertTrue(isPackageName("com.example.some_fork_2"))
    }

    // ---- Catalogue changes between releases ------------------------------

    @Test
    fun aNewShippedAppAppearsEvenAfterTheUserEditedTheList() {
        // A stored *set* would already exist and never be re-seeded. Storing the
        // user's edits instead means a release that adds a fork shows up.
        list().setEnabled("app.komikku", false)
        val grown = list(
            prebaked = prebaked + SupportedApp("org.mangareader", "MangaReader", true, true)
        )
        assertTrue(grown.supports("org.mangareader"))
        // ...and the user's removal still stands.
        assertFalse(grown.supports("app.komikku"))
    }

    @Test
    fun aUserAddedAppTheCatalogueNoLongerOffersStaysEnabled() {
        // Simulates a user-added fork being dropped from the catalogue: it must
        // not silently stop being detected for someone relying on it.
        val apps = list()
        apps.setEnabled("app.komikku", false)
        apps.setEnabled("app.komikku", true)
        val shrunk = list(prebaked = listOf(prebaked.first()))
        assertTrue(shrunk.supports("app.komikku"))
    }

    // ---- Presentation ----------------------------------------------------

    @Test
    fun entriesCarryTheirResolvedStateInCatalogueOrder() {
        val apps = list()
        apps.setEnabled("app.komikku", false)
        val entries = apps.entries.value
        assertEquals(listOf("Tachiyomi / Mihon", "Komikku"), entries.map { it.displayName })
        assertEquals(listOf(true, false), entries.map { it.enabled })
        assertTrue(entries.all { it.prebaked })
    }

    @Test
    fun theCatalogueResolvesFriendlyLabelsAndFallsBackToThePackage() {
        assertEquals("Komikku", AppCatalogue.labelFor("app.komikku"))
        assertEquals("Tachiyomi / Mihon", AppCatalogue.labelFor("eu.kanade.tachiyomi"))
        assertEquals("com.example.other", AppCatalogue.labelFor("com.example.other"))
    }

    @Test
    fun theCatalogueShipsTheVerifiedTachiyomiFamily() {
        val shipped = AppCatalogue.prebakedFor(TachiyomiReaderDetector.ID).map { it.packageName }
        assertEquals(listOf("eu.kanade.tachiyomi", "app.komikku"), shipped)
        assertTrue(AppCatalogue.prebakedFor("something_else").isEmpty())
    }

    /** Three lines in place of a mocking framework. */
    private class MemoryStore : StringSetStore {
        private val data = mutableMapOf<String, Set<String>>()
        override fun read(key: String): Set<String> = data[key] ?: emptySet()
        override fun write(key: String, value: Set<String>) {
            data[key] = value
        }
    }
}