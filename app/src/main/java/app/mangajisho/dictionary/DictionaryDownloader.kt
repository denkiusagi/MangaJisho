package app.mangajisho.dictionary

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import app.mangajisho.net.BoundedStreams
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Fetches a [RecommendedDictionary]'s `.zip` from its pinned upstream URL,
 * verifying both its length and SHA-256 before the file is allowed to exist
 * under its final name.
 *
 * The transfer is resumable and atomic: bytes go to `<name>.part` and are only
 * renamed into place once they match [RecommendedDictionary.sizeBytes] and
 * [RecommendedDictionary.sha256], so an interrupted or corrupt download can
 * never be picked up by the importer as a real dictionary. A server that ignores
 * the `Range` header (replies `200`) is handled by restarting the partial file.
 */
object DictionaryDownloader {

    private const val CONNECT_TIMEOUT_MS = 20_000
    private const val READ_TIMEOUT_MS = 60_000
    private const val BUFFER = 64 * 1024
    private const val USER_AGENT = "MangaJisho/1.0 (Android)"

    /**
     * Downloads [spec] to [target], reporting total bytes written so far.
     * Throws with a user-readable message on any network, length or checksum
     * failure; the caller surfaces it in the UI.
     */
    suspend fun download(
        spec: RecommendedDictionary,
        target: File,
        onProgress: ((Long) -> Unit)? = null
    ): File = withContext(Dispatchers.IO) {
        target.parentFile?.mkdirs()
        val part = File(target.parentFile, target.name + ".part")

        var resumeFrom = if (part.isFile) part.length() else 0L
        if (resumeFrom > spec.sizeBytes) {
            part.delete()
            resumeFrom = 0L
        }

        val connection = (URL(spec.url).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
            if (resumeFrom > 0) setRequestProperty("Range", "bytes=$resumeFrom-")
        }
        try {
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) {
                throw IOException("HTTP $code while downloading ${spec.name}")
            }
            // A 200 means the server ignored Range and is sending the whole file.
            if (code == HttpURLConnection.HTTP_OK) resumeFrom = 0L

            var written = resumeFrom
            connection.inputStream.buffered().use { input ->
                FileOutputStream(part, resumeFrom > 0).use { output ->
                    val downloadContext = currentCoroutineContext()
                    BoundedStreams.copy(
                        input = input,
                        output = output,
                        maxBytes = spec.sizeBytes - resumeFrom,
                        contentLength = connection.contentLengthLong
                    ) { copied ->
                        downloadContext.ensureActive()
                        written = resumeFrom + copied
                        onProgress?.invoke(written)
                    }
                    output.fd.sync()
                }
            }

            // Unusable bytes are dropped so a retry restarts rather than resumes
            // onto a bad prefix; a network failure keeps the .part for resuming.
            val actualLength = part.length()
            if (actualLength != spec.sizeBytes) {
                part.delete()
                throw IOException(
                    "${spec.name}: expected ${spec.sizeBytes} B, got $actualLength B"
                )
            }
            if (!sha256(part).equals(spec.sha256, ignoreCase = true)) {
                part.delete()
                throw IOException("${spec.name}: checksum mismatch")
            }
            if (!part.renameTo(target)) throw IOException("Could not finalize ${spec.name}")
            target
        } catch (e: BoundedStreams.SizeLimitExceededException) {
            part.delete()
            throw IOException("${spec.name}: downloaded data exceeded its expected file size", e)
        } finally {
            connection.disconnect()
        }
    }

    /** SHA-256 of [file] as lowercase hex. */
    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered(BUFFER).use { input ->
            val buffer = ByteArray(BUFFER)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Turns a raw network exception into something worth showing a user.
     * "Unable to resolve host ..." and bare socket timeouts are unhelpful; the
     * actionable case is almost always "no working connection".
     */
    fun userMessage(e: Throwable): String = when (e) {
        is java.net.UnknownHostException -> "No internet connection"
        is java.net.SocketTimeoutException -> "Connection timed out"
        is javax.net.ssl.SSLException -> "Secure connection failed"
        else -> e.message?.takeIf { it.isNotBlank() } ?: "Download failed"
    }
}
