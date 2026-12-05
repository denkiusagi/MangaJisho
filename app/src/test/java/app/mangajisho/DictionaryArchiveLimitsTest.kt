package app.mangajisho

import app.mangajisho.dictionary.DictionaryArchiveLimits
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertThrows
import org.junit.Test

class DictionaryArchiveLimitsTest {
    @Test
    fun acceptsArchiveWithinInjectedBudget() {
        withZip("index.json" to "{}", "term_bank_1.json" to "[]") { zip ->
            DictionaryArchiveLimits.validate(
                zip,
                DictionaryArchiveLimits.Budget(
                    compressedBytes = 1024,
                    uncompressedBytes = 1024,
                    entries = 4,
                    nameBytes = 128,
                    termMetaBanks = 2,
                    termMetaBankBytes = 16,
                    termMetaTotalBytes = 32,
                    tagBanks = 2,
                    tagBankBytes = 16,
                    tagTotalBytes = 32,
                    mediaFileBytes = 16,
                    mediaTotalBytes = 32,
                    indexBytes = 16,
                    stylesBytes = 16
                )
            )
        }
    }

    @Test
    fun rejectsExpandedBankEvenWhenZipIsSmall() {
        withZip("index.json" to "{}", "term_bank_1.json" to "[${"x".repeat(128)}]") { zip ->
            assertThrows(DictionaryArchiveLimits.LimitException::class.java) {
                DictionaryArchiveLimits.validate(
                    zip,
                    DictionaryArchiveLimits.Budget(
                        compressedBytes = 1024,
                        uncompressedBytes = 1024,
                        entries = 4,
                        nameBytes = 128,
                        termMetaBanks = 2,
                        termMetaBankBytes = 32,
                        termMetaTotalBytes = 64,
                        tagBanks = 2,
                        tagBankBytes = 16,
                        tagTotalBytes = 32,
                        mediaFileBytes = 16,
                        mediaTotalBytes = 32,
                        indexBytes = 16,
                        stylesBytes = 16
                    )
                )
            }
        }
    }

    @Test
    fun rejectsExcessiveMediaTotal() {
        withZip("index.json" to "{}", "image.bin" to "123456", "font.bin" to "abcdef") { zip ->
            assertThrows(DictionaryArchiveLimits.LimitException::class.java) {
                DictionaryArchiveLimits.validate(
                    zip,
                    DictionaryArchiveLimits.Budget(
                        compressedBytes = 1024,
                        uncompressedBytes = 1024,
                        entries = 4,
                        nameBytes = 128,
                        termMetaBanks = 2,
                        termMetaBankBytes = 16,
                        termMetaTotalBytes = 32,
                        tagBanks = 2,
                        tagBankBytes = 16,
                        tagTotalBytes = 32,
                        mediaFileBytes = 8,
                        mediaTotalBytes = 10,
                        indexBytes = 16,
                        stylesBytes = 16
                    )
                )
            }
        }
    }

    @Test
    fun rejectsOversizedCentralDirectoryBeforeOpeningZipParser() {
        withZip("index.json" to "{}") { zip ->
            RandomAccessFile(zip, "rw").use { file ->
                val tail = ByteArray(22)
                file.seek(file.length() - tail.size)
                file.readFully(tail)
                // Central-directory size in the EOCD record, encoded little-endian.
                val offset = file.length() - tail.size + 12
                file.seek(offset)
                file.write(byteArrayOf(1, 0, 0, 1)) // 16 MiB + 1
            }
            assertThrows(DictionaryArchiveLimits.LimitException::class.java) {
                DictionaryArchiveLimits.validate(zip)
            }
        }
    }

    private fun withZip(vararg files: Pair<String, String>, block: (File) -> Unit) {
        val zip = kotlin.io.path.createTempFile("mj-dictionary-limits", ".zip").toFile()
        try {
            ZipOutputStream(zip.outputStream()).use { output ->
                files.forEach { (name, value) ->
                    output.putNextEntry(ZipEntry(name))
                    output.write(value.toByteArray())
                    output.closeEntry()
                }
            }
            block(zip)
        } finally {
            zip.delete()
        }
    }
}
