package app.mangajisho.net

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Reads and copies untrusted streams without trusting their advertised length. */
object BoundedStreams {

    class SizeLimitExceededException(
        val maxBytes: Long,
        val actualAtLeast: Long
    ) : IOException("Response exceeds the ${formatBytes(maxBytes)} size limit")

    @Throws(IOException::class)
    fun readBytes(
        input: InputStream,
        maxBytes: Long,
        contentLength: Long = -1L
    ): ByteArray {
        require(maxBytes >= 0L) { "maxBytes must be non-negative" }
        val output = ByteArrayOutputStream(minOf(maxBytes, BUFFER_BYTES.toLong()).toInt())
        copy(input, output, maxBytes, contentLength)
        return output.toByteArray()
    }

    @Throws(IOException::class)
    fun readText(
        input: InputStream,
        maxBytes: Long,
        contentLength: Long = -1L,
        charset: java.nio.charset.Charset = Charsets.UTF_8
    ): String = String(readBytes(input, maxBytes, contentLength), charset)

    /**
     * Copies at most [maxBytes], checking [contentLength] as an early hint and
     * enforcing the same ceiling against bytes actually read. A chunk that
     * would cross the limit is rejected before any of that chunk is written.
     */
    @Throws(IOException::class)
    fun copy(
        input: InputStream,
        output: OutputStream,
        maxBytes: Long,
        contentLength: Long = -1L,
        onBytesCopied: ((Long) -> Unit)? = null
    ): Long {
        require(maxBytes >= 0L) { "maxBytes must be non-negative" }
        if (contentLength > maxBytes) {
            throw SizeLimitExceededException(maxBytes, contentLength)
        }

        val buffer = ByteArray(BUFFER_BYTES)
        var copied = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read == 0) continue
            if (read.toLong() > maxBytes - copied) {
                throw SizeLimitExceededException(maxBytes, copied + read)
            }
            output.write(buffer, 0, read)
            copied += read
            onBytesCopied?.invoke(copied)
        }
        return copied
    }

    fun formatBytes(bytes: Long): String = when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024 -> "${bytes / 1024} KB"
        else -> "${bytes / (1024L * 1024)} MB"
    }

    private const val BUFFER_BYTES = 16 * 1024
}
