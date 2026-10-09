package com.du.mangajisho

import com.du.mangajisho.ocr.models.ModelRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** Unit tests for the pure helpers in [ModelRepository]. */
class ModelRepositoryTest {

    @Test
    fun `formatBytes switches units`() {
        assertEquals("512 B", ModelRepository.formatBytes(512))
        // Whole KB are shown without a decimal, matching how download sizes read.
        assertEquals("1 KB", ModelRepository.formatBytes(1024))
        assertEquals("2 KB", ModelRepository.formatBytes(1536))
        assertEquals("1 MB", ModelRepository.formatBytes(1024L * 1024))
        // Sizes are binary (MiB) even though the unit says MB: 12,500,000 B is
        // 11.92 MiB, which is what the download screen shows.
        assertEquals("11.9 MB", ModelRepository.formatBytes(12_500_000))
        assertEquals("1 GB", ModelRepository.formatBytes(1024L * 1024 * 1024))
    }

    @Test
    fun `formatBytes uses a dot decimal separator regardless of locale`() {
        // A comma decimal separator would produce "12,5 MB" and read as 1250 MB.
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            assertEquals("11.9 MB", ModelRepository.formatBytes(12_500_000))
        } finally {
            Locale.setDefault(original)
        }
    }

    @Test
    fun `formatBytes handles zero`() {
        assertEquals("0 B", ModelRepository.formatBytes(0))
    }

    @Test
    fun `sha256 matches the known empty-input digest`() {
        val file = kotlin.io.path.createTempFile("mj-hash", ".bin").toFile()
        try {
            assertEquals(
                "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
                ModelRepository.sha256(file)
            )
        } finally {
            file.delete()
        }
    }

    @Test
    fun `sha256 hashes file content`() {
        val file = kotlin.io.path.createTempFile("mj-hash", ".txt").toFile()
        try {
            file.writeText("abc")
            assertEquals(
                "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                ModelRepository.sha256(file)
            )
        } finally {
            file.delete()
        }
    }

    @Test
    fun `sha256 output is lowercase hex of the right width`() {
        val file = kotlin.io.path.createTempFile("mj-hash", ".bin").toFile()
        try {
            file.writeBytes(ByteArray(100_000) { it.toByte() })
            val hash = ModelRepository.sha256(file)
            assertEquals(64, hash.length)
            assertTrue(hash.all { it in '0'..'9' || it in 'a'..'f' })
        } finally {
            file.delete()
        }
    }
}
