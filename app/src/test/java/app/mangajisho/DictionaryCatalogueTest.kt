package app.mangajisho

import app.mangajisho.dictionary.DictionaryCatalogue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the recommended-dictionary catalogue: every entry must be fetchable
 * from a fixed upstream release URL and carry a checksum strong enough
 * to reject a truncated or swapped file. A bad URL or hash here is exactly what
 * would hand the importer a corrupt dictionary at runtime, so the fields are
 * pinned by tests rather than by convention.
 */
class DictionaryCatalogueTest {

    @Test
    fun `catalogue is not empty and has unique ids and file names`() {
        val all = DictionaryCatalogue.recommended
        assertTrue("recommended list must not be empty", all.isNotEmpty())
        assertEquals("duplicate ids", all.size, all.map { it.id }.distinct().size)
        assertEquals("duplicate file names", all.size, all.map { it.fileName }.distinct().size)
    }

    @Test
    fun `every entry has a well-formed https release url`() {
        for (dict in DictionaryCatalogue.recommended) {
            assertTrue("${dict.id} url must be https: ${dict.url}", dict.url.startsWith("https://"))
            assertTrue(
                "${dict.id} url must be a pinned release asset: ${dict.url}",
                dict.url.contains("/releases/download/")
            )
        }
    }

    @Test
    fun `no url tracks a moving latest release`() {
        // /releases/latest/download/ resolves to whatever ships next, so the
        // pinned sha256 would fail on the next monthly Jitendex update.
        for (dict in DictionaryCatalogue.recommended) {
            assertTrue(
                "${dict.id} must not track 'latest': ${dict.url}",
                !dict.url.contains("/releases/latest/")
            )
        }
    }

    @Test
    fun `every sha256 is 64 lowercase hex chars`() {
        for (dict in DictionaryCatalogue.recommended) {
            assertEquals("${dict.id} sha256 length", 64, dict.sha256.length)
            assertTrue(
                "${dict.id} sha256 must be lowercase hex: ${dict.sha256}",
                dict.sha256.all { it in '0'..'9' || it in 'a'..'f' }
            )
        }
    }

    @Test
    fun `every entry has a positive size`() {
        for (dict in DictionaryCatalogue.recommended) {
            assertTrue("${dict.id} size", dict.sizeBytes > 0L)
        }
    }

    @Test
    fun `jitendex matches the pinned upstream release metadata`() {
        val jitendex = DictionaryCatalogue.JITENDEX
        assertEquals("jitendex", jitendex.id)
        assertEquals("jitendex-yomitan.zip", jitendex.fileName)
        assertEquals(38_831_822L, jitendex.sizeBytes)
        assertEquals(
            "e914c76596220dffc6ee0c069cd05992f03adb2988c12c3cebe817a3ac271356",
            jitendex.sha256
        )
        assertTrue(jitendex.url.contains("/2026.10.03.0/"))
    }

    @Test
    fun `jmnedict matches the pinned upstream release metadata`() {
        val jmnedict = DictionaryCatalogue.JMNEDICT
        assertEquals("jmnedict", jmnedict.id)
        assertEquals("JMnedict.zip", jmnedict.fileName)
        assertEquals(11_432_385L, jmnedict.sizeBytes)
        assertEquals(
            "4a37c45d10257cb4a443b63abacc60f0ea010faf50d09303a9ceb6cc3da019b0",
            jmnedict.sha256
        )
        assertTrue(jmnedict.url.contains("/2026-12-04/"))
    }

    @Test
    fun `jpdb v2 matches the pinned upstream release metadata`() {
        val jpdb = DictionaryCatalogue.JPDB_V2
        assertEquals("jpdb-v2", jpdb.id)
        assertEquals("JPDB_v2.2_Frequency_Kana.zip", jpdb.fileName)
        assertEquals(5_996_363L, jpdb.sizeBytes)
        assertEquals(
            "4fa06c784155ea0ea0953740b99d421296c775ee0d035cfe1ff65a40d7d3e685",
            jpdb.sha256
        )
        assertTrue(jpdb.url.contains("/yomitan-permalink/"))
    }

    @Test
    fun `only jitendex is selected by default`() {
        assertEquals(
            listOf(DictionaryCatalogue.JITENDEX.id),
            DictionaryCatalogue.recommended.filter { it.defaultSelected }.map { it.id }
        )
    }

    @Test
    fun `lookup works by id and unknown ids are null`() {
        for (dict in DictionaryCatalogue.recommended) {
            assertEquals(dict.id, DictionaryCatalogue.byId(dict.id)?.id)
        }
        assertEquals(null, DictionaryCatalogue.byId("does_not_exist"))
    }
}
