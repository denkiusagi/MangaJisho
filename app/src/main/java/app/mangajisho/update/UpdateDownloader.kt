package app.mangajisho.update

import app.mangajisho.net.BoundedStreams
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

class DownloadStream(
    val code: Int,
    val contentLength: Long,
    private val stream: InputStream,
    private val onClose: () -> Unit = {}
) : Closeable {
    val input: InputStream get() = stream
    override fun close() {
        runCatching { stream.close() }
        runCatching { onClose() }
    }
}

interface DownloadTransport {
    fun open(url: String, rangeFrom: Long): DownloadStream
}

class UrlConnectionDownloadTransport : DownloadTransport {
    override fun open(url: String, rangeFrom: Long): DownloadStream {
        requireHttps(url)
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/octet-stream")
            if (rangeFrom > 0) setRequestProperty("Range", "bytes=$rangeFrom-")
        }
        val code = try {
            connection.responseCode
        } catch (e: IOException) {
            connection.disconnect()
            throw e
        }
        if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) {
            val stream = connection.errorStream ?: connection.inputStream
            return DownloadStream(code, -1L, stream) { connection.disconnect() }
        }
        return DownloadStream(code, connection.contentLengthLong, connection.inputStream) {
            connection.disconnect()
        }
    }

    companion object {
        const val CONNECT_TIMEOUT_MS = 20_000
        const val READ_TIMEOUT_MS = 60_000
        const val USER_AGENT = "MangaJisho-Android"
    }
}

class UpdateDownloader(
    private val cacheRoot: File,
    private val transport: DownloadTransport = UrlConnectionDownloadTransport()
) {

    suspend fun download(
        asset: ReleaseAsset,
        version: AppVersion,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): File = withContext(Dispatchers.IO) {
        requireHttps(asset.url)
        val size = asset.sizeBytes
        if (size <= 0L) throw IOException("Update file has an invalid size")
        if (size > MAX_APK_BYTES) throw IOException("Update file is too large")
        val directory = File(cacheRoot, version.toString())
        if (!directory.isDirectory && !directory.mkdirs()) {
            throw IOException("Couldn't create the update download directory")
        }
        val target = File(directory, "update.apk")
        val part = File(directory, "update.apk.part")
        requireFreeSpace(size)

        if (target.isFile && target.length() == size && verifyDigest(target, asset.sha256)) {
            onProgress(size, size)
            return@withContext target
        }
        if (target.isFile) target.delete()

        if (part.isFile && part.length() == size) {
            if (verifyDigest(part, asset.sha256)) {
                finalize(part, target)
                onProgress(size, size)
                return@withContext target
            }
            part.delete()
        }
        if (part.isFile && part.length() > size) part.delete()

        var resumeFrom = if (part.isFile) part.length() else 0L
        var attempts = 0
        var result: File? = null
        while (result == null) {
            attempts++
            val stream = try {
                transport.open(asset.url, resumeFrom)
            } catch (e: IOException) {
                throw IOException("Couldn't download the update: ${e.message ?: "network error"}", e)
            }
            var retryWithoutRange = false
            try {
                stream.use { response ->
                    if (response.code == 416 && resumeFrom > 0L) {
                        part.delete()
                        resumeFrom = 0L
                        if (attempts < 2) {
                            retryWithoutRange = true
                            return@use
                        }
                        throw IOException("The update server refused to resume the download")
                    }
                    if (response.code == HttpURLConnection.HTTP_OK) {
                        resumeFrom = 0L
                    } else if (response.code != HttpURLConnection.HTTP_PARTIAL) {
                        throw IOException("HTTP ${response.code} while downloading the update")
                    }
                    val context = currentCoroutineContext()
                    var written = resumeFrom
                    onProgress(written, size)
                    try {
                        FileOutputStream(part, resumeFrom > 0L).use { output ->
                            BoundedStreams.copy(
                                input = response.input,
                                output = output,
                                maxBytes = size - resumeFrom,
                                contentLength = response.contentLength
                            ) { copied ->
                                context.ensureActive()
                                written = resumeFrom + copied
                                onProgress(written, size)
                            }
                            output.fd.sync()
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: BoundedStreams.SizeLimitExceededException) {
                        part.delete()
                        throw IOException("The update download was larger than expected", e)
                    } catch (e: IOException) {
                        throw IOException("The update download was interrupted", e)
                    }
                    if (part.length() != size) {
                        part.delete()
                        throw IOException("The update download is incomplete")
                    }
                    if (!verifyDigest(part, asset.sha256)) {
                        part.delete()
                        throw IOException("The update file failed verification")
                    }
                    finalize(part, target)
                }
            } finally {
                runCatching { stream.close() }
            }
            if (!retryWithoutRange) {
                onProgress(size, size)
                result = target
            }
        }
        result!!
    }

    fun discard(version: AppVersion?) {
        val dir = if (version != null) File(cacheRoot, version.toString()) else cacheRoot
        runCatching { dir.deleteRecursively() }
    }

    private fun finalize(part: File, target: File) {
        if (target.isFile) target.delete()
        if (!part.renameTo(target)) {
            runCatching {
                Files.move(part.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }.getOrElse { throw IOException("Couldn't finalize the update download") }
        }
    }

    private fun verifyDigest(file: File, expected: String?): Boolean {
        if (expected.isNullOrBlank()) return true
        return sha256(file).equals(expected, ignoreCase = true)
    }

    private fun requireFreeSpace(needed: Long) {
        val available = runCatching { cacheRoot.usableSpace }
            .getOrElse { Long.MAX_VALUE }
        if (available in 0 until needed + needed / 20) {
            throw IOException(
                "Not enough free space: need ${BoundedStreams.formatBytes(needed)}, " +
                    "have ${BoundedStreams.formatBytes(available)}"
            )
        }
    }

    companion object {
        const val MAX_APK_BYTES = 500L * 1024L * 1024L

        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(256 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (read > 0) digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}

internal fun requireHttps(url: String) {
    val uri = runCatching { URI(url) }.getOrNull()
    if (uri == null || !uri.scheme.equals("https", ignoreCase = true) || uri.host.isNullOrBlank()) {
        throw IOException("Refusing to open a non-HTTPS update URL")
    }
}

