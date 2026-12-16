package app.mangajisho.update

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest

class UpdateDownloaderTest {

    private lateinit var root: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("mj-update-test").toFile()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun asset(
        bytes: ByteArray,
        url: String = "https://github.com/denkiusagi/MangaJisho/releases/download/v0.2.0/x.apk",
        sha: String? = sha256(bytes)
    ) = ReleaseAsset(name = "x.apk", url = url, sizeBytes = bytes.size.toLong(), sha256 = sha)

    private class FakeTransport(
        private val body: ByteArray,
        var honorRange: Boolean = true
    ) : DownloadTransport {
        val ranges = ArrayList<Long>()
        var failWith: Int? = null

        override fun open(url: String, rangeFrom: Long): DownloadStream {
            ranges += rangeFrom
            failWith?.let { code ->
                return DownloadStream(code, -1, ByteArrayInputStream(ByteArray(0)))
            }
            if (!honorRange) {
                return DownloadStream(200, body.size.toLong(), ByteArrayInputStream(body))
            }
            val start = rangeFrom.toInt()
            val slice = body.copyOfRange(start, body.size)
            return DownloadStream(206, slice.size.toLong(), ByteArrayInputStream(slice))
        }
    }

    @Test
    fun `downloads verifies and reports progress`() = runBlocking {
        val bytes = ByteArray(4096) { (it % 251).toByte() }
        val transport = FakeTransport(bytes)
        val downloader = UpdateDownloader(root, transport)
        val progress = ArrayList<Long>()
        val file = downloader.download(asset(bytes), AppVersion(0, 2, 0)) { done, total ->
            progress += done
            assertEquals(bytes.size.toLong(), total)
        }
        assertArrayEquals(bytes, file.readBytes())
        assertEquals(0L, transport.ranges.single())
        assertEquals(bytes.size.toLong(), progress.last())
        assertEquals(File(root, "0.2.0/update.apk"), file)
    }

    @Test
    fun `resumes an interrupted part file with a range request`() = runBlocking {
        val bytes = ByteArray(3000) { (it % 239).toByte() }
        val dir = File(root, "0.2.0").apply { mkdirs() }
        val part = File(dir, "update.apk.part")
        part.writeBytes(bytes.copyOfRange(0, 1200))
        val transport = FakeTransport(bytes)
        val downloader = UpdateDownloader(root, transport)
        val file = downloader.download(asset(bytes), AppVersion(0, 2, 0))
        assertEquals(listOf(1200L), transport.ranges)
        assertArrayEquals(bytes, file.readBytes())
        assertFalse(part.exists())
    }

    @Test
    fun `restarts from zero when the server ignores the range header`() = runBlocking {
        val bytes = ByteArray(2500) { (it % 197).toByte() }
        val dir = File(root, "0.2.0").apply { mkdirs() }
        File(dir, "update.apk.part").writeBytes(bytes.copyOfRange(0, 900))
        val transport = FakeTransport(bytes, honorRange = false)
        val downloader = UpdateDownloader(root, transport)
        val file = downloader.download(asset(bytes), AppVersion(0, 2, 0))
        assertArrayEquals(bytes, file.readBytes())
    }

    @Test
    fun `restarts once when the server answers a range request with 416`() = runBlocking {
        val bytes = ByteArray(1800) { (it % 181).toByte() }
        val dir = File(root, "0.2.0").apply { mkdirs() }
        File(dir, "update.apk.part").writeBytes(bytes.copyOfRange(0, 100))
        var first = true
        val delegate = FakeTransport(bytes)
        val transport = object : DownloadTransport {
            override fun open(url: String, rangeFrom: Long): DownloadStream {
                if (first) {
                    first = false
                    return DownloadStream(416, -1, ByteArrayInputStream(ByteArray(0)))
                }
                return delegate.open(url, rangeFrom)
            }
        }
        val downloader = UpdateDownloader(root, transport)
        val file = downloader.download(asset(bytes), AppVersion(0, 2, 0))
        assertArrayEquals(bytes, file.readBytes())
        assertEquals(0L, delegate.ranges.single())
    }

    @Test
    fun `rejects a download whose digest does not match`() = runBlocking {
        val bytes = ByteArray(1024) { 7 }
        val downloader = UpdateDownloader(root, FakeTransport(bytes))
        val failing = asset(bytes, sha = "0".repeat(64))
        try {
            downloader.download(failing, AppVersion(0, 2, 0))
            fail("expected verification failure")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("verification"))
        }
        assertFalse(File(root, "0.2.0/update.apk.part").exists())
        assertFalse(File(root, "0.2.0/update.apk").exists())
    }

    @Test
    fun `accepts a missing digest and leaves apk verification to the installer`() = runBlocking {
        val bytes = ByteArray(512) { 3 }
        val downloader = UpdateDownloader(root, FakeTransport(bytes))
        val file = downloader.download(asset(bytes, sha = null), AppVersion(0, 2, 0))
        assertArrayEquals(bytes, file.readBytes())
    }

    @Test
    fun `rejects oversized server responses`() = runBlocking {
        val bytes = ByteArray(2000) { 5 }
        val downloader = UpdateDownloader(root, FakeTransport(bytes))
        val smaller = ReleaseAsset("x.apk", "https://github.com/a/b/x.apk", 1000, null)
        try {
            downloader.download(smaller, AppVersion(0, 2, 0))
            fail("expected size rejection")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("larger than expected"))
        }
    }

    @Test
    fun `reports http errors and rejects non-https urls`() = runBlocking {
        val bytes = ByteArray(100) { 1 }
        val transport = FakeTransport(bytes).apply { failWith = 404 }
        val downloader = UpdateDownloader(root, transport)
        try {
            downloader.download(asset(bytes), AppVersion(0, 2, 0))
            fail("expected http error")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("404"))
        }
        val insecure = asset(bytes, url = "http://github.com/a/b/x.apk")
        try {
            downloader.download(insecure, AppVersion(0, 2, 0))
            fail("expected https rejection")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("HTTPS"))
        }
    }

    @Test
    fun `discard removes the version directory`() = runBlocking {
        val bytes = ByteArray(256) { 9 }
        val downloader = UpdateDownloader(root, FakeTransport(bytes))
        val file = downloader.download(asset(bytes), AppVersion(0, 2, 0))
        assertTrue(file.isFile)
        downloader.discard(AppVersion(0, 2, 0))
        assertFalse(file.exists())
        assertFalse(File(root, "0.2.0").exists())
    }
}
