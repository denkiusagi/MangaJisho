package com.du.mangajisho

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.du.mangajisho.ocr.models.ModelCatalogue
import com.du.mangajisho.ocr.models.ModelRepository
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A dev build (`mjBundleModels=true`) ships the weights inside the APK and must
 * be usable with no network at all.
 *
 * The copy used to happen lazily, inside an engine's first `ensureInitialized()`,
 * so a pack nobody had selected yet was still sitting only in the APK while
 * Settings → OCR — which reads the disk — listed it as "not downloaded" and
 * offered a Download button. That defeats the point of the dev build, so
 * `ModelRepository` now pre-installs every bundled pack at startup. This is the
 * guard for that: it asserts each pack really is on disk before any engine has
 * been touched.
 */
@RunWith(AndroidJUnit4::class)
class BundledModelPreinstallTest {

    @Test
    fun everyBundledPackIsInstalledWithoutTouchingAnEngine() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val models = ModelRepository(context)
        // Download-only builds genuinely have nothing to pre-install.
        assumeTrue("This build does not bundle models", models.modelsAreBundled)

        val missing = ModelCatalogue.packs.filterNot { models.isPackInstalled(it) }
        assertTrue(
            "Bundled packs not on disk: " +
                missing.joinToString { it.id },
            missing.isEmpty()
        )
    }

    /** A second repository must be a cheap no-op, not a second 152 MB copy. */
    @Test
    fun preinstallIsIdempotent() = kotlinx.coroutines.runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val models = ModelRepository(context)
        assumeTrue("This build does not bundle models", models.modelsAreBundled)

        val before = models.installedBytes()
        models.installBundledModels()
        assertTrue(
            "preinstalling again changed the installed size ($before -> ${models.installedBytes()})",
            models.installedBytes() == before
        )
        assertTrue(
            "every pack still installed after a repeat run",
            ModelCatalogue.packs.all { models.isPackInstalled(it) }
        )
    }
}