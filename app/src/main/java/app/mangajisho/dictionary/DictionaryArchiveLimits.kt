package app.mangajisho.dictionary

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.zip.ZipFile

/** Limits shared conceptually with the native hoshidicts importer. */
object DictionaryArchiveLimits {
    const val MAX_COMPRESSED_BYTES = 1L * 1024 * 1024 * 1024
    const val MAX_UNCOMPRESSED_BYTES = 4L * 1024 * 1024 * 1024
    const val MAX_ENTRIES = 20_000
    const val MAX_ENTRY_NAME_BYTES = 4_096
    const val MAX_TOTAL_NAME_BYTES = 16L * 1024 * 1024
    const val MAX_CENTRAL_DIRECTORY_BYTES = 16L * 1024 * 1024

    const val MAX_TERM_META_BANKS = 512
    const val MAX_TERM_META_BANK_BYTES = 32L * 1024 * 1024
    const val MAX_TERM_META_TOTAL_BYTES = 2L * 1024 * 1024 * 1024

    const val MAX_TAG_BANKS = 512
    const val MAX_TAG_BANK_BYTES = 8L * 1024 * 1024
    const val MAX_TAG_TOTAL_BYTES = 64L * 1024 * 1024
    const val MAX_TAGS = 200_000

    const val MAX_MEDIA_FILE_BYTES = 64L * 1024 * 1024
    const val MAX_MEDIA_TOTAL_BYTES = 1L * 1024 * 1024 * 1024
    const val MAX_INDEX_BYTES = 2L * 1024 * 1024
    const val MAX_STYLES_BYTES = 8L * 1024 * 1024

    data class Budget(
        val compressedBytes: Long = MAX_COMPRESSED_BYTES,
        val uncompressedBytes: Long = MAX_UNCOMPRESSED_BYTES,
        val entries: Int = MAX_ENTRIES,
        val nameBytes: Int = MAX_ENTRY_NAME_BYTES,
        val totalNameBytes: Long = MAX_TOTAL_NAME_BYTES,
        val centralDirectoryBytes: Long = MAX_CENTRAL_DIRECTORY_BYTES,
        val termMetaBanks: Int = MAX_TERM_META_BANKS,
        val termMetaBankBytes: Long = MAX_TERM_META_BANK_BYTES,
        val termMetaTotalBytes: Long = MAX_TERM_META_TOTAL_BYTES,
        val tagBanks: Int = MAX_TAG_BANKS,
        val tagBankBytes: Long = MAX_TAG_BANK_BYTES,
        val tagTotalBytes: Long = MAX_TAG_TOTAL_BYTES,
        val mediaFileBytes: Long = MAX_MEDIA_FILE_BYTES,
        val mediaTotalBytes: Long = MAX_MEDIA_TOTAL_BYTES,
        val indexBytes: Long = MAX_INDEX_BYTES,
        val stylesBytes: Long = MAX_STYLES_BYTES
    )

    class LimitException(message: String) : IOException(message)

    /** Validates central-directory metadata before either parser starts. */
    @JvmOverloads
    fun validate(zip: File, budget: Budget = Budget()) {
        val compressed = zip.length()
        if (compressed > budget.compressedBytes) {
            throw LimitException(
                "Dictionary ZIP is ${formatBytes(compressed)}; the limit is " +
                    formatBytes(budget.compressedBytes)
            )
        }
        val centralDirectory = inspectCentralDirectory(zip)
        if (centralDirectory.second > budget.entries) {
            throw LimitException("Dictionary ZIP has more than ${budget.entries} files")
        }
        if (centralDirectory.first > budget.centralDirectoryBytes) {
            throw LimitException(
                "Dictionary ZIP has an excessively large central directory " +
                    "(${formatBytes(centralDirectory.first)}; limit ${formatBytes(budget.centralDirectoryBytes)})"
            )
        }

        ZipFile(zip).use { archive ->
            var entries = 0
            var nameBytes = 0L
            var uncompressedTotal = 0L
            var termMetaCount = 0
            var termMetaBytes = 0L
            var tagCount = 0
            var tagBytes = 0L
            var mediaBytes = 0L

            val iterator = archive.entries()
            while (iterator.hasMoreElements()) {
                val entry = iterator.nextElement()
                if (entry.isDirectory) continue
                entries++
                if (entries > budget.entries) {
                    throw LimitException("Dictionary ZIP has more than ${budget.entries} files")
                }
                val entryNameBytes = entry.name.toByteArray(Charsets.UTF_8).size
                nameBytes += entryNameBytes
                if (entryNameBytes > budget.nameBytes || nameBytes > budget.totalNameBytes) {
                    throw LimitException("Dictionary ZIP contains an excessively long file path")
                }
                val size = entry.size
                if (size < 0L) {
                    throw LimitException("Could not determine the uncompressed size of ${entry.name}")
                }
                uncompressedTotal = checkedAdd(uncompressedTotal, size, budget.uncompressedBytes) {
                    "Dictionary expands beyond ${formatBytes(budget.uncompressedBytes)}"
                }

                val base = entry.name.substringAfterLast('/')
                when {
                    base == "index.json" -> checkEntrySize(entry.name, size, budget.indexBytes)
                    base == "styles.css" -> checkEntrySize(entry.name, size, budget.stylesBytes)
                    base.startsWith("term_bank_") || base.startsWith("term_meta_bank_") -> {
                        termMetaCount++
                        if (termMetaCount > budget.termMetaBanks) {
                            throw LimitException("Dictionary has more than ${budget.termMetaBanks} term/meta banks")
                        }
                        checkEntrySize(entry.name, size, budget.termMetaBankBytes)
                        termMetaBytes = checkedAdd(termMetaBytes, size, budget.termMetaTotalBytes) {
                            "Term/meta banks exceed ${formatBytes(budget.termMetaTotalBytes)} in total"
                        }
                    }
                    base.startsWith("tag_bank_") -> {
                        tagCount++
                        if (tagCount > budget.tagBanks) {
                            throw LimitException("Dictionary has more than ${budget.tagBanks} tag banks")
                        }
                        checkEntrySize(entry.name, size, budget.tagBankBytes)
                        tagBytes = checkedAdd(tagBytes, size, budget.tagTotalBytes) {
                            "Tag banks exceed ${formatBytes(budget.tagTotalBytes)} in total"
                        }
                    }
                    else -> {
                        checkEntrySize(entry.name, size, budget.mediaFileBytes)
                        mediaBytes = checkedAdd(mediaBytes, size, budget.mediaTotalBytes) {
                            "Dictionary media exceeds ${formatBytes(budget.mediaTotalBytes)} in total"
                        }
                    }
                }
            }
        }
    }

