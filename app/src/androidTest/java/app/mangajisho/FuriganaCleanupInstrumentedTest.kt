package app.mangajisho

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.mangajisho.ocr.DbPostProcess
import app.mangajisho.ocr.FuriganaCleanup
import app.mangajisho.ocr.FuriganaDictionary
import app.mangajisho.ocr.Ppocrv6MangaOcrEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end furigana test on the bundled reference images: the real
 * PP-OCRv6 Manga engine detects the lines, then [FuriganaCleanup] re-associates
 * the furigana. A fake dictionary supplies the word segmentation/readings (the
 * device's imported dictionaries are not available to instrumentation tests).
 *
 * Assertions are on the reliably-detected words, not full-string equality, since
 * the models miss a few very small furigana lines (see the analysis in the repo
 * notes); this test guards the pipeline wiring and the common cases.
 */
@RunWith(AndroidJUnit4::class)
class FuriganaCleanupInstrumentedTest {

    private class FakeDict(
        private val segments: Map<String, List<String>>,
        private val readings: Map<String, List<String>>
    ) : FuriganaDictionary {
        override suspend fun segmentKanjiRun(run: String): List<String> = segments[run] ?: listOf(run)
        override suspend fun readingsOf(word: String): List<String> = readings[word] ?: emptyList()
    }

    /**
     * Stands in for a dictionary that has no entry for the run: the real
     * [app.mangajisho.dictionary.DictionaryFuriganaDictionary] emits
     * one character per word on a lookup miss, so every boundary here is a
     * single kanji. Placement must still follow the furigana box geometry.
     */
    private class PerCharDict : FuriganaDictionary {
        override suspend fun segmentKanjiRun(run: String): List<String> = run.map { it.toString() }
        override suspend fun readingsOf(word: String): List<String> = emptyList()
    }

    private val dictionary = FakeDict(
        mapOf(
            "全校朝礼" to listOf("全校", "朝礼"),
            "始" to listOf("始"),
            "生徒" to listOf("生徒"),
            "体育館" to listOf("体育館"),
            "集合" to listOf("集合"),
            "人前" to listOf("人前"),
            "言" to listOf("言"),
            "天幕" to listOf("天幕"),
            "心拍呼吸正常値" to listOf("心拍", "呼吸", "正常", "値"),
            "度過剰値" to listOf("度", "過剰", "値"),
            "間違" to listOf("間違"),
            "生存確認" to listOf("生存", "確認"),
            "四皇" to listOf("四皇"),
            "船長" to listOf("船長"),
            "事" to listOf("事"),
            "番外編" to listOf("番外", "編")
        ),
        mapOf(
            "全校" to listOf("ぜんこう"), "朝礼" to listOf("ちょうれい"), "始" to listOf("はじ"),
            "生徒" to listOf("せいと"), "体育館" to listOf("たいいくかん"), "集合" to listOf("しゅうごう"),
            "人前" to listOf("にんまえ"), "言" to listOf("げん"), "天幕" to listOf("てんまく"),
            "心拍" to listOf("しんぱく"), "呼吸" to listOf("こきゅう"),
            "正常" to listOf("せいじょう"), "値" to listOf("ね", "ち"),
            "度" to listOf("たび", "ど"), "過剰" to listOf("かじょう"),
            "間違" to listOf("まちがい"), "生存" to listOf("せいぞん"), "確認" to listOf("かくにん"),
            "四皇" to listOf("よんこう"), "船長" to listOf("せんちょう"),
            "事" to listOf("ごと"), "番外" to listOf("ばんがい"), "編" to listOf("へん"),
            "暇" to listOf("ひま"), "時間" to listOf("じかん")
        )
    )

    private fun loadAsset(name: String): Bitmap {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        return assets.open("OCR_Test_Images/$name").use { BitmapFactory.decodeStream(it) }
    }

    private suspend fun recognize(
        engine: Ppocrv6MangaOcrEngine,
        name: String,
        dict: FuriganaDictionary = dictionary
    ): String {
        val bitmap = loadAsset(name)
        val lines = engine.recognizeLines(bitmap)
        val pagePortrait = bitmap.height >= bitmap.width
        val vertical = DbPostProcess.isVerticalOrientation(
            lines.map { DbPostProcess.Box(it.box.left.toFloat(), it.box.top.toFloat(), it.box.right.toFloat(), it.box.bottom.toFloat(), 1f) },
            pagePortrait
        )
        return FuriganaCleanup.clean(lines, vertical, dict).annotated
    }

    @Test
    fun cleanupAnnotatesFuriganaOnReferenceImages() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val engine = Ppocrv6MangaOcrEngine(context)
        try {
            engine.ensureInitialized()
            val names = (1..6).map { "ocr_example_$it.png" } + "new_example.png"
            val outputs = names.associateWith { recognize(engine, it) }
            val report = outputs.entries.joinToString("\n") { "${it.key}: ${it.value}" }

            fun expect(name: String, fragment: String) {
                assertTrue("Missing '$fragment' in $name:\n$report", outputs[name]!!.contains(fragment))
            }

            // Readings come *after* the kanji they annotate.
            expect("ocr_example_1.png", "全校(ぜんこう)")
            expect("ocr_example_1.png", "始(はじ)")
            expect("ocr_example_2.png", "体育館(たいいくかん)")
            expect("ocr_example_3.png", "人前(ひとまえ)")
            expect("ocr_example_3.png", "天幕(てんまく)")
            expect("ocr_example_4.png", "心拍(しんぱく)")
            expect("ocr_example_4.png", "呼吸(こきゅう)")
            expect("ocr_example_4.png", "正常(せいじょう)")
            // 度過剰値: the furigana arrives as two stacked boxes and only comes out
            // right once they are re-joined and split by the dictionary.
            expect("ocr_example_4.png", "度過剰(かじょう)値(ち)")
            expect("ocr_example_5.png", "四皇(よんこう)")
            expect("ocr_example_6.png", "番外(ばんがい)")
            expect("new_example.png", "暇(ひま)はない")
        } finally {
            engine.close()
        }
    }

    /**
     * The same real image with the segmenter forced into its dictionary-miss
     * mode (one character per word). This is what a user with no dictionaries —
     * or with a word their dictionaries lack — gets, and it used to render
     * `人(ひとまえ)前では` because the reading was attached to the first covered
     * "word" instead of after the last kanji the furigana box covers.
     */
    @Test
    fun unresolvedWordsStillPlaceTheReadingAfterTheWholeRun() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val engine = Ppocrv6MangaOcrEngine(context)
        try {
            engine.ensureInitialized()
            val out = recognize(engine, "ocr_example_3.png", PerCharDict())

            assertTrue("人前(ひとまえ) missing in: $out", out.contains("人前(ひとまえ)"))
            assertTrue("天幕(てんまく) missing in: $out", out.contains("天幕(てんまく)"))
            assertTrue("reading split across a kanji in: $out", !out.contains("人(ひとまえ)前"))
            assertTrue("reading split across a kanji in: $out", !out.contains("天(てんまく)幕"))
        } finally {
            engine.close()
        }
    }
}
