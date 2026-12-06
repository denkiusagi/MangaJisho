package app.mangajisho

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.mangajisho.dictionary.DictionaryFuriganaDictionary
import app.mangajisho.dictionary.DictionaryManager
import app.mangajisho.ocr.FuriganaBrackets
import app.mangajisho.ocr.FuriganaCleanup
import app.mangajisho.ocr.FuriganaDictionary
import app.mangajisho.ocr.LensOcrEngine
import app.mangajisho.ocr.LensProto
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * End-to-end check that Google Lens' own line geometry is good enough for
 * furigana detection — the whole point of parsing it.
 *
 * Before, `LensOcrEngine` returned no lines at all, so `FuriganaCleanup` never
 * ran for Lens and the popup's kana toggle was permanently unavailable for it.
 * The JVM side of this is pinned by `LensGeometryTest` against captured bytes;
 * this confirms a *live* response still carries geometry, which is the one thing
 * goldens cannot prove (the server could stop sending it).
 *
 * Needs internet. The emulator has no DNS, so this skips there and runs on a
 * device with a working connection.
 */
@RunWith(AndroidJUnit4::class)
class LensFuriganaSmokeTest {

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    /**
     * Whether this device can actually reach the Lens endpoint.
     *
     * Deliberately a TCP connect rather than [java.net.InetAddress.isReachable]:
     * that prefers ICMP echo, which an unprivileged Android app cannot send, so
     * it reports false on a perfectly good connection — and an assumption that
     * quietly skips is worse than no test at all. DNS resolution plus a socket
     * to the real port is what the engine will do.
     */
    private fun reachable(): Boolean = runCatching {
        val host = java.net.URI(LensProto.ENDPOINT).host
        java.net.InetAddress.getByName(host)
        java.net.Socket().use { it.connect(java.net.InetSocketAddress(host, 443), 5000) }
        true
    }.getOrDefault(false)

    private fun loadImage(name: String): Bitmap {
        // androidTest assets are merged into the test APK, not the app's.
        val stream = InstrumentationRegistry.getInstrumentation().context.assets.open(name)
        return stream.use { BitmapFactory.decodeStream(it) }
            ?: throw IllegalStateException("failed to decode $name")
    }

    @Test
    fun liveLensResponseCarriesLineGeometry() = runBlocking {
        assumeTrue("device has no working connection to Google Lens", reachable())

        val bitmap = loadImage("OCR_Test_Images/ocr_example_3.png")
        assertTrue("reference image failed to decode", bitmap.width > 0)

        val engine = LensOcrEngine()
        try {
            engine.ensureInitialized()
            val lines = engine.recognizeLines(bitmap)

            assertTrue("Google Lens returned no text for a manga page", !lines.isNullOrEmpty())
            val boxes = lines!!.map { it.box }
            for (line in lines) {
                assertTrue("empty line from Lens", line.text.isNotBlank())
                assertTrue("box is inverted (x)", line.box.right >= line.box.left)
                assertTrue("box is inverted (y)", line.box.bottom >= line.box.top)
                assertTrue("box escapes the image", line.box.right <= bitmap.width)
                assertTrue("box escapes the image", line.box.bottom <= bitmap.height)
                assertTrue("box is zero-area", line.box.right > line.box.left || line.box.bottom > line.box.top)
            }
            // Distinct blocks must not all collapse onto one another, or furigana
            // and main text would share a box and nothing could be paired.
            assertTrue(
                "every Lens line resolved to the same box",
                boxes.distinct().size > 1 || boxes.size == 1
            )
        } finally {
            engine.close()
            bitmap.recycle()
        }
    }

    /**
     * Lens states the writing direction for these pages, which is better than
     * inferring orientation from box shapes. Verified live: a vertical manga
     * page reports `TOP_TO_BOTTOM`, and `ocr_example_3` comes back as four
     * separate blocks with distinct boxes — the kanji columns and their readings.
     */
    @Test
    fun liveMangaPageReportsVerticalText() = runBlocking {
        assumeTrue("device has no working connection to Google Lens", reachable())

        val bitmap = loadImage("OCR_Test_Images/ocr_example_3.png")
        val engine = LensOcrEngine()
        try {
            engine.ensureInitialized()
            engine.recognizeLines(bitmap)
            assertEquals(
                "Lens did not report the page as vertical",
                true,
                engine.isVerticalText
            )
        } finally {
            engine.close()
            bitmap.recycle()
        }
    }

