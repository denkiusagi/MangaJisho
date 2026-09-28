package com.du.mangajisho.ocr

/**
 * Pure-JVM decode helpers for [BaberuOcrEngine], ported from the reference
 * `onnx_infer.py` (greedy + repetition penalty 1.2 + symbol-aware
 * content-run cap). Kept free of Android/ONNX types so it is unit-testable.
 */
object BaberuDecode {
    const val BOS_TOKEN_ID = 1
    const val EOS_TOKEN_ID = 2
    const val MAX_NEW_TOKENS = 128
    const val REPETITION_PENALTY = 1.2f
    const val MAX_CONTENT_RUN = 12

    /** Chars excluded from the content-run cap even though they are L/N. */
    private val RUN_CAP_EXCLUSIONS = setOf('ー', 'ｰ', '〜', '~')

    /**
     * Content ids are single characters whose Unicode category starts with L
     * (letter) or N (number) — the set whose runs the cap applies to.
     */
    fun isContentChar(ch: String): Boolean {
        if (ch.length != 1) return false
        val c = ch[0]
        if (c in RUN_CAP_EXCLUSIONS) return false
        return Character.isLetterOrDigit(c)
    }

    /**
     * Penalizes ids already present in [seenTokenIds]: negative logits are
     * multiplied by [penalty], non-negative ones divided by it.
     */
    fun applyRepetitionPenalty(
        logits: FloatArray,
        seenTokenIds: Set<Int>,
        penalty: Float = REPETITION_PENALTY
    ) {
        if (penalty == 1.0f) return
        for (tid in seenTokenIds) {
            if (tid !in logits.indices) continue
            val s = logits[tid]
            logits[tid] = if (s < 0) s * penalty else s / penalty
        }
    }

    /**
     * Caps runs of the same content token at [maxRun]: when the trailing run
     * of [lastToken] in [generatedTokenIds] reaches [maxRun] and [lastToken]
     * is a content id, its logit is set to -infinity so decoding must pick
     * something else (prevents repetition loops).
     */
    fun capContentRun(
        logits: FloatArray,
        generatedTokenIds: List<Int>,
        contentIds: BooleanArray,
        maxRun: Int = MAX_CONTENT_RUN
    ) {
        if (maxRun <= 0 || generatedTokenIds.isEmpty()) return
        val last = generatedTokenIds.last()
        if (last !in contentIds.indices || !contentIds[last]) return
        var run = 0
        for (i in generatedTokenIds.indices.reversed()) {
            if (generatedTokenIds[i] == last) run++ else break
        }
        if (run >= maxRun && last in logits.indices) {
            logits[last] = Float.NEGATIVE_INFINITY
        }
    }

    fun argmax(logits: FloatArray): Int {
        var best = 0
        var bestValue = Float.NEGATIVE_INFINITY
        for (i in logits.indices) {
            val v = logits[i]
            if (v > bestValue) {
                bestValue = v
                best = i
            }
        }
        return best
    }

    /**
     * Maps token ids to text. Ids 0..3 are special (pad/bos/eos/unk) and
     * skipped; id >= 4 indexes [charset] at id - 4.
     */
    fun decodeIds(tokenIds: List<Int>, charset: List<String>): String {
        val out = StringBuilder(tokenIds.size * 2)
        for (id in tokenIds) {
            val index = id - 4
            if (index in charset.indices) out.append(charset[index])
        }
        return out.toString()
    }
}
