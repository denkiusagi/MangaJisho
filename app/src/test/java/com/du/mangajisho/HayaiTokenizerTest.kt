package com.du.mangajisho

import com.du.mangajisho.ocr.hayai.HayaiTokenizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Pins [HayaiTokenizer] against the real shipped `tokenizer.json` and against token
 * sequences the model actually produced on device.
 *
 * The token sequences and their expected strings were captured by running the
 * upstream `tokenizers` library (the `Tokenizer` class) on the output of the real
 * `dynamic_wi4` graphs. They are the strongest available check on the byte-level
 * decoder, because a wrong byte mapping still produces *some* text: it produces
 * mojibake, or drops the `Ġ` spaces that separate Latin words, or mangles the
 * multi-byte kana that makes up most of a Japanese line.
 */
class HayaiTokenizerTest {

    private val tokenizerFile = File("src/models/assets/ocr_hayai/tokenizer.json")

    private fun loadShipped(): HayaiTokenizer {
        assumeTrue(
            "bundled tokenizer.json not present at ${tokenizerFile.absolutePath}",
            tokenizerFile.isFile
        )
        return HayaiTokenizer.fromJson(tokenizerFile.readText(Charsets.UTF_8))
    }

    /** These are real model outputs, not hand-written strings. */
    private val capturedOutputs = listOf(
        Triple(
            "ocr_example_1",
            intArrayOf(1196, 2244, 3350, 4537, 341, 3267, 567, 785),
            "全校朝礼を始めます"
        ),
        Triple(
            "ocr_example_3",
            intArrayOf(566, 893, 1520, 9257, 388, 10337, 3227, 1437, 6853, 761, 4, 1937, 2784, 4),
            "人前ではやめてって言ってるのに天幕さん!ストップ!"
        ),
        Triple(
            "ocr_example_4",
            intArrayOf(
                1166, 10335, 3835, 1468, 1966, 5335, 324, 566, 2019, 1362, 1447, 553, 113,
                2411, 377, 9548, 216, 1865, 8335, 369, 13352, 606, 3313, 5192, 241, 13352
            ),
            "心拍呼正常値お人よし度通剱直...間違いなくパパッ...!生存確認っ...!"
        ),
        Triple("ocr_example_6", intArrayOf(1659, 1216, 4654), "番外編"),
        Triple(
            "ocr_example_7",
            intArrayOf(
                5714, 1353, 2338, 4239, 628, 4160, 261, 12260, 631, 193, 3007, 3322, 388,
                2186, 2673, 10146, 4606
            ),
            "遅れて登役した学校はなんだか畠まり返って別世界に見えた"
        )
    )

    @Test
    fun `decodes real model output exactly as the upstream tokenizer does`() {
        val tokenizer = loadShipped()
        for ((name, ids, expected) in capturedOutputs) {
            assertEquals(name, expected, tokenizer.decode(ids, ids.size))
        }
    }

    @Test
    fun `decode honours an explicit count`() {
        val tokenizer = loadShipped()
        val (_, ids, expected) = capturedOutputs.first { it.first == "ocr_example_6" }
        assertEquals("prefix", "番", tokenizer.decode(ids, 1))
        assertEquals("all", expected, tokenizer.decode(ids, ids.size))
        assertEquals("empty", "", tokenizer.decode(ids, 0))
    }

    @Test
    fun `control ids are the ones the model emits`() {
        val tokenizer = loadShipped()
        // Captured via `token_to_id` on the shipped tokenizer.json.
        assertEquals(16001, tokenizer.bosId)
        assertEquals(16002, tokenizer.eosId)
        assertEquals(16000, tokenizer.padId)
        assertEquals(16004, tokenizer.size)
    }

    @Test
    fun `control tokens decode to nothing`() {
        val tokenizer = loadShipped()
        // Ids 0..3 are [PAD] [UNK] [BOS] [EOS]; 16000..16003 are the angle-bracket
        // aliases. Generation stops before either, but a stray one must not leak
        // bracket noise into the result.
        for (id in intArrayOf(0, 1, 2, 3, 16000, 16001, 16002, 16003)) {
            assertEquals("id $id", "", tokenizer.decode(intArrayOf(id), 1))
        }
    }

    @Test
    fun `the shifted space marker decodes back to a space`() {
        val tokenizer = loadShipped()
        // Ids captured from the shipped vocabulary: 160 is the lone byte-level space
        // marker (U+0120), 7181 is a doubled one, 159 is the newline marker.
        // Word boundaries in the output depend entirely on this mapping.
        assertEquals("space", " ", tokenizer.decode(intArrayOf(160), 1))
        assertEquals("double space", "  ", tokenizer.decode(intArrayOf(7181), 1))
        assertEquals("newline", "\n", tokenizer.decode(intArrayOf(159), 1))
        assertEquals("space between words", "a b", tokenizer.decode(intArrayOf(68, 160, 69), 3))
    }

    @Test
    fun `parsing rejects a vocabulary with a hole`() {
        val broken = """
            {"model":{"type":"BPE","vocab":{"a":0,"c":2}},
             "added_tokens":[{"id":2,"content":"<eos>"}]}
        """.trimIndent()
        // Ids 0 and 2 are present, id 1 is not, and added_tokens overlaps id 2.
        val failure = runCatching { HayaiTokenizer.fromJson(broken) }
        assertTrue("a hole in the vocabulary must be rejected", failure.isFailure)
    }
}