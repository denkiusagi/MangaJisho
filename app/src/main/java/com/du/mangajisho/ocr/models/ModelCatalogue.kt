package com.du.mangajisho.ocr.models

import com.du.mangajisho.ocr.OcrEngineManager

/**
 * One downloadable OCR model file.
 *
 * Weights are not stored in the APK: each file is fetched from its upstream
 * publisher on demand and verified against [sha256] before use. Every entry here
 * is pinned to an immutable upstream revision (a Hugging Face commit sha or a
 * ModelScope tag) rather than a branch, so a later upstream re-export fails
 * verification loudly instead of silently shipping an unvalidated graph.
 *
 * @param id stable identifier, unique across the catalogue
 * @param fileName name inside the pack's directory on disk
 * @param label human-readable name for the file
 * @param url absolute download URL at the pinned revision
 * @param sha256 lowercase hex SHA-256 of the exact expected bytes
 * @param sizeBytes expected length in bytes (cheap pre-check before hashing)
 * @param assetPath path inside `src/models/assets` used by bundled dev builds
 */
data class ModelSpec(
    val id: String,
    val fileName: String,
    val label: String,
    val url: String,
    val sha256: String,
    val sizeBytes: Long,
    val assetPath: String
)

/**
 * A group of model files that must all be present before a single engine or
 * line detector can run. Pack ids match the engine/detector ids in
 * [OcrEngineManager] so hosts can look one up by id without a second mapping.
 */
data class ModelPack(
    val id: String,
    val title: String,
    val description: String,
    val specs: List<ModelSpec>
) {
    val sizeBytes: Long get() = specs.sumOf { it.sizeBytes }
}

/**
 * The full list of OCR models this app can use, with pinned upstream sources.
 *
 * Sources (all Apache-2.0 or compatible, weights verbatim upstream):
 * - `bluolightning/manga-ocr-mobile` @ 2162b12d — Manga OCR Lite (TFLite, FP16)
 * - `genshiai-daichi/baberu-ocr` @ d9cc1315 — Baberu OCR (ONNX, INT4/INT8)
 * - `Kellenok/PP-OCRv6_manga` @ ba1d479e — PP-OCRv6 manga det + rec
 * - `RapidAI/RapidOCR` @ v3.9.2 (ModelScope) — PP-OCRv5 line detector
 *
 * Baberu is pinned *before* upstream's v1.1 decoder retrain (cc74c997): the v1.1
 * `decoder_step_int8.onnx` is a different graph, and this app's I/O names and
 * decode constants were validated against v1.0.
 */
object ModelCatalogue {

    private const val MANGA_REPO = "bluolightning/manga-ocr-mobile"
    private const val MANGA_REV = "2162b12db1fe84dc7235bc36046974d39baef83a"

    private const val BABERU_REPO = "genshiai-daichi/baberu-ocr"
    private const val BABERU_REV = "d9cc13153e9a1cd8fdfa3b7b1cc329da2020aeae"

    private const val V6_REPO = "Kellenok/PP-OCRv6_manga"
    private const val V6_REV = "ba1d479e8a61a20e8318c9758c73fbbbd290b98d"

    private fun hf(repo: String, revision: String, path: String): String =
        "https://huggingface.co/$repo/resolve/$revision/$path"

    // --- Manga OCR Lite (bluolightning/manga-ocr-mobile, Apache-2.0) ---

    val MANGA_ENCODER = ModelSpec(
        id = "manga_ocr_encoder",
        fileName = "encoder.tflite",
        label = "Manga OCR Lite encoder",
        url = hf(MANGA_REPO, MANGA_REV, "v1_fp16/encoder.tflite"),
        sha256 = "d724e5682c874b98202d4ac8f3e84848cd9d06a5e27cb0dadb27ebaea1b35f47",
        sizeBytes = 8_454_520,
        assetPath = "ocr_fast/encoder.tflite"
    )

    val MANGA_DECODER = ModelSpec(
        id = "manga_ocr_decoder",
        fileName = "decoder.tflite",
        label = "Manga OCR Lite decoder",
        url = hf(MANGA_REPO, MANGA_REV, "v1_fp16/decoder.tflite"),
        sha256 = "116db3f02364ceac91f86f46e54979d4fd7209e8d8820f3812410b0d732ee2b8",
        sizeBytes = 12_806_008,
        assetPath = "ocr_fast/decoder.tflite"
    )

