package app.mangajisho

import app.mangajisho.dictionary.ProgressiveLookup
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgressiveLookupTest {

    @Test
    fun returnsFirstResultWithoutMovingTheOffset() = runBlocking {
        val requested = mutableListOf<String>()
        val result = ProgressiveLookup.lookup("語を読む") { candidate ->
            requested += candidate
            if (candidate.startsWith("語")) listOf("語") else emptyList()
        }

        assertEquals(0, result.offset)
        assertEquals(listOf("語"), result.results)
        assertEquals(listOf("語を読む"), requested)
    }

    @Test
    fun advancesOneCharacterAtATimeUntilTheLookupMatches() = runBlocking {
        val requested = mutableListOf<String>()
        val result = ProgressiveLookup.lookup("「あい語を読む") { candidate ->
            requested += candidate
            if (candidate.startsWith("語")) listOf("語") else emptyList()
        }

        assertEquals(3, result.offset)
        assertEquals(listOf("語"), result.results)
        assertEquals(
            listOf("「あい語を読む", "あい語を読む", "い語を読む", "語を読む"),
            requested
        )
    }

    @Test
    fun fallsBackToTheOriginalOffsetWhenNothingMatches() = runBlocking {
        val result = ProgressiveLookup.lookup("「あい") { emptyList<String>() }

        assertEquals(0, result.offset)
        assertTrue(result.results.isEmpty())
    }

    @Test
    fun advancesByWholeCodePoints() = runBlocking {
        val text = "\uD842\uDFB7語"
        val result = ProgressiveLookup.lookup(text) { candidate ->
            if (candidate.startsWith("語")) listOf("語") else emptyList()
        }

        assertEquals(2, result.offset)
        assertEquals(listOf("語"), result.results)
    }

    @Test
    fun emptyTextNeverCallsTheLookup() = runBlocking {
        var calls = 0
        val result = ProgressiveLookup.lookup("") {
            calls++
            listOf("unexpected")
        }

        assertEquals(0, result.offset)
        assertTrue(result.results.isEmpty())
        assertEquals(0, calls)
    }
}
