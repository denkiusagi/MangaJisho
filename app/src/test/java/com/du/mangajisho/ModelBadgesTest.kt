package com.du.mangajisho

import com.du.mangajisho.ocr.ModelBadge
import com.du.mangajisho.ocr.ModelBadgeTone
import com.du.mangajisho.ocr.ModelBadges
import com.du.mangajisho.ocr.ModelRole
import com.du.mangajisho.ocr.OcrEngineManager
import com.du.mangajisho.ocr.OcrEngineManager.Companion.DETECTOR_PPOCRV5
import com.du.mangajisho.ocr.OcrEngineManager.Companion.ENGINE_BABERU
import com.du.mangajisho.ocr.OcrEngineManager.Companion.ENGINE_HAYAI
import com.du.mangajisho.ocr.OcrEngineManager.Companion.ENGINE_LENS
import com.du.mangajisho.ocr.OcrEngineManager.Companion.ENGINE_MANGA
import com.du.mangajisho.ocr.OcrEngineManager.Companion.ENGINE_PPOCRV6
import com.du.mangajisho.ocr.chooseDetectorAfterRemoval
import com.du.mangajisho.ocr.chooseEngineAfterRemoval
import com.du.mangajisho.ocr.models.ModelCatalogue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the badge vocabulary and the per-model badge lists.
 *
 * These are plain strings in a map, which is exactly the kind of thing that
 * rots silently: nothing fails if a model loses its "Recommended" badge or picks
 * up a wrong one, the row just quietly says something else. They are also the
 * only description of a model a user gets before downloading ~100 MB, so the
 * mapping is asserted exactly rather than loosely.
 */
class ModelBadgesTest {

    private fun labels(role: ModelRole, id: String) =
    ModelBadges.badgesFor(role, id).map { it.label }

private fun labels(id: String) = labels(ModelRole.RECOGNITION, id)

    @Test
    fun recognitionBadgesAreExactlyAsSpecified() {
        assertEquals(
            listOf("Online", "Recommended"),
            labels(ModelRole.RECOGNITION, OcrEngineManager.ENGINE_LENS)
        )
        assertEquals(listOf("Local", "Fast"), labels(ModelRole.RECOGNITION, OcrEngineManager.ENGINE_MANGA))
        assertEquals(listOf("Local", "Heavy"), labels(ModelRole.RECOGNITION, OcrEngineManager.ENGINE_BABERU))
        // Heavy *and* Recommended on purpose: it is simultaneously the most
        // accurate recogniser here and the slowest of the local ones.
        assertEquals(
            listOf("Local", "Heavy", "Recommended"),
            labels(ModelRole.RECOGNITION, OcrEngineManager.ENGINE_HAYAI)
        )
        assertEquals(listOf("Local"), labels(ModelRole.RECOGNITION, OcrEngineManager.ENGINE_PPOCRV6))
    }

    @Test
    fun detectionBadgesAreExactlyAsSpecified() {
        assertEquals(listOf("Local"), labels(ModelRole.DETECTION, OcrEngineManager.DETECTOR_PPOCRV5))
        assertEquals(
            listOf("Local", "Recommended"),
            labels(ModelRole.DETECTION, OcrEngineManager.DETECTOR_PPOCRV6_MANGA)
        )
    }

    /**
     * One pack, two roles, two different badge lists — which is why the API is
     * role-keyed. A single id-keyed map had both entries under the same
     * `ppocrv6_manga` key, so one silently overwrote the other and the
     * recognition row rendered the detector's badges.
     */
    @Test
    fun ppocrv6IsBadgedPerRoleNotOncePerPack() {
        val id = OcrEngineManager.ENGINE_PPOCRV6
        assertEquals(id, OcrEngineManager.DETECTOR_PPOCRV6_MANGA)
        assertEquals(listOf("Local"), labels(ModelRole.RECOGNITION, id))
        assertEquals(
            listOf("Local", "Recommended"),
            labels(ModelRole.DETECTION, OcrEngineManager.DETECTOR_PPOCRV6_MANGA)
        )
    }

