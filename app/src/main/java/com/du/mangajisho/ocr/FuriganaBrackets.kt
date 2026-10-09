package com.du.mangajisho.ocr

/**
 * Bracket pair wrapped around a furigana reading, e.g. `全校(ぜんこう)` with
 * [PARENTHESES] and `全校〔ぜんこう〕` with [TORTOISE].
 *
 * The reading is rendered **after** the kanji it annotates, so the pair is
 * asymmetric in reading order even when the glyphs themselves are not: the
 * opening bracket always has to survive CJK line breaking, which is why the
 * list below leans on the Japanese quotation families (`「」`, `『』`, `〔〕`,
 * `【】`, `〖〗`) alongside the plain ASCII/typographic ones.
 *
 * [NONE] writes the reading bare (`全校ぜんこう`) for users who only want the
 * kana present, not bracketed.
 *
 * Ids are persisted in `mangajisho_prefs` under
 * [com.du.mangajisho.ocr.OcrEngineManager.KEY_FURIGANA_BRACKETS], so
 * they must stay stable; renaming an [id] silently resets the user's choice
 * to [DEFAULT].
 */
enum class FuriganaBrackets(
    val id: String,
    /** Short human label shown in the settings list. */
    val label: String,
    /** Sample rendered as `label + word + reading + word + close`. */
    val sample: String,
    val open: String,
    val close: String
) {
    PARENTHESES("parentheses", "Parentheses", "(ぜんこう)", "(", ")"),
    SQUARE("square", "Square brackets", "[ぜんこう]", "[", "]"),
    CURLY("curly", "Curly braces", "{ぜんこう}", "{", "}"),
    ANGLE("angle", "Angle brackets", "<ぜんこう>", "<", ">"),
    FULLWIDTH_PARENTHESES("fullwidth_parentheses", "Fullwidth parentheses", "（ぜんこう）", "（", "）"),
    CORNER("corner", "Corner brackets 「」", "「ぜんこう」", "「", "」"),
    DOUBLE_CORNER("double_corner", "Double corner brackets 『』", "『ぜんこう』", "『", "』"),
    TORTOISE("tortoise", "Tortoise shell 〔〕", "〔ぜんこう〕", "〔", "〕"),
    BLACK_LENTICULAR("black_lenticular", "Black lenticular 【】", "【ぜんこう】", "【", "】"),
    WHITE_LENTICULAR("white_lenticular", "White lenticular 〖〗", "〖ぜんこう〗", "〖", "〗"),
    ANGLE_BRACKET("angle_bracket", "Angle brackets 〈〉", "〈ぜんこう〉", "〈", "〉"),
    DOUBLE_ANGLE("double_angle", "Double angle 《》", "《ぜんこう》", "《", "》"),
    NONE("none", "No brackets", "ぜんこう", "", "");

    /** Wraps [reading] in this pair (a no-op for [NONE]). */
    fun wrap(reading: String): String = if (open.isEmpty()) reading else open + reading + close

    companion object {
        val DEFAULT = PARENTHESES

        /** Options in settings order, with [DEFAULT] first. */
        val selectable: List<FuriganaBrackets> = listOf(DEFAULT) + entries.filter { it != DEFAULT }

        /**
         * Resolves a persisted id, falling back to [DEFAULT] for unknown or
         * missing values (including a `null` pref on a fresh install).
         */
        fun fromId(id: String?): FuriganaBrackets =
            entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}