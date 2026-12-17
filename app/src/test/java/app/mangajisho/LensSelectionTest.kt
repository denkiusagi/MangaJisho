package app.mangajisho

import app.mangajisho.ui.ocr.isSelectableLensRatio
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which intrinsic zoom ratios earn a lens chip. The regression values are
 * the Samsung A54's real cameras: its second "front" id is the same
 * 3.72mm lens on a smaller sensor (4.61×3.17mm active array vs the real
 * selfie's 5.22×3.92mm), which CameraX's angle-of-view math reports as
 * ≈0.894 — a hidden duplicate no system camera app offers, and exactly
 * what the FOV band must reject.
 *
 * (For reference: the A54's back ultrawide reports 0.733 by the same AOV
 * division — main 85.3° ÷ ultrawide 116.3° — while Samsung's own app
 * labels it 0.5× from the marketing spec FOV with tan-projection math.
 * Both describe the same lens; the chip shows the HAL-derived number.)
 */
class LensSelectionTest {

    @Test
    fun defaultAndGenuineChoicesAreSelectable() {
        assertTrue(isSelectableLensRatio(1.0f))
        assertTrue(isSelectableLensRatio(0.733f)) // A54 back ultrawide
        assertTrue(isSelectableLensRatio(0.5f))
        assertTrue(isSelectableLensRatio(0.85f)) // boundary: meaningfully wide
        assertTrue(isSelectableLensRatio(1.15f)) // boundary: meaningfully long
        assertTrue(isSelectableLensRatio(2.0f))
        assertTrue(isSelectableLensRatio(5.0f))
    }

    @Test
    fun nearDefaultDuplicatesAreNotChoices() {
        // The A54's hidden second front camera.
        assertFalse(isSelectableLensRatio(0.894f))
        // The whole duplicate band around the default FOV. (1.05f itself
        // is 1.04999… as a float and falls INSIDE the default band — the
        // band edges are float comparisons, so the test uses values that
        // sit clearly past them.)
        assertFalse(isSelectableLensRatio(0.86f))
        assertFalse(isSelectableLensRatio(0.9f))
        assertFalse(isSelectableLensRatio(0.95f))
        assertFalse(isSelectableLensRatio(1.06f))
        assertFalse(isSelectableLensRatio(1.14f))
    }

    @Test
    fun nearOneCamerasMergeOntoTheDefaultChip() {
        // A camera within ±0.05 of 1.0 reads as the default's FOV and stays
        // selectable so it can be deduped onto the same "1×" chip.
        assertTrue(isSelectableLensRatio(0.99f))
        assertTrue(isSelectableLensRatio(1.04f))
    }
}
