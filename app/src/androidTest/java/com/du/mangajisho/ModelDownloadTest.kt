package com.du.mangajisho

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.du.mangajisho.ocr.models.ModelCatalogue
import com.du.mangajisho.ocr.models.ModelPack
import com.du.mangajisho.ocr.models.ModelRepository
import com.du.mangajisho.ocr.models.ModelSpec
import com.du.mangajisho.ocr.models.ModelStatus
import com.du.mangajisho.ocr.models.ModelsMissingException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device test for the post-install model downloader.
 *
 * Uses the smallest real pack (the 4.8 MB PP-OCRv5 detector) so the test stays
 * quick on a phone, and covers the whole pipeline: absence -> download ->
 * SHA-256 verification -> the file the ORT session opens -> delete.
 *
 * Download tests run against a scratch pack id that reuses the PP-OCRv5
 * artifact, so nothing here deletes or rewrites models the user actually
 * installed: `delete()` only ever touches `filesDir/models/test_scratch`.
 */
@RunWith(AndroidJUnit4::class)
class ModelDownloadTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val repository by lazy { ModelRepository(context) }

    /**
     * Not in [ModelCatalogue]: the real pack keeps its published ids, so this
     * test-only copy can be created and deleted without touching real models.
     */
    private val scratch = ModelPack(
        id = "test_scratch",
        title = "Download scratch pack",
        description = "test-only",
        specs = listOf(ModelCatalogue.PPOCRV5.specs.first())
    )

    @Before
    fun cleanScratch() = runBlocking<Unit> {
        repository.delete(scratch)
    }

    /**
     * Skips a test when the device cannot reach the internet. The emulator used
     * for CI has no working DNS, and a missing network is an environment
     * problem, not a defect in the downloader.
     */
    private fun requireNetwork() {
        val reachable = runCatching {
            java.net.InetAddress.getByName("huggingface.co").isReachable(3000)
        }.getOrDefault(false)
        assumeTrue("device has no working internet connection", reachable)
    }

    @Test
    fun downloadsVerifiesAndDeletesScratchPack() = runBlocking {
        requireNetwork()
        assertFalse("pack should be absent before the test", repository.isPackInstalled(scratch))

        val progress = mutableListOf<Pair<Long, Long>>()
        repository.download(scratch) { done, total -> progress += done to total }

        assertTrue("no progress was reported", progress.isNotEmpty())
        assertEquals(
            "progress total must equal the pack size",
            scratch.sizeBytes,
            progress.last().second
        )
        assertTrue(
            "progress must be monotonic",
            progress.map { it.first }.zipWithNext().all { (a, b) -> b >= a }
        )

        assertTrue(repository.isPackInstalled(scratch))
        assertEquals(ModelStatus.Installed, repository.statusOf(scratch))

        // Every file must match its pinned hash and the recorded length.
        for (spec in scratch.specs) {
            val file = repository.fileFor(scratch.id, spec)
            assertTrue("${spec.id} missing", file.isFile)
            assertEquals("${spec.id} length", spec.sizeBytes, file.length())
            assertEquals("${spec.id} sha256", spec.sha256, ModelRepository.sha256(file))
        }

        // requireFile is what the engines call, and must now succeed.
        val resolved = repository.requireFile(scratch.id, scratch.specs.first())
        assertTrue(resolved.absolutePath.endsWith(scratch.specs.first().fileName))

        repository.delete(scratch)
        assertFalse(repository.isPackInstalled(scratch))
    }

    @Test
    fun missingPackReportsWhereToDownloadIt() {
        // In a bundled dev build the assets satisfy the pack, so this assertion
        // only describes the download-only path.
        assumeTrue("this build bundles models", !repository.modelsAreBundled)

        val failure = runCatching {
            repository.requireFile(scratch.id, scratch.specs.first())
        }.exceptionOrNull()

        assertTrue("expected ModelsMissingException, got $failure", failure is ModelsMissingException)
        failure as ModelsMissingException
        assertEquals(scratch.id, failure.packId)
        assertEquals(scratch.title, failure.packTitle)
        // An unknown pack id has no catalogue entry, so the size is unknown.
        assertEquals(0L, failure.sizeBytes)
    }

    @Test
    fun bundledBuildInstallsFromAssetsWithoutDownloading() = runBlocking {
        assumeTrue("this build does not bundle models", repository.modelsAreBundled)
        // Idempotent by design: it installs the pack when absent and is a no-op
        // when the weights are already there, so it is safe to run repeatedly.
        assertTrue(
            "bundled pack should be installable from assets",
            repository.prepare(ModelCatalogue.PPOCRV5.id)
        )
        assertTrue(repository.isPackInstalled(ModelCatalogue.PPOCRV5))
    }

    @Test
    fun redownloadAfterDeleteReproducesTheSameBytes() = runBlocking {
        requireNetwork()
        repository.download(scratch)
        val first = ModelRepository.sha256(
            repository.fileFor(scratch.id, scratch.specs.first())
        )
        repository.delete(scratch)
        repository.download(scratch)
        val second = ModelRepository.sha256(
            repository.fileFor(scratch.id, scratch.specs.first())
        )
        assertEquals(first, second)
    }

    @Test
    fun partialDownloadIsNotTreatedAsInstalled() {
        requireNetwork()
        val spec = scratch.specs.first()
        val partial = repository.fileFor(scratch.id, spec)
        partial.parentFile?.mkdirs()
        // A truncated leftover from an interrupted transfer must not pass the
        // length check, or the runtime would load half a model.
        partial.writeBytes(ByteArray(64))
        assertFalse(repository.isInstalled(spec, scratch.id))
        assertEquals(ModelStatus.Absent, repository.statusOf(scratch))
        partial.delete()
    }

    /**
     * Regression: the Delete button appeared dead. The pack was present on disk
     * but its id was never a key in the status map (the normal case — files were
     * written by an earlier process, or by a build that did not record them), so
     * `states - packId` produced a map `.equals()` to the current one.
     * `MutableStateFlow` conflates equal values and emits nothing, so Compose
     * never recomposed and the row stayed on "Ready / Delete" while the files
     * were already gone.
     */
    @Test
    fun deletingAPackMissingFromTheStatusMapStillInvalidates() = runBlocking {
        val spec = scratch.specs.first()
        val file = repository.fileFor(scratch.id, spec)
        file.parentFile?.mkdirs()
        // Present with the right length, but never recorded in `states`.
        file.writeBytes(ByteArray(spec.sizeBytes.toInt()))
        assertEquals(ModelStatus.Installed, repository.statusOf(scratch))

        val before = repository.statusVersion.value
        assertTrue("delete should report that it removed the files", repository.delete(scratch))

        assertTrue("the file should be gone", !file.exists())
        assertFalse(repository.isPackInstalled(scratch))
        assertEquals(
            "statusOf must flip to Absent",
            ModelStatus.Absent,
            repository.statusOf(scratch)
        )
        assertTrue(
            "statusVersion must advance or the row never recomposes",
            repository.statusVersion.value > before
        )
    }

@Test
    fun deletingAnAlreadyAbsentPackReportsNothingRemoved() = runBlocking {
        val before = repository.statusVersion.value
        assertFalse(repository.delete(scratch))
        // Still invalidates, so a retry after a failure refreshes the UI too.
        assertTrue(repository.statusVersion.value > before)
    }
}