    /** Every model in either picker has a badge list — no blank rows. */
    @Test
    fun everyKnownModelIsTagged() {
        for (id in allEngineIds()) {
            assertTrue("no badges for $id", labels(ModelRole.RECOGNITION, id).isNotEmpty())
        }
        for (id in allDetectorIds()) {
            assertTrue("no badges for $id", labels(ModelRole.DETECTION, id).isNotEmpty())
        }
        // Every model we can select is badged in the picker(s) it appears in, and
        // every downloadable pack is selectable somewhere. A pack in neither
        // picker is weights the user can download but never use; a model with no
        // badges is a row with no description at all.
        for ((id, roles) in expectedRolesByModel) {
            val hasPack = ModelCatalogue.pack(id) != null
            assertTrue(
                "$id is neither a catalogue pack nor the cloud engine",
                hasPack || id == OcrEngineManager.ENGINE_LENS
            )
            for (role in roles) {
                assertTrue(
                    "no $role badges for $id",
                    ModelBadges.badgesFor(role, id).isNotEmpty()
                )
            }
        }
        assertEquals(
            ModelCatalogue.packs.map { it.id }.toSet(),
            expectedRolesByModel.keys.filter { it != OcrEngineManager.ENGINE_LENS }.toSet()
        )
    }

    /**
     * Which picker(s) each model is offered in. `ppocrv6_manga` is the only one in
     * both; `ppocrv5` is detection-only and has no recogniser; Lens is the only
     * model with no pack at all.
     */
    private val expectedRolesByModel = mapOf(
        OcrEngineManager.ENGINE_LENS to listOf(ModelRole.RECOGNITION),
        OcrEngineManager.ENGINE_MANGA to listOf(ModelRole.RECOGNITION),
        OcrEngineManager.ENGINE_BABERU to listOf(ModelRole.RECOGNITION),
        OcrEngineManager.ENGINE_PPOCRV6 to listOf(ModelRole.RECOGNITION, ModelRole.DETECTION),
        OcrEngineManager.ENGINE_HAYAI to listOf(ModelRole.RECOGNITION),
        OcrEngineManager.DETECTOR_PPOCRV5 to listOf(ModelRole.DETECTION),
    )

    /** An unrecognised id must not crash the row; it simply has no badges. */
    @Test
    fun unknownModelHasNoBadges() {
        assertEquals(emptyList<ModelBadge>(), ModelBadges.badgesFor(ModelRole.RECOGNITION, "nope"))
        assertEquals(emptyList<ModelBadge>(), ModelBadges.badgesFor(ModelRole.DETECTION, "nope"))
    }

    /**
     * Exactly one of Local/Online per model, and it must agree with whether the
     * model actually has downloadable weights. A cloud engine with a "Local" badge
     * would be a straight lie about where the image is sent.
     */
    @Test
    fun localityBadgeAgreesWithWhetherTheModelHasWeights() {
        val rows = allEngineIds().map { ModelRole.RECOGNITION to it } +
                allDetectorIds().map { ModelRole.DETECTION to it }
        for ((role, id) in rows) {
            val labels = labels(role, id)
            val local = "Local" in labels
            val online = "Online" in labels
            assertTrue("$id must be exactly one of Local/Online, got $labels", local xor online)
            assertEquals("$id", local, ModelCatalogue.pack(id) != null)
        }
    }

    /**
     * "Recommended" is only meaningful in a fallback order, so the badge and the
     * list the app actually switches to when a model is deleted must be the same
     * set. These were separate hardcoded `if` expressions once.
     */
    @Test
    fun recommendedBadgeMatchesTheFallbackList() {
        val recommended = ModelBadges.recommendedEngines.toSet()
        for (id in allEngineIds()) {
            val badged = "Recommended" in labels(ModelRole.RECOGNITION, id)
            assertEquals("$id badge vs recommendedEngines", badged, id in recommended)
        }
        val detector = ModelBadges.RECOMMENDED_DETECTOR
        assertTrue(detector, "Recommended" in labels(ModelRole.DETECTION, detector))
        // The detector fallback must actually resolve to the badged detector.
        assertEquals(
            detector,
            chooseDetectorAfterRemoval(detector) { it == detector }
        )
    }

    @Test
    fun engineFallbackPrefersTheRecommendedOrder() {
        val baberu = OcrEngineManager.ENGINE_BABERU
        val lens = OcrEngineManager.ENGINE_LENS
        // Nothing is badged "Recommended" but Baberu is available -> Baberu wins,
        // not whichever engine happens to be first in the set.
        assertEquals(baberu, chooseEngineAfterRemoval("deleted", setOf(baberu, lens)))
        // Only Lens survives -> Lens.
        assertEquals(lens, chooseEngineAfterRemoval("deleted", setOf(lens)))
        // A surviving engine that is not recommended still wins: deleting an
        // unrelated model must never move the user's choice.
        assertEquals(
            OcrEngineManager.ENGINE_HAYAI,
            chooseEngineAfterRemoval(
                OcrEngineManager.ENGINE_HAYAI,
                setOf(OcrEngineManager.ENGINE_HAYAI, baberu)
            )
        )
        // Nothing left at all -> Lens, which needs no weights.
        assertEquals(lens, chooseEngineAfterRemoval("deleted", emptySet()))
    }