    val MANGA_VOCAB = ModelSpec(
        id = "manga_ocr_vocab",
        fileName = "vocab.txt",
        label = "Manga OCR Lite vocabulary",
        url = hf(MANGA_REPO, MANGA_REV, "v1_fp16/tokenizer/vocab.txt"),
        sha256 = "879d9a69df070dbdf143f64bb3daf73d367741980f18a2f6d08a12e68a598a11",
        sizeBytes = 37_193,
        assetPath = "ocr_fast/vocab.txt"
    )

    // --- Baberu OCR (genshiai-daichi/baberu-ocr, Apache-2.0) ---

    val BABERU_VISION = ModelSpec(
        id = "baberu_vision",
        fileName = "vision_int4.onnx",
        label = "Baberu vision encoder (INT4)",
        url = hf(BABERU_REPO, BABERU_REV, "onnx/vision_int4.onnx"),
        sha256 = "9526bcf99eb8de805df7ea2f66b385cfcbcb5dff0e99a5dcfb02bdb2d4182bde",
        sizeBytes = 52_293_486,
        assetPath = "ocr_baberu/vision_int4.onnx"
    )

    val BABERU_PREFILL = ModelSpec(
        id = "baberu_prefill",
        fileName = "decoder_prefill_int8.onnx",
        label = "Baberu decoder prefill (INT8)",
        url = hf(BABERU_REPO, BABERU_REV, "onnx/decoder_prefill_int8.onnx"),
        sha256 = "4f8d28d4e5e8b6c7f3a4510663aa0a9199a7eec06bcb1dc0afb3ca571494e97f",
        sizeBytes = 35_133_596,
        assetPath = "ocr_baberu/decoder_prefill_int8.onnx"
    )

    val BABERU_STEP = ModelSpec(
        id = "baberu_step",
        fileName = "decoder_step_int8.onnx",
        label = "Baberu decoder step (INT8)",
        url = hf(BABERU_REPO, BABERU_REV, "onnx/decoder_step_int8.onnx"),
        sha256 = "2eaf792ca70b67e55140ef0bcfbfc3c3b1e07d72ca277dcc46aae27c81f27ac8",
        sizeBytes = 33_929_034,
        assetPath = "ocr_baberu/decoder_step_int8.onnx"
    )

    val BABERU_VOCAB = ModelSpec(
        id = "baberu_vocab",
        fileName = "vocab.json",
        label = "Baberu vocabulary",
        url = hf(BABERU_REPO, BABERU_REV, "tokenizer/vocab.json"),
        sha256 = "681de4eb83154a397af49e2ddae4705041b12a22e16fe00860b829e889e5f47c",
        sizeBytes = 130_761,
        assetPath = "ocr_baberu/vocab.json"
    )

    // --- PP-OCRv6 manga (Kellenok/PP-OCRv6_manga, Apache-2.0) ---
    //
    // The detector is the upstream FP32 export on purpose: the published FP16
    // runs natively in FP16 on arm64 and returns an all-zero probability map for
    // the detector's large (~960px) inputs, so no lines are detected on a real
    // phone. FP32 works on every ABI (see Ppocrv6DetectorTest).

    val V6_DETECTOR = ModelSpec(
        id = "ppocrv6_detector",
        fileName = "manga_det_v0.2.onnx",
        label = "PP-OCRv6 manga line detector (FP32)",
        url = hf(V6_REPO, V6_REV, "det/manga_det_v0.2.onnx"),
        sha256 = "d132078c46e292b226fb5a2ca52a7612ad319262dfdf493e7d8e3be435295978",
        sizeBytes = 1_816_954,
        assetPath = "ocr_ppocrv6/manga_det_v0.2.onnx"
    )

    val V6_RECOGNIZER = ModelSpec(
        id = "ppocrv6_recognizer",
        fileName = "manga_rec_v0.2_fp16.onnx",
        label = "PP-OCRv6 manga recognizer (FP16)",
        url = hf(V6_REPO, V6_REV, "rec/manga_rec_v0.2_fp16.onnx"),
        sha256 = "bdb358216a4715494a7eab1932a2e10b340231320f846c21cb5d1f9df7c2df8c",
        sizeBytes = 10_632_516,
        assetPath = "ocr_ppocrv6/manga_rec_v0.2_fp16.onnx"
    )

