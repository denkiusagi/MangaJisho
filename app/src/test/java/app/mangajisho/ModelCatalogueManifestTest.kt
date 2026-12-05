package app.mangajisho

import app.mangajisho.ocr.models.ModelCatalogue
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * The Gradle downloader reads `gradle/ocr-models.json`, while the app reads
 * [ModelCatalogue]. They must describe exactly the same files; a drift here
 * would either make a bundled build download the wrong bytes or leave a runtime
 * model path without a matching download entry.
 */
class ModelCatalogueManifestTest {

    @Test
    fun `gradle manifest matches model catalogue`() {
        val manifest = manifestFile()
        val array = JSONArray(manifest.readText())
        val entries = (0 until array.length()).associate { index ->
            val entry = array.getJSONObject(index)
            entry.getString("id") to entry
        }

        assertEquals("duplicate ids in $manifest", array.length(), entries.size)
        assertEquals(
            "manifest and catalogue describe different model sets",
            ModelCatalogue.allSpecs.map { it.id }.toSet(),
            entries.keys
        )

        for (spec in ModelCatalogue.allSpecs) {
            val entry: JSONObject = entries[spec.id]
                ?: throw AssertionError("missing manifest entry for ${spec.id}")

            assertEquals("${spec.id} fileName", spec.fileName, entry.getString("fileName"))
            assertEquals("${spec.id} label", spec.label, entry.getString("label"))
            assertEquals("${spec.id} url", spec.url, entry.getString("url"))
            assertEquals("${spec.id} sha256", spec.sha256, entry.getString("sha256"))
            assertEquals("${spec.id} sizeBytes", spec.sizeBytes, entry.getLong("sizeBytes"))
            assertEquals("${spec.id} assetPath", spec.assetPath, entry.getString("assetPath"))
        }
    }

    private fun manifestFile(): File =
        listOf(
            File("../gradle/ocr-models.json"),
            File("gradle/ocr-models.json")
        ).firstOrNull { it.isFile }
            ?: throw AssertionError("gradle/ocr-models.json not found from ${File(".").absolutePath}")
}
