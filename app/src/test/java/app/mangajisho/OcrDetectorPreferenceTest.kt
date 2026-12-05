package app.mangajisho

import app.mangajisho.ocr.OcrEngineManager
import app.mangajisho.ocr.resolveDetectorId
import org.junit.Assert.assertEquals
import org.junit.Test

class OcrDetectorPreferenceTest {
    @Test
    fun absentPreferenceUsesTheRecommendedDetector() {
        assertEquals(
            OcrEngineManager.DETECTOR_PPOCRV5,
            resolveDetectorId(enabled = null, selected = null)
        )
    }

    @Test
    fun explicitOffAndKnownSelectionsAreRespected() {
        assertEquals(
            OcrEngineManager.DETECTOR_NONE,
            resolveDetectorId(enabled = false, selected = OcrEngineManager.DETECTOR_PPOCRV6_MANGA)
        )
        assertEquals(
            OcrEngineManager.DETECTOR_PPOCRV6_MANGA,
            resolveDetectorId(enabled = true, selected = OcrEngineManager.DETECTOR_PPOCRV6_MANGA)
        )
    }

    @Test
    fun invalidStoredDetectorFallsBackToRecommended() {
        assertEquals(
            OcrEngineManager.DETECTOR_PPOCRV5,
            resolveDetectorId(enabled = true, selected = "missing")
        )
    }
}
