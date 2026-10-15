package com.du.mangajisho.ocr.hayai

import org.json.JSONObject

/**
 * Decode-only view of the Hayai OCR v2.1 tokenizer.
 *
 * The upstream `tokenizer.json` is a Hugging Face `tokenizers` **BPE** with a
 * byte-level pre-tokenizer/decoder. That is a full bidirectional design: encoding
 * needs the pre-tokenizer regex, the normaliser and the 15,805 merge rules, and
 * decoding needs the inverse byte map.
 *
 * Hayai is a generative recogniser, so only the decode direction ever runs here —
 * the model produces token ids and the app turns them into text. That makes the
 * 15,805 merges and the regex dead weight on a phone, so this class parses just
 * `model.vocab` (id to token) plus `added_tokens`, and reimplements the byte-level
 * decoder's inverse: each character in a token maps back to one raw byte via the
 * GPT-2 `bytes_to_unicode` table, and the byte run is decoded as UTF-8.
 *
 * Verified against the real `tokenizers` library on the token sequences the model
 * actually emits (see `HayaiTokenizerTest`), including multi-byte kana, ASCII
 * punctuation and the `Ġ` space markers.
 */
class HayaiTokenizer private constructor(
    private val tokens: Array<String>,
    /** Ids declared as `added_tokens`, i.e. everything `skip_special_tokens` drops. */
    private val special: BooleanArray,
    val bosId: Int,
    val eosId: Int,
    val padId: Int
) {

    /** Number of distinct ids, including the specials. */
    val size: Int get() = tokens.size

    /**
     * Turns generated ids into text, skipping the special tokens (upstream's
     * `skip_special_tokens=True`). Ids are treated as UTF-8 continuation bytes and
     * a malformed sequence becomes U+FFFD rather than throwing, so one bad token
     * can never take down a lookup.
     *
     * Specials are filtered by the flags parsed from `added_tokens`, not by id
     * range: the angle-bracket aliases live at ids 16000..16003, *inside* the
     * table, so a range check lets `<pad>` through and the result literally reads
     * "<pad>".
     */
    fun decode(ids: IntArray, count: Int = ids.size): String {
        if (count <= 0) return ""
        var byteCount = 0
        for (i in 0 until count) {
            val id = ids[i]
            if (id in tokens.indices && !special[id]) byteCount += tokens[id].length
        }
        if (byteCount == 0) return ""
        var bytes = ByteArray(byteCount)
        var at = 0
        for (i in 0 until count) {
            val id = ids[i]
            if (id < 0 || id >= tokens.size || special[id]) continue
            for (ch in tokens[id]) {
                val b = CHAR_TO_BYTE[ch.code]
                if (b < 0) continue
                if (at == bytes.size) bytes = bytes.copyOf(bytes.size * 2)
                bytes[at++] = b.toByte()
            }
        }
        return if (at == 0) "" else String(bytes, 0, at, Charsets.UTF_8)
    }

    companion object {
        /**
         * Id of the first real text token: ids `0..3` are `[PAD] [UNK] [BOS] [EOS]`
         * and the vocab starts at `!`. Used only as a fallback when the specials
         * cannot be found by name.
         */
        private const val FIRST_REAL_ID = 4

        private const val PAD_CONTENT = "<pad>"
        private const val BOS_CONTENT = "<bos>"
        private const val EOS_CONTENT = "<eos>"

        /** Longest `char.code` the byte table can produce (`256 + 67`). */
        private const val BYTE_TABLE_SIZE = 512

        /**
         * Inverse of the GPT-2 `bytes_to_unicode` table: printable ASCII and
         * Latin-1 letters map to themselves, everything else is shifted into
         * U+0100.. in byte order, so `Ġ` (U+0120) is a space and `Ċ` (U+010A) a
         * newline. Same construction `tokenizers`' ByteLevel uses.
         */
        private val CHAR_TO_BYTE: IntArray = buildCharToByte()

        private fun buildCharToByte(): IntArray {
            val charToByte = IntArray(BYTE_TABLE_SIZE) { -1 }
            // Printable ASCII, then the Latin-1 letters and symbols that are safe to
            // keep literal, all map to themselves.
            for (b in 33..126) charToByte[b] = b
            for (b in 161..172) charToByte[b] = b
            for (b in 174..255) charToByte[b] = b
            // Everything else (control bytes and space) is shifted out of the way in
            // byte order, which is what puts a space at U+0120.
            var shifted = 0
            for (b in 0..255) {
                if (charToByte[b] >= 0) continue
                charToByte[256 + shifted] = b
                shifted++
            }
            return charToByte
        }

        /**
         * Parses a `tokenizers` `tokenizer.json`.
         *
         * @throws IllegalArgumentException when the ids or specials do not line up,
         * which would otherwise surface as silently wrong text.
         */
        fun fromJson(json: String): HayaiTokenizer {
            val root = JSONObject(json)
            val model = root.getJSONObject("model")
            val vocab = model.getJSONObject("vocab")
            val added = root.optJSONArray("added_tokens")

            // The control ids sit *above* the BPE vocabulary (16000..16003 for the
            // angle-bracket aliases), so the table cannot be sized from the vocab
            // alone or every token file fails with "id out of range".
            var highest = -1
            val keys = vocab.keys()
            while (keys.hasNext()) {
                highest = maxOf(highest, vocab.getInt(keys.next()))
            }
            if (added != null) {
                for (i in 0 until added.length()) {
                    highest = maxOf(highest, added.getJSONObject(i).getInt("id"))
                }
            }
            val tokens = arrayOfNulls<String>(highest + 1)
            val special = BooleanArray(highest + 1)

            val idKeys = vocab.keys()
            while (idKeys.hasNext()) {
                val token = idKeys.next()
                tokens[vocab.getInt(token)] = token
            }
            // added_tokens carry the control ids, take precedence over the vocab's
            // own spellings of those ids, and are exactly what must be skipped.
            if (added != null) {
                for (i in 0 until added.length()) {
                    val entry = added.getJSONObject(i)
                    val id = entry.getInt("id")
                    tokens[id] = entry.getString("content")
                    special[id] = entry.optBoolean("special", true)
                }
            }
            // An id with no token would decode to a silent gap.
            for (id in tokens.indices) {
                if (tokens[id] == null) throw IllegalArgumentException("No token for id $id")
            }

            fun idOf(content: String, fallback: Int): Int {
                val index = tokens.indexOfFirst { it == content }
                return if (index >= 0) index else fallback
            }
            val eos = idOf(EOS_CONTENT, FIRST_REAL_ID + 1)
            return HayaiTokenizer(
                tokens = Array(tokens.size) { tokens[it]!! },
                special = special,
                bosId = idOf(BOS_CONTENT, FIRST_REAL_ID),
                eosId = eos,
                padId = idOf(PAD_CONTENT, eos)
            )
        }
    }
}