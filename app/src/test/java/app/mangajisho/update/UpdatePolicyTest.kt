package app.mangajisho.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatePolicyTest {

    private fun v(text: String) = AppVersion.parse(text)!!

    private fun release(version: String): ReleaseEntry = ReleaseEntry(
        version = v(version),
        tagName = "v$version",
        title = "v$version",
        publishedAt = null,
        notes = "Notes for $version",
        assets = emptyList()
    )

    @Test
    fun `prompts for newer releases unless skipped or dismissed this session`() {
        assertTrue(UpdatePolicy.shouldPrompt(v("0.2.0"), v("0.3.0"), skipped = null))
        assertFalse(UpdatePolicy.shouldPrompt(v("0.2.0"), v("0.3.0"), skipped = v("0.3.0")))
        assertTrue(UpdatePolicy.shouldPrompt(v("0.2.0"), v("0.4.0"), skipped = v("0.3.0")))
        assertFalse(UpdatePolicy.shouldPrompt(v("0.2.0"), v("0.3.0"), skipped = null, dismissedThisSession = true))
        assertFalse(UpdatePolicy.shouldPrompt(v("0.3.0"), v("0.3.0"), skipped = null))
        assertFalse(UpdatePolicy.shouldPrompt(v("0.4.0"), v("0.3.0"), skipped = null))
        assertFalse(UpdatePolicy.shouldPrompt(null, v("0.3.0"), skipped = null))
        assertFalse(UpdatePolicy.shouldPrompt(v("0.2.0"), null, skipped = null))
    }

    @Test
    fun `auto check is throttled but runs on first launch`() {
        assertEquals(7L * 24L * 60L * 60L * 1000L, UpdatePolicy.AUTO_CHECK_INTERVAL_MS)
        assertTrue(UpdatePolicy.shouldAutoCheck(null, nowMs = 1000L))
        assertFalse(UpdatePolicy.shouldAutoCheck(1000L, nowMs = 1000L + 100L))
        assertFalse(
            UpdatePolicy.shouldAutoCheck(
                1000L,
                nowMs = 1000L + UpdatePolicy.AUTO_CHECK_INTERVAL_MS - 1L
            )
        )
        assertTrue(
            UpdatePolicy.shouldAutoCheck(
                1000L,
                nowMs = 1000L + UpdatePolicy.AUTO_CHECK_INTERVAL_MS
            )
        )
        assertTrue(UpdatePolicy.shouldAutoCheck(2000L, nowMs = 1000L))
    }

    @Test
    fun `whats new lists every version crossed newest first`() {
        val releases = listOf(release("0.4.0"), release("0.3.0"), release("0.2.0"), release("0.1.0"))
        val entries = UpdatePolicy.whatsNewBetween(releases, v("0.1.0"), v("0.3.0"))
        assertEquals(listOf("0.3.0", "0.2.0"), entries.map { it.version.toString() })
        assertEquals("Notes for 0.3.0", entries.first().notes)
        assertTrue(UpdatePolicy.whatsNewBetween(releases, v("0.1.0"), v("0.1.0")).isEmpty())
        assertEquals(2, UpdatePolicy.whatsNewBetween(releases, null, v("0.2.0")).size)
    }

    @Test
    fun `versions between excludes the installed version and includes the target`() {
        val releases = listOf(release("0.4.0"), release("0.3.0"), release("0.2.0"), release("0.1.0"))
        val between = UpdatePolicy.versionsBetween(releases, v("0.1.0"), v("0.3.0"))
        assertEquals(listOf("0.3.0", "0.2.0"), between.map { it.version.toString() })
    }

    @Test
    fun `prompt notes combine every version crossed newest first`() {
        val releases = listOf(
            release("0.4.0"),
            release("0.3.0").copy(notes = "Three changes"),
            release("0.2.0").copy(notes = "Two changes"),
            release("0.1.0")
        )
        val notes = UpdatePolicy.combinedNotesBetween(releases, v("0.1.0"), v("0.3.0"))
        assertTrue(notes.startsWith("## v0.3.0\n\nThree changes"))
        assertTrue(notes.contains("---"))
        assertTrue(notes.contains("## v0.2.0\n\nTwo changes"))
        assertFalse(notes.contains("0.4.0"))
        assertFalse(notes.contains("0.1.0"))
    }

    @Test
    fun `first run and non upgrades never count as updates`() {
        assertFalse(UpdatePolicy.isNewerSince(null, v("0.1.0")))
        assertTrue(UpdatePolicy.isNewerSince(v("0.1.0"), v("0.2.0")))
        assertFalse(UpdatePolicy.isNewerSince(v("0.2.0"), v("0.2.0")))
        assertFalse(UpdatePolicy.isNewerSince(v("0.3.0"), v("0.2.0")))
    }
}
