package com.du.mangajisho.ocr

/**
 * Pure-JVM decode helpers for [Ppocrv6MangaOcrEngine], ported from the model
 * card's reference `examples/onnx_openvino.py` of `Kellenok/PP-OCRv6_manga`.
 *
 * The recognizer is a CTC model: the vocabulary is `blank` (index 0) followed by
 * the 18,708 symbols of `ppocrv6_dict.txt`, then a single space. Greedy CTC
 * decoding drops blanks and collapses runs of the same index. Kept free of
 * Android/ONNX types so it is unit-testable.
 */
object Ppocrv6Decode {

    /** CTC blank class, always index 0. */
    const val BLANK_INDEX = 0

    /**
     * Builds the recognizer vocabulary from the raw dictionary lines:
     * `["blank"] + lines + [" "]` (the trailing space class, exactly like the
     * reference script).
     */
    fun buildVocab(dictLines: List<String>): List<String> {
        val vocab = ArrayList<String>(dictLines.size + 2)
        vocab.add("blank")
        for (line in dictLines) vocab.add(line.trimEnd('\r'))
        vocab.add(" ")
        return vocab
    }

    /**
     * Greedy CTC decode of a `[seqLen, vocabSize]` logits row-major block into
     * text. Blanks ([BLANK_INDEX]) are skipped and consecutive duplicate indices
     * collapse to one emission; indices outside [vocab] are dropped.
     */
    fun ctcGreedyDecode(
        logits: FloatArray,
        seqLen: Int,
        vocabSize: Int,
        vocab: List<String>
    ): String {
        if (seqLen <= 0 || vocabSize <= 0) return ""
        val sb = StringBuilder(seqLen)
        var previous = BLANK_INDEX
        for (t in 0 until seqLen) {
            val base = t * vocabSize
            if (base < 0 || base + vocabSize > logits.size) break
            var best = 0
            var bestValue = Float.NEGATIVE_INFINITY
            for (v in 0 until vocabSize) {
                val value = logits[base + v]
                if (value > bestValue) {
                    bestValue = value
                    best = v
                }
            }
            if (best != BLANK_INDEX && best != previous && best in vocab.indices) {
                sb.append(vocab[best])
            }
            previous = best
        }
        return sb.toString()
    }
}
