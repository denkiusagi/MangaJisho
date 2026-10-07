package com.du.mangajisho

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.du.mangajisho.ocr.DbPostProcess
import com.du.mangajisho.ocr.FuriganaCleanup
import com.du.mangajisho.ocr.FuriganaDictionary
import com.du.mangajisho.ocr.Ppocrv6MangaOcrEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end furigana test on the six bundled reference images: the real
 * PP-OCRv6 Manga engine detects the lines, then [FuriganaCleanup] re-associates
 * the ruby. A fake dictionary supplies the word segmentation/readings (the
 * device's imported dictionaries are not available to instrumentation tests).
 *
 * Assertions are on the reliably-detected words, not full-string equality, since
 * the models miss a few very small ruby lines (see the analysis in the repo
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

    private val dictionary = FakeDict(
        mapOf(
            "全校朝礼" to listOf("全校", "朝礼"),
            "始" to listOf("始"),
            "生徒" to listOf("生徒"),
            "体育館" to listOf("体育館"),
            "集合" to listOf("集合"),
            "人前" to listOf("人前"),
            "天幕" to listOf("天幕"),
            "心拍呼吸正常値" to listOf("心拍", "呼吸", "正常", "値"),
            "間違" to listOf("間違"),
            "生存確認" to listOf("生存", "確認"),
            "四皇" to listOf("四皇"),
            "船長" to listOf("船長"),
            "番外編" to listOf("番外", "編")
        ),
        mapOf(
            "全校" to listOf("ぜんこう"), "朝礼" to listOf("ちょうれい"), "始" to listOf("はじ"),
            "生徒" to listOf("せいと"), "体育館" to listOf("たいいくかん"), "集合" to listOf("しゅうごう"),
            "人前" to listOf("にんまえ"), "天幕" to listOf("てんまく"),
            "心拍" to listOf("しんぱく"), "呼吸" to listOf("こきゅう"),
            "正常" to listOf("せいじょう"), "値" to listOf("ね", "ち"),
            "間違" to listOf("まちが"), "生存" to listOf("せいぞん"), "確認" to listOf("かくにん"),
            "四皇" to listOf("よんこう"), "船長" to listOf("せんちょう"),
            "番外" to listOf("ばんがい"), "編" to listOf("へん")
        )
    )

    private fun loadAsset(name: String): Bitmap {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        return assets.open("OCR_Test_Images/$name").use { BitmapFactory.decodeStream(it) }
    }

    private suspend fun recognize(engine: Ppocrv6MangaOcrEngine, name: String): String {
        val bitmap = loadAsset(name)
        val lines = engine.recognizeLines(bitmap)
        val pagePortrait = bitmap.height >= bitmap.width
        val vertical = DbPostProcess.isVerticalOrientation(
            lines.map { DbPostProcess.Box(it.box.left.toFloat(), it.box.top.toFloat(), it.box.right.toFloat(), it.box.bottom.toFloat(), 1f) },
            pagePortrait
        )
        return FuriganaCleanup.clean(lines, pagePortrait, vertical, dictionary)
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

            expect("ocr_example_1.png", "(ぜんこう)全校")
            expect("ocr_example_1.png", "(はじ)始")
            expect("ocr_example_2.png", "(たいいくかん)体育館")
            expect("ocr_example_3.png", "(ひとまえ)人前")
            expect("ocr_example_3.png", "(てんまく)天幕")
            expect("ocr_example_4.png", "(しんぱく)心拍")
            expect("ocr_example_4.png", "(こきゅう)呼吸")
            expect("ocr_example_4.png", "(せいじょう)正常")
            expect("ocr_example_5.png", "(よんこう)四皇")
            expect("ocr_example_6.png", "(ばんがい)番外")
            expect("new_example.png", "(ひま)暇")
        } finally {
            engine.close()
        }
    }
}
