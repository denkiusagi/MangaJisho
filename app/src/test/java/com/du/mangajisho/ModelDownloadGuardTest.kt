package com.du.mangajisho

import com.du.mangajisho.ocr.models.ModelRepository
import com.du.mangajisho.ocr.models.guardModelDownload
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.UnknownHostException

/**
 * Regression: tapping Download with no working connection killed the app.
 *
 * [com.du.mangajisho.ocr.models.ModelRepository.download] publishes the
 * failure as `ModelStatus.Failed` and then rethrows, and the settings screen
 * launches it from `rememberCoroutineScope`, which has no
 * CoroutineExceptionHandler — so the rethrow reached the process' default
 * handler and the app died instead of showing "Download failed: No internet
 * connection".
 */
class ModelDownloadGuardTest {

    @Test
    fun `a failed download does not propagate`() = runBlocking {
        var ran = false
        guardModelDownload {
            ran = true
            throw UnknownHostException("huggingface.co")
        }
        assertTrue("the block should still run", ran)
    }

    @Test
    fun `a successful download does not disturb the caller`() = runBlocking {
        var completed = false
        guardModelDownload { completed = true }
        assertTrue(completed)
    }

    @Test
    fun `cancellation is still propagated`() = runBlocking {
        // Swallowing CancellationException would keep a cancelled scope running
        // its cleanup and hide the cancellation from structured concurrency.
        var caught: Throwable? = null
        try {
            guardModelDownload { throw CancellationException("cancelled") }
        } catch (e: CancellationException) {
            caught = e
        }
        assertEquals(CancellationException::class.java, caught?.javaClass)
    }

    @Test
    fun `userMessage explains a dead network`() {
        // What the row ends up showing instead of crashing.
        assertEquals(
            "No internet connection",
            ModelRepository.userMessage(UnknownHostException("huggingface.co"))
        )
    }
}