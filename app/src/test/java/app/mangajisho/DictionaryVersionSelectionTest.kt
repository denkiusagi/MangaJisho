package app.mangajisho

import app.mangajisho.dictionary.DictionaryUpdateInfo
import app.mangajisho.dictionary.UpdatableVersionEntry
import app.mangajisho.dictionary.compareDictionaryVersions
import app.mangajisho.dictionary.supersededDictionaryVersions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DictionaryVersionSelectionTest {

    private val jitendexSource = "https://example/jitendex.zip"

    @Test
    fun newerJitendexRevisionReplacesOlderRevision() {
        val superseded = supersededDictionaryVersions(
            listOf(
                UpdatableVersionEntry(
                    id = "/dicts/Jitendex.org [2026-08-11]",
                    info = DictionaryUpdateInfo(jitendexSource, "2026.08.11.0"),
                    enabled = true
                ),
                UpdatableVersionEntry(
                    id = "/dicts/Jitendex.org [2026-10-03]",
                    info = DictionaryUpdateInfo(jitendexSource, "2026.10.03.0"),
                    enabled = true
                )
            )
        )
        assertEquals(
            listOf(
                app.mangajisho.dictionary.SupersededDictionary(
                    oldId = "/dicts/Jitendex.org [2026-08-11]",
                    replacementId = "/dicts/Jitendex.org [2026-10-03]"
                )
            ),
            superseded
        )
    }

    @Test
    fun differentUpdateSourcesAreNeverReplaced() {
        val superseded = supersededDictionaryVersions(
            listOf(
                UpdatableVersionEntry(
                    id = "jitendex",
                    info = DictionaryUpdateInfo(jitendexSource, "2026.10.03.0"),
                    enabled = true
                ),
                UpdatableVersionEntry(
                    id = "jmdict",
                    info = DictionaryUpdateInfo("https://example/jmnedict.zip", "2026-12-04"),
                    enabled = true
                )
            )
        )
        assertTrue(superseded.isEmpty())
    }

    @Test
    fun olderDisabledCopyIsRemovedWhenANewerVersionIsEnabled() {
        val superseded = supersededDictionaryVersions(
            listOf(
                UpdatableVersionEntry(
                    id = "old",
                    info = DictionaryUpdateInfo(jitendexSource, "2026.08.11.0"),
                    enabled = false
                ),
                UpdatableVersionEntry(
                    id = "new",
                    info = DictionaryUpdateInfo(jitendexSource, "2026.10.03.0"),
                    enabled = true
                )
            )
        )
        assertEquals(listOf("old" to "new"), superseded.map { it.oldId to it.replacementId })
    }

    @Test
    fun aDisabledNewerVersionDoesNotReplaceAnOlderEnabledOne() {
        val superseded = supersededDictionaryVersions(
            listOf(
                UpdatableVersionEntry(
                    id = "old",
                    info = DictionaryUpdateInfo(jitendexSource, "2026.08.11.0"),
                    enabled = true
                ),
                UpdatableVersionEntry(
                    id = "new",
                    info = DictionaryUpdateInfo(jitendexSource, "2026.10.03.0"),
                    enabled = false
                )
            )
        )
        assertTrue(superseded.isEmpty())
    }

    @Test
    fun versionComparisonIsNumericNotLexicographic() {
        assertTrue(compareDictionaryVersions("2026.10.03.0", "2026.08.11.0") > 0)
        assertTrue(compareDictionaryVersions("2026-9", "2026-10") < 0)
        assertEquals(0, compareDictionaryVersions("2026.10.03.0", "2026.10.03.0"))
    }
}
