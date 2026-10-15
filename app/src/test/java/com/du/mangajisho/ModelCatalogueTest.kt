package com.du.mangajisho

import com.du.mangajisho.ocr.models.ModelCatalogue
import com.du.mangajisho.ocr.models.ModelSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the OCR model catalogue: every entry must be downloadable, uniquely
 * identified, and point at a pinned upstream revision. These fields are the only
 * thing standing between a bad URL or a truncated hash and a broken model at
 * runtime, so they are pinned by tests rather than by convention.
 */
class ModelCatalogueTest {

    @Test
    fun `every spec has a well-formed https url`() {
        for (spec in ModelCatalogue.allSpecs) {
            assertTrue(
                "${spec.id} url must be https: ${spec.url}",
                spec.url.startsWith("https://")
            )
            assertTrue("${spec.id} url must not be empty", spec.url.length > "https://".length)
        }
    }

    @Test
    fun `every url is pinned to an immutable revision`() {
        // A branch (main/master) can be re-pointed at a different export, which
        // would silently change the bytes under a pinned hash.
        val pinned = ModelCatalogue.allSpecs.filter { it.url.contains("huggingface.co") }
        assertTrue("expected HF-sourced specs", pinned.isNotEmpty())
        for (spec in pinned) {
            assertTrue(
                "${spec.id} must not track a branch: ${spec.url}",
                !spec.url.contains("/resolve/main/") && !spec.url.contains("/resolve/master/")
            )
        }
    }

    @Test
    fun `every sha256 is 64 lowercase hex chars`() {
        for (spec in ModelCatalogue.allSpecs) {
            assertEquals("${spec.id} sha256 length", 64, spec.sha256.length)
            assertTrue(
                "${spec.id} sha256 must be lowercase hex: ${spec.sha256}",
                spec.sha256.all { it in '0'..'9' || it in 'a'..'f' }
            )
        }
    }

    @Test
    fun `spec ids are unique across all packs`() {
        val all = ModelCatalogue.packs.flatMap { it.specs }
        assertEquals(
            "duplicate spec ids",
            all.size,
            all.map { it.id }.distinct().size
        )
        // allSpecs dedupes the PP-OCRv6 detector, which the engine and the
        // standalone detector share.
        assertEquals(all.distinctBy { it.id }.size, ModelCatalogue.allSpecs.size)
    }

    @Test
    fun `pack ids are unique`() {
        val ids = ModelCatalogue.packs.map { it.id }
        assertEquals(ids.size, ids.distinct().size)
    }

    @Test
    fun `every pack size equals the sum of its specs`() {
        for (pack in ModelCatalogue.packs) {
            assertEquals(pack.id, pack.specs.sumOf { it.sizeBytes }, pack.sizeBytes)
            assertTrue("${pack.id} must not be empty", pack.specs.isNotEmpty())
        }
    }

    @Test
    fun `asset paths use the packed model source set and exist in the catalogue`() {
        for (spec in ModelCatalogue.allSpecs) {
            assertTrue(
                "${spec.id} asset path must be under the bundled model dirs",
                spec.assetPath.startsWith("ocr_") && '/' in spec.assetPath
            )
        }
    }

    @Test
    fun `file names are unique within a pack`() {
        for (pack in ModelCatalogue.packs) {
            val names = pack.specs.map { it.fileName }
            assertEquals("${pack.id} file names", names.size, names.distinct().size)
        }
    }

    @Test
    fun `ppocrv6 manga pack carries the fp32 detector not the broken fp16`() {
        val pack = ModelCatalogue.PPOCRV6_MANGA
        val det = pack.specs.first { it.id == "ppocrv6_detector" }
        assertEquals("manga_det_v0.2.onnx", det.fileName)
        assertTrue("must not reference the fp16 export", !det.url.contains("_fp16"))
        assertTrue("must be the native upstream fp32 export",
            det.sha256 == "d132078c46e292b226fb5a2ca52a7612ad319262dfdf493e7d8e3be435295978")
    }

    @Test
    fun `baberu is pinned before the upstream v1_1 decoder retrain`() {
        // v1.1 replaced decoder_step_int8.onnx with a different graph; this app's
        // I/O names were validated against v1.0.
        val step = ModelCatalogue.BABERU.specs.first { it.id == "baberu_step" }
        assertTrue(
            "baberu must not point at the v1.1 retrain",
            !step.url.contains("cc74c99765dc5f089d12a8f2e11692bb029a4391")
        )
        assertEquals(33_929_034L, step.sizeBytes)
    }

    @Test
    fun `known sizes match the verified upstream artifacts`() {
        // Byte sizes double as a cheap integrity check at install time.
        val expected = mapOf(
            "manga_ocr_encoder" to 8_454_520L,
            "manga_ocr_decoder" to 12_806_008L,
            "baberu_vision" to 52_293_486L,
            "baberu_prefill" to 35_133_596L,
            "baberu_step" to 33_929_034L,
            "ppocrv6_detector" to 1_816_954L,
            "ppocrv6_recognizer" to 10_632_516L,
            "ppocrv5_detector" to 4_819_576L,
            "hayai_encoder" to 44_375_232L,
            "hayai_prefill" to 28_680_656L,
            "hayai_decode" to 28_244_048L,
            "hayai_position_base" to 786_560L,
            "hayai_tokenizer" to 1_247_253L
        )
        for ((id, size) in expected) {
            val spec: ModelSpec = ModelCatalogue.spec(id) ?: error("missing spec $id")
            assertEquals(id, size, spec.sizeBytes)
        }
    }

    @Test
    fun `hayai uses the standard dynamic quant tier, not the weight-only one`() {
        // The repo also ships wi4 / wi8_afp32 tiers produced by a custom quantiser;
        // only dynamic_wi4 / dynamic_wi8 are ordinary dynamic quant, which is what
        // LiteRT actually has kernels for.
        val pack = ModelCatalogue.HAYAI
        assertEquals("hayai", pack.id)
        for (spec in pack.specs) {
            assertTrue(
                "${spec.id} must come from the dynamic_wi4 tier: ${spec.url}",
                spec.url.contains("/litert_exports/dynamic_wi4/")
            )
            assertTrue(
                "${spec.id} must not reference a weight-only tier: ${spec.url}",
                !spec.url.contains("/wi4/") && !spec.url.contains("/wi8_afp32/")
            )
        }
        // The encoder needs its position grid and a vocabulary to produce text at all.
        assertTrue(pack.specs.any { it.id == "hayai_position_base" })
        assertTrue(pack.specs.any { it.id == "hayai_tokenizer" })
    }

    @Test
    fun `pack lookup works by id and unknown ids are null`() {
        for (pack in ModelCatalogue.packs) {
            assertEquals(pack.id, ModelCatalogue.pack(pack.id)?.id)
        }
        assertEquals(null, ModelCatalogue.pack("does_not_exist"))
    }

    @Test
    fun `cloud engine has no pack`() {
        assertTrue(ModelCatalogue.isCloudOnly("lens"))
        assertEquals(null, ModelCatalogue.pack("lens"))
    }
}
