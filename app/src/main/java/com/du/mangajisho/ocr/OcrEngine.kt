package com.du.mangajisho.ocr

import android.graphics.Bitmap

/**
 * Common interface for the bundled on-device OCR engines. The user picks the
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

    fun close()
}