    /**
     * Where Lens keeps a reading as its own line, the geometry is what
     * `isFuriganaPair` needs: a thin, tall box beside a wider kanji column.
     * Pinned here so a future change to the box mapping cannot quietly break
     * furigana pairing.
     */
    @Test
    fun furiganaLinesArriveBesideTheirKanjiWithTheirOwnBoxes() = runBlocking {
        assumeTrue("device has no working connection to Google Lens", reachable())

        val bitmap = loadImage("OCR_Test_Images/ocr_example_3.png")
        val engine = LensOcrEngine()
        try {
            engine.ensureInitialized()
            val lines = engine.recognizeLines(bitmap) ?: return@runBlocking

            val furigana = lines.firstOrNull { it.text.contains("ひとまえ") }
            val main = lines.firstOrNull { it.text.contains("人前") }
            assertNotNull("reading ひとまえ was not its own line", furigana)
            assertNotNull("kanji column 人前… was not its own line", main)
            // Vertical text: the reading sits beside its word, narrower and
            // further along x.
            assertTrue("reading should be right of the kanji", furigana!!.box.left >= main!!.box.right - 4)
            assertTrue("reading box should be thinner", furigana.box.right - furigana.box.left < main.box.right - main.box.left)
        } finally {
            engine.close()
            bitmap.recycle()
        }
    }

    /**
     * The case that drove the whole mapping: `ocr_example_7.png` is a dense
     * vertical page where **one Lens paragraph holds four lines** — two furigana
     * runs and the main column between them. Collapsing a paragraph to one box
     * produced `しずかえなんだか静まり返ってべっせかい み` with furigana interleaved
     * mid-sentence and nothing for the cleanup to pair.
     *
     * Asserted against the device's *real* dictionaries, because the split of
     * `べっせかいみ` across 別世界 / 見 is a dictionary lookup, not geometry.
     */
    @Test
    fun denseVerticalPageAttachesEveryReadingToItsWord() = runBlocking {
        assumeTrue("device has no working connection to Google Lens", reachable())
        val dictionary = realDictionary()

        val bitmap = loadImage("OCR_Test_Images/ocr_example_7.png")
        val engine = LensOcrEngine()
        try {
            engine.ensureInitialized()
            val lines = engine.recognizeLines(bitmap) ?: return@runBlocking

            // The paragraph's four lines must arrive separately, or the furigana and
            // the kanji share one box and nothing can be paired.
            assertTrue("expected the furigana and main lines separately", lines.size >= 8)
            assertTrue(
                "every line needs its own box",
                lines.map { it.box }.distinct().size == lines.size
            )

            val sentence = FuriganaCleanup.clean(
                lines = lines,
                vertical = engine.isVerticalText ?: true,
                dictionary = dictionary,
                brackets = FuriganaBrackets.PARENTHESES
            )
            val annotated = sentence.annotated
            assertTrue("no readings were attached at all: " + annotated, sentence.hasFurigana)

            // Every reading in the panel must land on the word it belongs to.
            for (expected in listOf(
                "遅(おく)れて",
                "登校(とうこう)した",
                "学校(がっこう)は",
                "静(しず)まり",
                "返(かえ)って",
                // `べっせかい み` arrives with a Lens word separator inside it;
                // un-postprocessed it cannot be divided, and the whole run lands
                // on 見 instead of being split across 別世界 and 見.
                "別世界(べっせかい)に",
                "見(み)えた"
            )) {
                assertTrue("missing '" + expected + "' in: " + annotated, annotated.contains(expected))
            }
            // Furigana must never survive into the plain text.
            assertEquals(sentence.plain, "遅れて登校した学校はなんだか静まり返って別世界に見えた")
        } finally {
            engine.close()
            bitmap.recycle()
        }
    }

    /**
     * The device's real imported dictionaries. Null when nothing is imported, in
     * which case the reading-splitting assertions cannot run.
     */
    private suspend fun realDictionary(): DictionaryFuriganaDictionary {
        val manager = DictionaryManager(
            storageDir = File(context.filesDir, "dictionaries"),
            prefs = context.getSharedPreferences(MangaJishoApp.PREFS_NAME, 0)
        )
        manager.importFromZipDir(File(context.filesDir, "dictionaries"))
        assumeTrue("no Yomitan dictionaries imported on this device", manager.dictionaries.value.isNotEmpty())
        return DictionaryFuriganaDictionary(manager)
    }
    @Test
    fun lensGeometryFeedsFuriganaCleanup() = runBlocking {
        assumeTrue("device has no working connection to Google Lens", reachable())

        val bitmap = loadImage("OCR_Test_Images/ocr_example_4.png")
        val engine = LensOcrEngine()
        try {
            engine.ensureInitialized()
            val lines = engine.recognizeLines(bitmap) ?: return@runBlocking

            // Deliberately empty: this asserts the *geometry* contract, not dictionary
            // lookup (instrumentation can't reach the device's dictionaries).
            val dictionary = object : FuriganaDictionary {
                override suspend fun segmentKanjiRun(run: String) = emptyList<String>()
                override suspend fun readingsOf(word: String) = emptyList<String>()
            }
            val sentence = FuriganaCleanup.clean(
                lines = lines,
                vertical = engine.isVerticalText ?: true,
                dictionary = dictionary,
                brackets = FuriganaBrackets.PARENTHESES
            )
            val annotated = sentence.annotated
            assertEquals(
                "stripping the readings did not reproduce the plain text",
                sentence.plain,
                FuriganaCleanup.stripAnnotations(annotated, FuriganaBrackets.PARENTHESES)
            )
            assertTrue("cleanup produced no text", annotated.isNotBlank())
        } finally {
            engine.close()
            bitmap.recycle()
        }
    }
}