    val V6_DICT = ModelSpec(
        id = "ppocrv6_dict",
        fileName = "ppocrv6_dict.txt",
        label = "PP-OCRv6 character dictionary",
        url = hf(V6_REPO, V6_REV, "ppocrv6_dict.txt"),
        sha256 = "b5f2bfe2bdd9448429e3e82b51c789775d9b42f2403d082b00662eb77e401c5d",
        sizeBytes = 74_947,
        assetPath = "ocr_ppocrv6/ppocrv6_dict.txt"
    )

    // --- PP-OCRv5 line detector (RapidAI/RapidOCR v3.9.2, Apache-2.0) ---
    //
    // Published on ModelScope rather than Hugging Face. The upstream file is
    // named ch_PP-OCRv5_det_mobile.onnx; bytes are identical to the
    // ch_PP-OCRv5_mobile_det.onnx this app historically bundled.

    val V5_DETECTOR = ModelSpec(
        id = "ppocrv5_detector",
        fileName = "ch_PP-OCRv5_mobile_det.onnx",
        label = "PP-OCRv5 line detector",
        url = "https://www.modelscope.cn/models/RapidAI/RapidOCR/resolve/v3.9.2" +
            "/onnx/PP-OCRv5/det/ch_PP-OCRv5_det_mobile.onnx",
        sha256 = "4d97c44a20d30a81aad087d6a396b08f786c4635742afc391f6621f5c6ae78ae",
        sizeBytes = 4_819_576,
        assetPath = "ocr_det/ch_PP-OCRv5_mobile_det.onnx"
    )

    val MANGA_OCR = ModelPack(
        id = OcrEngineManager.ENGINE_MANGA,
        title = "Manga OCR Lite",
        description = "manga-ocr-mobile (10M params, FP16). Fast and small; Japanese only.",
        specs = listOf(MANGA_ENCODER, MANGA_DECODER, MANGA_VOCAB)
    )

    val BABERU = ModelPack(
        id = OcrEngineManager.ENGINE_BABERU,
        title = "Baberu OCR",
        description = "115M multilingual (ja/zh/en) manga reader. The most accurate, " +
            "and by far the largest download.",
        specs = listOf(BABERU_VISION, BABERU_PREFILL, BABERU_STEP, BABERU_VOCAB)
    )

    /**
     * PP-OCRv6 manga is both an engine and a selectable line detector, and both
     * share the id `ppocrv6_manga`, so one pack covers both roles: it carries the
     * detector plus the recognizer it would need anyway.
     */
    val PPOCRV6_MANGA = ModelPack(
        id = OcrEngineManager.ENGINE_PPOCRV6,
        title = "PP-OCRv6 Manga",
        description = "Manga/anime-tuned PP-OCRv6 detector + recognizer (ja/zh). " +
            "Also usable as the line detector for other engines.",
        specs = listOf(V6_DETECTOR, V6_RECOGNIZER, V6_DICT)
    )

    val PPOCRV5 = ModelPack(
        id = OcrEngineManager.DETECTOR_PPOCRV5,
        title = "PP-OCRv5 detector",
        description = "General scene/document line detector. Splits a selection into " +
            "text lines for the other engines.",
        specs = listOf(V5_DETECTOR)
    )

    /** Every downloadable pack, in the order the Settings screens list them. */
    val packs: List<ModelPack> = listOf(MANGA_OCR, BABERU, PPOCRV6_MANGA, PPOCRV5)

    /** All distinct specs across all packs (the PP-OCRv6 detector is shared). */
    val allSpecs: List<ModelSpec> = packs.flatMap { it.specs }.distinctBy { it.id }

    fun pack(id: String): ModelPack? = packs.firstOrNull { it.id == id }

    fun spec(id: String): ModelSpec? = allSpecs.firstOrNull { it.id == id }

    /** True when [id] refers to something that runs without local weights (Lens). */
    fun isCloudOnly(id: String): Boolean = pack(id) == null
}
