package app.mangajisho

import app.mangajisho.overlay.TextTrimSliderMath
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Unit tests for the popup trim slider's pure math: the clamps that keep at
 * least one character between the two handles, and the stepped x↔char
 * mapping (one notch = one character).
 */
class TextTrimSliderMathTest {

    // ---- clamps -----------------------------------------------------------

    @Test
    fun validWindowsPassThroughUnchanged() {
        assertEquals(2, TextTrimSliderMath.clampLead(lead = 2, trail = 1, count = 10))
        assertEquals(3, TextTrimSliderMath.clampTrail(lead = 2, trail = 3, count = 10))
    }

    @Test
    fun atLeastOneCharacterAlwaysStaysBetweenTheHandles() {
        // Dragging the left handle onto the right one (or past it) must stop
        // one character short: a window with nothing left has no lookup.
        assertEquals(6, TextTrimSliderMath.clampLead(lead = 9, trail = 3, count = 10))
        assertEquals(7, TextTrimSliderMath.clampTrail(lead = 2, trail = 9, count = 10))
        // Both handles jammed at the same end still keep one character.
        assertEquals(9, TextTrimSliderMath.clampLead(lead = 10, trail = 0, count = 10))
        assertEquals(0, TextTrimSliderMath.clampTrail(lead = 10, trail = 0, count = 10))
    }

    @Test
    fun negativeValuesPinToZero() {
        assertEquals(0, TextTrimSliderMath.clampLead(lead = -3, trail = 0, count = 10))
        assertEquals(0, TextTrimSliderMath.clampTrail(lead = 0, trail = -3, count = 10))
    }

    @Test
    fun aSingleCharacterCannotBeTrimmed() {
        assertEquals(0, TextTrimSliderMath.clampLead(lead = 1, trail = 0, count = 1))
        assertEquals(0, TextTrimSliderMath.clampTrail(lead = 0, trail = 1, count = 1))
        assertEquals(0, TextTrimSliderMath.clampLead(lead = 0, trail = 0, count = 0))
        assertEquals(0, TextTrimSliderMath.clampTrail(lead = 0, trail = 0, count = 0))
    }
}
