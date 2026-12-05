package app.mangajisho

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import de.manhhao.hoshi.HoshiDicts
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the JNI result contract and the native ZIP preflight in scratch storage. */
@RunWith(AndroidJUnit4::class)
class DictionaryImporterLimitsTest {

    @Test
    fun validDictionaryImportsAndReturnsTheExtendedJniResult() {
        val root = scratchRoot("valid")
        try {
            val zip = File(root, "minimal.zip")
            writeZip(
                zip,
                "index.json" to """{"title":"A5 JNI smoke"}""",
                "term_bank_1.json" to """[["猫","ねこ","","",0,["cat"],1,""]]"""
            )

            val output = File(root, "materialized")
            val result = HoshiDicts().importDictionary(zip.absolutePath, output.absolutePath)

            assertTrue("native import failed: ${result.errorMessage}", result.success)
            assertEquals(1L, result.termCount)
            assertEquals("", result.errorMessage)
            assertTrue(File(result.storagePath, ".hoshidicts_2").isFile)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun nativeImporterRejectsAnArchiveWithTooManyEntriesAndReturnsReason() {
        val root = scratchRoot("entries")
        try {
            val zip = File(root, "too-many.zip")
            ZipOutputStream(zip.outputStream().buffered()).use { output ->
                output.putNextEntry(ZipEntry("index.json"))
                output.write("{\"title\":\"A5 too many\"}".toByteArray())
                output.closeEntry()
                repeat(20_000) { index ->
                    output.putNextEntry(ZipEntry("empty-$index"))
                    output.closeEntry()
                }
            }

            val result = HoshiDicts().importDictionary(
                zip.absolutePath,
                File(root, "materialized").absolutePath
            )

            assertFalse(result.success)
            assertTrue(result.errorMessage.contains("20000 entries"))
            assertFalse(File(root, "materialized").exists())
        } finally {
            root.deleteRecursively()
        }
    }

    private fun scratchRoot(name: String): File =
        File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "mj_a5_$name")
            .apply {
                deleteRecursively()
                mkdirs()
            }

    private fun writeZip(file: File, vararg entries: Pair<String, String>) {
        ZipOutputStream(file.outputStream()).use { output ->
            entries.forEach { (name, value) ->
                output.putNextEntry(ZipEntry(name))
                output.write(value.toByteArray())
                output.closeEntry()
            }
        }
    }
}
