package com.du.mangajisho.ocr

import android.graphics.Bitmap

/**
 * Common interface for the OCR engines. The user picks the
 * active engine in Settings → OCR; [OcrEngineManager] owns the instances.
 */
interface OcrEngine {
    /** Stable id persisted in prefs (see [OcrEngineManager]). */
    val id: String

    /** Display name for the Settings → OCR selector. */
    val displayName: String

    /** One-line description for the Settings → OCR selector. */
    val shortDescription: String

    /** True once the models are loaded and ready to recognize text. */
    val isReady: Boolean

    /** Ensures the models are loaded. Safe to call repeatedly. */
    suspend fun ensureInitialized()

    /** Recognizes text in [image]. Runs on a background dispatcher. */
    suspend fun recognizeText(image: Bitmap): String

    /**
     * Recognizes [image] as individual lines with their boxes, for engines that
     * detect their own lines (e.g. the PP-OCRv6 manga det+rec pipeline). Returns
     * null for whole-image engines, so callers fall back to [recognizeText].
     */
    suspend fun recognizeLines(image: Bitmap): List<OcrLine>? = null

    fun close()
}

/**
 * Outcome of an OCR request. Distinguishes success from the two distinct
 * "nothing to recognize" sources so callers can tell the user which model came
 * up empty instead of showing an ambiguous "no text" message:
 *
 * - [DetectionEmpty]: the PP-OCRv5 line detector ran and found no text lines.
 * - [EngineEmpty]: the OCR engine itself returned nothing (whole-image, or
 *   every detected line was blank). [engineName] names the engine so the
 *   message can attribute the miss (e.g. "Google Lens found no text").
 */
sealed interface OcrResult {
    data class Success(val text: String) : OcrResult
    data object DetectionEmpty : OcrResult
    data class EngineEmpty(val engineName: String) : OcrResult
}
