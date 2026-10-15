package com.du.mangajisho.ocr

import com.du.mangajisho.ocr.OcrEngineManager.Companion.DETECTOR_PPOCRV5
import com.du.mangajisho.ocr.OcrEngineManager.Companion.DETECTOR_PPOCRV6_MANGA
import com.du.mangajisho.ocr.OcrEngineManager.Companion.ENGINE_BABERU
import com.du.mangajisho.ocr.OcrEngineManager.Companion.ENGINE_HAYAI
import com.du.mangajisho.ocr.OcrEngineManager.Companion.ENGINE_LENS
import com.du.mangajisho.ocr.OcrEngineManager.Companion.ENGINE_MANGA
import com.du.mangajisho.ocr.OcrEngineManager.Companion.ENGINE_PPOCRV6

/**
 * How much attention a badge deserves, independent of colour.
 *
 * Kept separate from the UI's [TagStyle] so this file stays free of Compose: the
 * badge vocabulary and the per-model mapping are plain data, which is what lets
 * [ModelBadgesTest] pin them on the JVM. The settings screen maps a tone onto a
 * colour once, in `toneToTagStyle`.
 */
enum class ModelBadgeTone { NEUTRAL, EMPHASIS, CAUTION }

/**
 * The few things a model picker needs to say about a model.
 *
 * [LOCAL] and [ONLINE] say where the work happens (the only functional
 * difference: cloud engines have no downloadable pack and no offline mode), so
 * exactly one of the pair is shown per model. [RECOMMENDED] is our pick of
 * default. [HEAVY] and [FAST] are the size/speed trade-off in both directions —
 * the local engines span nearly three orders of magnitude in download size and
 * about 20x in latency, so a single "recommended" row would hide the whole
 * choice.
 *
 * [HEAVY] and [RECOMMENDED] are deliberately not exclusive: Hayai is both, and
 * that combination is the honest summary of it — the most accurate recogniser
 * here, and the slowest and one of the two largest downloads.
 */
enum class ModelBadge(val label: String, val tone: ModelBadgeTone) {
    LOCAL("Local", ModelBadgeTone.NEUTRAL),
    ONLINE("Online", ModelBadgeTone.NEUTRAL),
    FAST("Fast", ModelBadgeTone.NEUTRAL),
    HEAVY("Heavy", ModelBadgeTone.CAUTION),
    RECOMMENDED("Recommended", ModelBadgeTone.EMPHASIS),
}

/**
 * Which picker a row is in.
 *
 * Needed because `ppocrv6_manga` is one pack serving **two** roles — it is both a
 * recogniser and a detector — and the id string is identical in both, so a single
 * id-keyed map silently collapsed the two into whichever entry came last. It is
 * also genuinely right for them to differ: as a detector it is the one worth
 * recommending, while as a recogniser it is one option among several.
 */
enum class ModelRole { RECOGNITION, DETECTION }

/**
 * Presentation metadata for the OCR model pickers.
 *
 * This is deliberately **not** in the settings screen. Two things used to live
 * there as one-off `if` expressions: the badge list (a placeholder `Temp` plus a
 * hardcoded `recommended = engine.id == ENGINE_PPOCRV6`) and the row order. Both
 * are now derived from here, so the badge a model shows and the model the app
 * actually falls back to can no longer disagree — which matters because
 * [chooseEngineAfterRemoval] and the picker read the same recommendation.
 */
object ModelBadges {

    private val recognition: Map<String, List<ModelBadge>> = mapOf(
        ENGINE_LENS to listOf(ModelBadge.ONLINE, ModelBadge.RECOMMENDED),
        ENGINE_MANGA to listOf(ModelBadge.LOCAL, ModelBadge.FAST),
        ENGINE_BABERU to listOf(ModelBadge.LOCAL, ModelBadge.HEAVY),
        ENGINE_HAYAI to listOf(ModelBadge.LOCAL, ModelBadge.HEAVY, ModelBadge.RECOMMENDED),
        ENGINE_PPOCRV6 to listOf(ModelBadge.LOCAL),
    )

    private val detection: Map<String, List<ModelBadge>> = mapOf(
        DETECTOR_PPOCRV5 to listOf(ModelBadge.LOCAL),
        DETECTOR_PPOCRV6_MANGA to listOf(ModelBadge.LOCAL, ModelBadge.RECOMMENDED),
    )

    /**
     * Order of the recognition picker.
     *
     * Lens leads because it is the one model that needs no download, no storage
     * and no warm-up, so on a fresh install it is the only row you can use
     * immediately. The local engines follow in the order they are worth reading
     * about — speed first, then accuracy — and PP-OCRv6 Manga goes last because
     * it is the odd one out: a det+rec pipeline rather than a single recogniser,
     * so it is chosen for being tiny rather than for being fast or accurate.
     *
     * The settings screen still hoists installed packs above missing ones with a
     * *stable* sort, so this order is preserved within each group.
     */
    val recognitionOrder: List<String> = listOf(
        ENGINE_LENS,
        ENGINE_MANGA,
        ENGINE_BABERU,
        ENGINE_HAYAI,
        ENGINE_PPOCRV6,
    )

    /**
     * Recognition engines we recommend, most-preferred first. Kept in line with
     * [recognition]: every id here carries [ModelBadge.RECOMMENDED] there.
     *
     * Read by [chooseEngineAfterRemoval], so deleting the selected engine cannot
     * quietly land on a model the picker does not call recommended.
     */
    val recommendedEngines: List<String> = listOf(ENGINE_HAYAI, ENGINE_LENS)

    /** The recommended detector, used the same way by [chooseDetectorAfterRemoval]. */
    const val RECOMMENDED_DETECTOR: String = DETECTOR_PPOCRV6_MANGA

    /** Badges for [id] in [role]; empty for anything unrecognised. */
    fun badgesFor(role: ModelRole, id: String): List<ModelBadge> = when (role) {
        ModelRole.RECOGNITION -> recognition[id]
        ModelRole.DETECTION -> detection[id]
    }.orEmpty()
}