package app.mangajisho

import app.mangajisho.net.BoundedStreams
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BoundedStreamsTest {
    @Test
    fun acceptsExactlyTheLimit() {
        val bytes = byteArrayOf(1, 2, 3, 4)
        assertArrayEquals(bytes, BoundedStreams.readBytes(ByteArrayInputStream(bytes), 4, 4))
    }

    @Test
    fun rejectsAnOversizedAdvertisedLengthBeforeReading() {
        val input = object : ByteArrayInputStream(byteArrayOf(1)) {
            override fun read(): Int = error("must reject before reading")
            override fun read(b: ByteArray, off: Int, len: Int): Int = error("must reject before reading")
        }
        assertThrows(BoundedStreams.SizeLimitExceededException::class.java) {
            BoundedStreams.readBytes(input, maxBytes = 4, contentLength = 5)
        }
    }

    @Test
    fun rejectsActualBytesWhenLengthIsUnknown() {
        val error = assertThrows(BoundedStreams.SizeLimitExceededException::class.java) {
            BoundedStreams.readBytes(ByteArrayInputStream(ByteArray(9)), maxBytes = 8)
        }
        assertEquals(8L, error.maxBytes)
        assertEquals(9L, error.actualAtLeast)
    }

    @Test
    fun copyDoesNotWriteTheChunkThatWouldCrossTheLimit() {
        val output = ByteArrayOutputStream()
        assertThrows(BoundedStreams.SizeLimitExceededException::class.java) {
            BoundedStreams.copy(ByteArrayInputStream(ByteArray(20_000)), output, maxBytes = 10)
        }
        assertEquals(0, output.size())
    }
}
