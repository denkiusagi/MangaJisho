package app.mangajisho.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppVersionTest {

    @Test
    fun `parses plain and v-prefixed versions`() {
        assertEquals(AppVersion(0, 1, 0), AppVersion.parse("0.1.0"))
        assertEquals(AppVersion(0, 1, 0), AppVersion.parse("v0.1.0"))
        assertEquals(AppVersion(1, 12, 34), AppVersion.parse(" v1.12.34 "))
        assertEquals("v1.12.34", AppVersion(1, 12, 34).tag)
    }

    @Test
    fun `rejects non-release version names`() {
        assertNull(AppVersion.parse(null))
        assertNull(AppVersion.parse(""))
        assertNull(AppVersion.parse("v0.1"))
        assertNull(AppVersion.parse("v0.1.0-beta-abc1234"))
        assertNull(AppVersion.parse("0.1.0.1"))
        assertNull(AppVersion.parse("version"))
        assertNull(AppVersion.parse("v1.2.x"))
        assertNull(AppVersion.parse("v99999999999999999999.0.0"))
    }

    @Test
    fun `compares numerically not lexicographically`() {
        assertTrue(AppVersion.parse("0.10.0")!! > AppVersion.parse("0.9.0")!!)
        assertTrue(AppVersion.parse("1.0.0")!! > AppVersion.parse("0.99.99")!!)
        assertTrue(AppVersion.parse("0.1.1")!! > AppVersion.parse("0.1.0")!!)
        assertEquals(0, AppVersion.parse("v0.2.0")!!.compareTo(AppVersion.parse("0.2.0")!!))
    }

    @Test
    fun `sorts ascending`() {
        val sorted = listOf("0.10.0", "0.2.0", "1.0.0", "0.2.1")
            .map { AppVersion.parse(it)!! }
            .sorted()
            .map { it.toString() }
        assertEquals(listOf("0.2.0", "0.2.1", "0.10.0", "1.0.0"), sorted)
    }
}
