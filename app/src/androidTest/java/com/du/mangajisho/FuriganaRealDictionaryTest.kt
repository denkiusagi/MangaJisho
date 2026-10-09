package com.du.mangajisho

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.du.mangajisho.dictionary.DictionaryFuriganaDictionary
import com.du.mangajisho.dictionary.DictionaryManager
import com.du.mangajisho.ocr.DbPostProcess
import com.du.mangajisho.ocr.FuriganaBrackets
import com.du.mangajisho.ocr.FuriganaCleanup
import com.du.mangajisho.ocr.FuriganaDictionary
import com.du.mangajisho.ocr.FuriganaSentence
import com.du.mangajisho.ocr.Ppocrv6MangaOcrEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * End-to-end furigana against the **real** pipeline: the real PP-OCRv6 engine
 * detects and reads the bundled reference images, and the segmentation/readings
 * come from the device's actually-imported Yomitan dictionaries rather than a
 * fake.
 *
 * Every other furigana test stubs the dictionary, which is right for pinning the
 * algorithm but says nothing about whether it behaves against real data.
 *
 * Skips itself rather than failing when no dictionary is imported, since that is
 * a property of the device, not of the code.
 */
@RunWith(AndroidJUnit4::class)
class FuriganaRealDictionaryTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private val imageNames: List<String> = listOf(
        "ocr_example_1.png",
        "ocr_example_2.png",
        "ocr_example_3.png",
        "ocr_example_4.png",
        "ocr_example_5.png",
        "ocr_example_6.png",
        "new_example.png"
    )

    private fun loadAsset(name: String): Bitmap {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        return assets.open("OCR_Test_Images/$name").use { BitmapFactory.decodeStream(it) }
    }

    /** The device's real dictionaries, or a skip when none are installed. */
    private suspend fun realDictionary(): FuriganaDictionary {
        val dictDir = File(context.filesDir, "dictionaries")
        val manager = DictionaryManager(
            storageDir = dictDir,
            prefs = context.getSharedPreferences(MangaJishoApp.PREFS_NAME, 0)
        )
        val imported = manager.importFromZipDir(dictDir)
        assumeTrue("No Yomitan dictionaries imported on this device", imported.isNotEmpty())
        return DictionaryFuriganaDictionary(manager)
    }

    /** Like [realDictionary] but fails loudly instead of skipping. */
    private suspend fun liveDictionary(manager: DictionaryManager): FuriganaDictionary {
        val hits = manager.lookup("人前", 4)
        assertTrue(
            "The device's dictionaries cannot be queried: 人前 returned " +
                hits.size + " results",
            hits.isNotEmpty()
        )
        return DictionaryFuriganaDictionary(manager)
    }

    private suspend fun recognise(
        engine: Ppocrv6MangaOcrEngine,
        name: String,
        dictionary: FuriganaDictionary?,
        brackets: FuriganaBrackets = FuriganaBrackets.PARENTHESES
    ): FuriganaSentence {
        val bitmap = loadAsset(name)
        val lines = engine.recognizeLines(bitmap)
        val portrait = bitmap.height >= bitmap.width
        val vertical = DbPostProcess.isVerticalOrientation(
            lines.map {
                DbPostProcess.Box(
                    it.box.left.toFloat(),
                    it.box.top.toFloat(),
                    it.box.right.toFloat(),
                    it.box.bottom.toFloat(),
                    1f
                )
            },
            portrait
        )
        return FuriganaCleanup.clean(lines, vertical, dictionary, brackets)
    }

    private fun isKanji(ch: Char): Boolean = ch.code in 0x4E00..0x9FFF

    private fun isHiragana(ch: Char): Boolean = ch.code in 0x3040..0x309F

    /**
     * A reading must immediately follow a kanji character. Readings render
     * *after* the word they annotate, so a `(` whose previous character is not
     * kanji means the ruby was attached to something that cannot carry a
     * reading — the class of bug where a stray box lands on a particle and
     * steals a real reading.
     */
    private fun readingsNotFollowedByKanji(text: String): List<String> {
        val bad = ArrayList<String>()
        var i = 0
        while (i < text.length) {
            if (text[i] == '(') {
                var j = i + 1
                while (j < text.length && isHiragana(text[j])) j++
                if (j > i + 1 && j < text.length && text[j] == ')' &&
                    (i == 0 || !isKanji(text[i - 1]))
                ) {
                    bad.add(text.substring(i, j + 1))
                }
                i = j
            }
            i++
        }
        return bad
    }

    @Test
    fun realDictionariesProduceWellFormedOutput() = runBlocking {
        val manager = DictionaryManager(
            storageDir = File(context.filesDir, "dictionaries"),
            prefs = context.getSharedPreferences(MangaJishoApp.PREFS_NAME, 0)
        )
        manager.importFromZipDir(File(context.filesDir, "dictionaries"))
        val dictionary = liveDictionary(manager)
        val engine = Ppocrv6MangaOcrEngine(context)
        try {
            engine.ensureInitialized()
            for (name in imageNames) {
                val sentence = recognise(engine, name, dictionary)
                val text = sentence.annotated
                val report = name + ": " + text

                assertEquals(
                    "reading not attached to kanji in " + report,
                    emptyList<String>(),
                    readingsNotFollowedByKanji(text)
                )
                assertEquals(
                    "Unbalanced brackets in " + report,
                    text.count { it == '(' },
                    text.count { it == ')' }
                )
                assertFalse("Empty reading in " + report, text.contains("()"))
                // Stripping the annotations must reproduce exactly the text the
                // dictionary engine was queried with.
                assertEquals(
                    "stripAnnotations disagrees with plain in " + report,
                    sentence.plain,
                    FuriganaCleanup.stripAnnotations(text, FuriganaBrackets.PARENTHESES)
                )
            }
        } finally {
            engine.close()
        }
    }

    /**
     * Segmentation against the real dictionaries must produce words that actually
     * exist there — the segmenter is the foundation the whole attach rests on.
     *
     * This is a query-level check rather than an output-string check on purpose:
     * the ONNX recognizer is not bit-for-bit reproducible across runs on the
     * emulator (the same image came back with `没错` once and `間違` another
     * time), so any assertion on the exact recognised text is a coin flip. The
     * *behaviour* we own — that segmentation, readings and placement are
     *well-formed — is checked by [realDictionariesProduceWellFormedOutput] and
     * by the JVM suite.
     */
    @Test
    fun segmentationAndReadingsResolveAgainstRealData() = runBlocking {
        val manager = DictionaryManager(
            storageDir = File(context.filesDir, "dictionaries"),
            prefs = context.getSharedPreferences(MangaJishoApp.PREFS_NAME, 0)
        )
        manager.importFromZipDir(File(context.filesDir, "dictionaries"))
        val dictionary = DictionaryFuriganaDictionary(manager)
        assumeTrue("No Yomitan dictionaries imported on this device",
            manager.dictionaries.value.isNotEmpty())

        // Every word must be a real, non-empty reading; an empty one means the
        // segmenter invented a word boundary the dictionary does not have.
        val runs = listOf("心拍呼吸正常値", "人前", "天幕", "全校朝礼", "度過剰値", "生存確認")
        for (run in runs) {
            val words = dictionary.segmentKanjiRun(run)
            assertTrue("no segmentation for $run", words.isNotEmpty())
            assertEquals(
                "segmentation of $run does not cover the run",
                run,
                words.joinToString("")
            )
            for (word in words) {
                assertTrue(
                    "empty word produced by segmenting $run",
                    word.isNotEmpty() && word.all { it.code in 0x4E00..0x9FFF }
                )
            }
        }
        // Common compounds must resolve to themselves rather than one character
        // at a time; that is what `lookup(..., N).maxByOrNull { length }` buys.
        assertEquals(listOf("人前"), dictionary.segmentKanjiRun("人前"))
        assertEquals(listOf("天幕"), dictionary.segmentKanjiRun("天幕"))
        assertEquals(listOf("心拍", "呼吸"), dictionary.segmentKanjiRun("心拍呼吸"))
    }

    @Test
    fun bracketChoiceOnlyChangesTheWrapper() = runBlocking {
        val dictionary = realDictionary()
        val engine = Ppocrv6MangaOcrEngine(context)
        try {
            engine.ensureInitialized()
            val parens = recognise(engine, "ocr_example_3.png", dictionary, FuriganaBrackets.PARENTHESES)
            val tortoise = recognise(
                engine, "ocr_example_3.png", dictionary, FuriganaBrackets.TORTOISE
            )
            assertEquals(parens.plain, tortoise.plain)
            assertEquals(parens.rubyRanges, tortoise.rubyRanges)
            assertEquals(
                parens.annotated.replace("(", "〔").replace(")", "〕"),
                tortoise.annotated
            )
        } finally {
            engine.close()
        }
    }
}