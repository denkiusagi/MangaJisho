package com.du.mangajisho

import com.du.mangajisho.ocr.OcrEngineManager
import com.du.mangajisho.ocr.chooseEngineAfterRemoval
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Rules for repairing the OCR selection after a model is deleted.
 *
 * Deleting the selected engine used to leave OCR pointing at weights that no
 * longer exist, so lookups silently produced nothing. These pin the fallback
 * order the user asked for.
 */
class OcrEngineFallbackTest {

    private val manga = OcrEngineManager.ENGINE_MANGA
    private val baberu = OcrEngineManager.ENGINE_BABERU
    private val ppocrv6 = OcrEngineManager.ENGINE_PPOCRV6
    private val lens = OcrEngineManager.ENGINE_LENS

    @Test
    fun `keeps the current engine when it survives`() {
        // Deleting an unrelated model must never move the user's choice.
        assertEquals(baberu, chooseEngineAfterRemoval(baberu, setOf(baberu, ppocrv6, lens)))
        assertEquals(manga, chooseEngineAfterRemoval(manga, setOf(manga, lens)))
    }

    @Test
    fun `falls back to the recommended engine when it is available`() {
        assertEquals(ppocrv6, chooseEngineAfterRemoval(baberu, setOf(manga, ppocrv6, lens)))
    }

    @Test
    fun `prefers the recommended engine over other local engines`() {
        // Baberu was deleted; Manga OCR Lite and PP-OCRv6 are both available.
        // Availability order must not decide it.
        assertEquals(ppocrv6, chooseEngineAfterRemoval(baberu, setOf(manga, ppocrv6)))
    }

    @Test
    fun `keeps lens when lens is still selected and available`() {
        // "Keep the current engine" outranks the recommended tag: deleting an
        // unrelated model must not switch someone over to on-device OCR.
        assertEquals(lens, chooseEngineAfterRemoval(lens, setOf(manga, ppocrv6, lens)))
    }

    @Test
    fun `uses lens when only cloud recognition is left`() {
        assertEquals(lens, chooseEngineAfterRemoval(baberu, setOf(lens)))
    }

    @Test
    fun `falls back to lens when nothing is downloaded`() {
        // No packs at all: only the cloud engine can run.
        assertEquals(lens, chooseEngineAfterRemoval(ppocrv6, setOf(lens)))
    }

    @Test
    fun `never returns an engine that is not available`() {
        val available = setOf(manga, baberu)
        val chosen = chooseEngineAfterRemoval(ppocrv6, available)
        assertEquals(true, chosen in available)
    }

    @Test
    fun `picks a downloaded engine when there is no local engine left to prefer`() {
        // Lens is available but PP-OCRv6 is not, and Manga OCR Lite is: prefer the
        // local model over the cloud one.
        assertEquals(manga, chooseEngineAfterRemoval(baberu, setOf(manga)))
    }
}