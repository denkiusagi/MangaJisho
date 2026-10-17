package app.mangajisho

import app.mangajisho.dictionary.DictionaryStoragePath
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Path-traversal regression for the untrusted `index.json` title.
 *
 * hoshidicts derives its storage directory from the dictionary title, and the
 * app mirrors it so it can skip an existing import and delete the output on
 * removal. A title containing `..` used to escape the storage directory and
 * reach `File.deleteRecursively()`.
 */
class DictionaryStoragePathTest {

    private val storageDir = File(File("D:/Projects/MangaJisho/app"), "dictionaries")
    private val base = storageDir.absoluteFile.normalize()

    // ---- safe titles are accepted ----

    @Test
    fun plainTitleResolvesToADirectChild() {
        val resolved = DictionaryStoragePath.resolve(storageDir, "Jitendex")
        assertNotNull(resolved)
        assertEquals(base, resolved!!.parentFile)
        assertEquals("Jitendex", resolved.name)
    }

    @Test
    fun titlesWithSpacesAndDotsAreStillDirectChildren() {
        for (title in listOf("JPDB v2.2 Frequency", "JMdict [2024]", "アクセント辞典")) {
            val resolved = DictionaryStoragePath.resolve(storageDir, title)
            assertNotNull("expected \"$title\" to be accepted", resolved)
            assertTrue(DictionaryStoragePath.isDirectChild(storageDir, resolved!!))
        }
    }

    @Test
    fun aParentReferenceThatResolvesBackInsideIsAllowed() {
        // `a/../evil` normalises to the direct child `storageDir/evil` — not an
        // escape, so it must not be rejected.
        val resolved = DictionaryStoragePath.resolve(storageDir, "a/../evil")
        assertNotNull(resolved)
        assertEquals(base, resolved!!.parentFile)
        assertEquals("evil", resolved.name)
    }

    // ---- traversal titles are rejected ----

    @Test
    fun parentReferencesAreRejected() {
        // `/` is a separator on every platform, so these are unambiguous.
        // (`..\evil` is platform-dependent — on Linux `\` is a legal filename
        // character, so it is covered by the property test instead.)
        for (title in listOf("..", "../evil", "../../x", "a/../../x")) {
            assertNull("expected \"$title\" to be rejected", DictionaryStoragePath.resolve(storageDir, title))
        }
    }

    @Test
    fun nestedPathsAreRejected() {
        for (title in listOf("a/b", "a/b/c")) {
            assertNull("expected \"$title\" to be rejected", DictionaryStoragePath.resolve(storageDir, title))
        }
    }

    @Test
    fun blankDotAndControlCharactersAreRejected() {
        for (title in listOf("", "   ", ".", "a\u0000b", "a\u001fb")) {
            assertNull("expected \"$title\" to be rejected", DictionaryStoragePath.resolve(storageDir, title))
        }
    }

    @Test
    fun everyHostileTitleEitherFailsOrStaysInsideTheStorageDir() {
        // The security invariant, stated directly: resolve() must never yield a
        // directory outside storageDir, whatever the title claims.
        val hostile = listOf(
            "..", "../", "../..", "../../../../data/data/app.mangajisho/databases",
            "/data/data/app.mangajisho", "\\\\server\\share", "a/b", "a\\b",
            "./../x", "..%2f..%2fx", "....//....//x", " \u0000 ", "x/../../..",
            "..\\..\\windows\\system32", "\u0000"
        )
        for (title in hostile) {
            val resolved = DictionaryStoragePath.resolve(storageDir, title)
            if (resolved != null) {
                assertTrue(
                    "title \"$title\" escaped to $resolved (base=$base)",
                    DictionaryStoragePath.isDirectChild(storageDir, resolved)
                )
            }
        }
    }

    // ---- the delete guard ----

    @Test
    fun isDirectChildAcceptsOnlyImmediateChildren() {
        assertTrue(DictionaryStoragePath.isDirectChild(storageDir, File(base, "Jitendex")))
        assertTrue(DictionaryStoragePath.isDirectChild(storageDir, File(base, "a b c")))
        // The base itself, ancestors, siblings and nested paths are all refused.
        assertFalse(DictionaryStoragePath.isDirectChild(storageDir, base))
        assertFalse(DictionaryStoragePath.isDirectChild(storageDir, base.parentFile!!))
        assertFalse(DictionaryStoragePath.isDirectChild(storageDir, File(base.parentFile, "other")))
        assertFalse(DictionaryStoragePath.isDirectChild(storageDir, File(File(base, "Jitendex"), "nested")))
    }

    @Test
    fun isDirectChildRefusesATraversalPath() {
        // A path persisted by an older build (before the resolver existed) would
        // look like this; the delete guard must refuse it.
        val escaped = File(storageDir, "../../../data/data/app.mangajisho/databases")
        assertFalse(DictionaryStoragePath.isDirectChild(storageDir, escaped))
    }

    @Test
    fun isDirectChildNormalisesBeforeComparing() {
        // `dictionaries/x/../y` is really the direct child `dictionaries/y`.
        assertTrue(DictionaryStoragePath.isDirectChild(storageDir, File(base, "x/../y")))
    }
}
