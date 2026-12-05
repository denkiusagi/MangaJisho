package app.mangajisho

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.mangajisho.anki.AnkiApiKeyStore
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Uses a scratch file and unique Keystore alias; never touches the user's Anki key. */
@RunWith(AndroidJUnit4::class)
class AnkiApiKeyStoreInstrumentedTest {
    private lateinit var scratchDir: File
    private lateinit var storageFile: File
    private lateinit var alias: String
    private lateinit var store: AnkiApiKeyStore

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        scratchDir = File(context.cacheDir, "anki-key-store-test-${System.nanoTime()}").apply { mkdirs() }
        storageFile = File(scratchDir, "key.bin")
        alias = "app.mangajisho.test.api-key.${System.nanoTime()}"
        store = AnkiApiKeyStore(context, storageFile, alias)
    }

    @After
    fun tearDown() {
        runCatching { store.write("") }
        scratchDir.deleteRecursively()
    }

    @Test
    fun keyIsEncryptedRoundTripsAndCanBeCleared() {
        val secret = "manga-jisho-test-api-key-123456789"
        store.write(secret)

        assertEquals(secret, store.read())
        assertEquals(secret, AnkiApiKeyStore(
            InstrumentationRegistry.getInstrumentation().targetContext,
            storageFile,
            alias
        ).read())
        assertTrue(storageFile.isFile)
        assertFalse(storageFile.readBytes().containsSubsequence(secret.toByteArray(Charsets.UTF_8)))

        store.write("")
        assertNull(store.read())
        assertFalse(storageFile.exists())
    }

    @Test
    fun absentSecureKeyDoesNotCreateAFileOrKeystoreEntry() {
        assertNull(store.read())
        assertFalse(storageFile.exists())
    }

    private fun ByteArray.containsSubsequence(sequence: ByteArray): Boolean =
        indices.any { start ->
            start + sequence.size <= size && sequence.indices.all { offset -> this[start + offset] == sequence[offset] }
        }
}