    /**
     * `available` arrives in `engines()` order and Lens is always in it, so with
     * Lens moved to the top a naive `available.first()` returned the cloud engine
     * in almost every case. Deleting an engine must not cost the user their
     * offline OCR.
     */
    @Test
    fun aLocalEngineAlwaysBeatsTheCloudFallback() {
        val ppocrv6 = OcrEngineManager.ENGINE_PPOCRV6
        val lens = OcrEngineManager.ENGINE_LENS
        assertEquals(
            "Lens is first in the list but PP-OCRv6 is local, so PP-OCRv6 wins",
            ppocrv6,
            chooseEngineAfterRemoval("deleted", setOf(lens, ppocrv6))
        )
        // Same when the local model is the heaviest one.
        assertEquals(
            OcrEngineManager.ENGINE_HAYAI,
            chooseEngineAfterRemoval("deleted", setOf(lens, OcrEngineManager.ENGINE_HAYAI))
        )
        // With no local weights at all, Lens is the only honest answer.
        assertEquals(lens, chooseEngineAfterRemoval("deleted", setOf(lens)))
    }

    @Test
    fun recognitionOrderPutsLensFirstAndPpocrv6Last() {
        assertEquals(
            listOf(
                OcrEngineManager.ENGINE_LENS,
                OcrEngineManager.ENGINE_MANGA,
                OcrEngineManager.ENGINE_BABERU,
                OcrEngineManager.ENGINE_HAYAI,
                OcrEngineManager.ENGINE_PPOCRV6,
            ),
            ModelBadges.recognitionOrder
        )
        assertEquals(allEngineIds().toSet(), ModelBadges.recognitionOrder.toSet())
    }

    /**
     * Fast/Heavy are the two ends of one axis (cost), so exactly one model should
     * carry Fast and the two biggest local downloads should carry Heavy.
     *
     * An earlier version of this file asserted Heavy was never also Recommended,
     * which read as a tidy rule and is not one: Hayai is genuinely both, and that
     * pair of chips is the point. What is worth pinning is that the *set* is
     * deliberate, not that it avoids an awkward-looking combination.
     */
    @Test
    fun fastAndHeavyAreEachClaimedByTheRightModels() {
        val fast = allEngineIds().filter { "Fast" in labels(ModelRole.RECOGNITION, it) }
        assertEquals(listOf(OcrEngineManager.ENGINE_MANGA), fast)

        val heavy = allEngineIds().filter { "Heavy" in labels(ModelRole.RECOGNITION, it) }
        assertEquals(
            listOf(OcrEngineManager.ENGINE_BABERU, OcrEngineManager.ENGINE_HAYAI),
            heavy
        )

        // No model is both, or neither: every local engine is placed on the axis.
        for (id in allEngineIds()) {
            val labels = labels(ModelRole.RECOGNITION, id)
            assertFalse("$id is both Fast and Heavy", "Fast" in labels && "Heavy" in labels)
        }
    }

    @Test
    fun toneIsCarriedThroughForEveryBadge() {
        for (badge in ModelBadge.entries) {
            assertTrue(badge.label.isNotBlank())
        }
        assertEquals(ModelBadgeTone.EMPHASIS, ModelBadge.RECOMMENDED.tone)
        assertEquals(ModelBadgeTone.CAUTION, ModelBadge.HEAVY.tone)
        assertEquals(ModelBadgeTone.NEUTRAL, ModelBadge.LOCAL.tone)
        assertEquals(ModelBadgeTone.NEUTRAL, ModelBadge.ONLINE.tone)
        assertEquals(ModelBadgeTone.NEUTRAL, ModelBadge.FAST.tone)
    }

    @Test
    fun ppocrv6PackSatisfiesBothRoles() {
        // One pack, two rows (engine + detector), so it must be badged as both.
        val id = OcrEngineManager.ENGINE_PPOCRV6
        assertEquals(OcrEngineManager.DETECTOR_PPOCRV6_MANGA, id)
        assertEquals(ModelBadges.RECOMMENDED_DETECTOR, id)
        assertFalse("Online badge on a local pack", "Online" in labels(id))
    }
}

/** Every recognition model id, independent of display order. */
private fun allEngineIds(): List<String> = listOf(
    OcrEngineManager.ENGINE_LENS,
    OcrEngineManager.ENGINE_MANGA,
    OcrEngineManager.ENGINE_BABERU,
    OcrEngineManager.ENGINE_PPOCRV6,
    OcrEngineManager.ENGINE_HAYAI,
)

private fun allDetectorIds(): List<String> = listOf(
    OcrEngineManager.DETECTOR_PPOCRV5,
    OcrEngineManager.DETECTOR_PPOCRV6_MANGA,
)