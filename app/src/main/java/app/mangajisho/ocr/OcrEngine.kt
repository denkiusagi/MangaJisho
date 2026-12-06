package app.mangajisho.ocr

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

    /**
     * Whether the engine reported its own output as vertical (top-to-bottom)
     * text, or null when it cannot say. Engines that know should override this
     * so the caller does not have to infer orientation from box shapes, which
     * is only ever a heuristic. Google Lens states it per paragraph.
     */
    val isVerticalText: Boolean? get() = null

    /**
     * Name of the line detection this engine performs internally, or null when
     * it needs the shared [TextDetector] to get line geometry.
     *
     * PP-OCRv6 Manga is a det+rec pipeline, and Google Lens returns per-line
     * geometry in its response, so both detect their own lines and
     * [OcrEngineManager.usesTextDetection] is false for them. Reporting it here
     * lets Settings show detection as built in (and disable the standalone
     * detector picker) instead of implying a separately selected detector runs.
     */
    val builtInDetectorName: String? get() = null

    /** True when the engine detects its own lines (see [builtInDetectorName]). */
    val hasBuiltInDetection: Boolean get() = builtInDetectorName != null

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
 *
 * [Success.furigana] is the furigana-cleanup output when that ran. It is null
 * when detection is off, when the engine had no line geometry to work with, or
 * when the passage contained no furigana at all — in all three cases there is
 * nothing to show/hide, and a host must not offer the toggle.
 */
sealed interface OcrResult {
    data class Success(
        val text: String,
        /** Both display forms of [text] plus the index maps between them. */
        val furigana: FuriganaSentence? = null,
        /**
         * The passage split into blocks (speech balloons / narration boxes),
         * in reading order — the unit a multi-block page is read in. Empty
         * when there is no line geometry to group (whole-image engine, or
         * detection off): [text] is then the only unit there is.
         *
         * Each block carries its own stitched text and per-block furigana, so
         * a host can show one balloon at a time and anchor lookups inside it.
         */
        val blocks: List<OcrBlock> = emptyList()
    ) : OcrResult
    data object DetectionEmpty : OcrResult
    data class EngineEmpty(val engineName: String) : OcrResult
}