    /** Checks EOCD metadata before ZipFile allocates central-directory entries. */
    private fun inspectCentralDirectory(zip: File): Pair<Long, Long> = RandomAccessFile(zip, "r").use { file ->
        val tailSize = minOf(file.length(), 22L + 65_535L).toInt()
        if (tailSize < 22) throw LimitException("Not a valid ZIP archive")
        val tail = ByteArray(tailSize)
        file.seek(file.length() - tailSize)
        file.readFully(tail)

        var eocdOffset = -1
        for (i in tail.size - 22 downTo 0) {
            if (u32(tail, i) == EOCD_SIGNATURE) {
                val commentLength = u16(tail, i + 20)
                if (i + 22 + commentLength == tail.size) {
                    eocdOffset = i
                    break
                }
            }
        }
        if (eocdOffset < 0) throw LimitException("Not a valid ZIP archive (end record missing)")

        val entries = u16(tail, eocdOffset + 10).toLong()
        val directoryBytes = u32(tail, eocdOffset + 12)
        if (entries != ZIP64_ENTRY_SENTINEL && directoryBytes != ZIP64_SENTINEL) {
            return entries.takeIf { it == u16(tail, eocdOffset + 8).toLong() }
                ?.let { directoryBytes to it }
                ?: throw LimitException("ZIP archive has inconsistent entry counts")
        }

        val absoluteEocd = file.length() - tailSize + eocdOffset
        if (absoluteEocd < 20) throw LimitException("Invalid ZIP64 end record")
        file.seek(absoluteEocd - 20)
        val locator = ByteArray(20)
        file.readFully(locator)
        if (u32(locator, 0) != ZIP64_LOCATOR_SIGNATURE) {
            throw LimitException("ZIP64 archive is missing its end locator")
        }
        val zip64Offset = u64(locator, 8)
        if (zip64Offset < 0L || zip64Offset + 56L > file.length()) {
            throw LimitException("Invalid ZIP64 central-directory metadata")
        }
        file.seek(zip64Offset)
        val zip64 = ByteArray(56)
        file.readFully(zip64)
        if (u32(zip64, 0) != ZIP64_EOCD_SIGNATURE) {
            throw LimitException("Invalid ZIP64 end record")
        }
        val totalEntries = u64(zip64, 32)
        val totalDirectoryBytes = u64(zip64, 40)
        if (totalEntries < 0L || totalDirectoryBytes < 0L) {
            throw LimitException("ZIP64 metadata exceeds supported numeric limits")
        }
        totalDirectoryBytes to totalEntries
    }

    private fun u16(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xff) or ((bytes[offset + 1].toInt() and 0xff) shl 8)

    private fun u32(bytes: ByteArray, offset: Int): Long =
        (u16(bytes, offset).toLong() and 0xffffL) or ((u16(bytes, offset + 2).toLong() and 0xffffL) shl 16)

    private fun u64(bytes: ByteArray, offset: Int): Long =
        u32(bytes, offset) or (u32(bytes, offset + 4) shl 32)

    private fun checkEntrySize(name: String, size: Long, limit: Long) {
        if (size > limit) {
            throw LimitException("$name expands to ${formatBytes(size)}; the per-file limit is ${formatBytes(limit)}")
        }
    }

    private inline fun checkedAdd(
        current: Long,
        added: Long,
        limit: Long,
        message: () -> String
    ): Long {
        if (added > limit - current) throw LimitException(message())
        return current + added
    }

    private fun formatBytes(bytes: Long): String {
        val mib = 1024L * 1024
        return if (bytes >= mib) "${bytes / mib} MiB" else "${bytes / 1024} KiB"
    }

    private const val EOCD_SIGNATURE = 0x06054b50L
    private const val ZIP64_LOCATOR_SIGNATURE = 0x07064b50L
    private const val ZIP64_EOCD_SIGNATURE = 0x06064b50L
    private const val ZIP64_ENTRY_SENTINEL = 0xffffL
    private const val ZIP64_SENTINEL = 0xffff_ffffL
}
