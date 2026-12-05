package app.mangajisho

import app.mangajisho.anki.AnkiSettings
import app.mangajisho.anki.backend.AnkiConnectBackend
import app.mangajisho.anki.backend.AnkiException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnkiConnectSecurityTest {

    @Test
    fun httpRequiresTheExplicitOptInBeforeTransportRuns() = runBlocking {
        var transportCalled = false
        val backend = AnkiConnectBackend(
            server = { "http://192.168.1.10:8765" },
            transport = { _, _ ->
                transportCalled = true
                """{"result":6,"error":null}"""
            }
        )

        val error = runCatching { backend.version() }.exceptionOrNull()
        assertTrue(error is AnkiException)
        assertTrue(error?.message.orEmpty().contains("HTTP is disabled"))
        assertFalse(transportCalled)
    }

    @Test
    fun optedInHttpAndHttpsReachTheConfiguredTransport() = runBlocking {
        val urls = mutableListOf<String>()
        val http = AnkiConnectBackend(
            server = { "http://anki.local:8765/" },
            transport = { url, _ ->
                urls += url
                """{"result":6,"error":null}"""
            },
            allowInsecureHttp = { true }
        )
        val https = AnkiConnectBackend(
            server = { "https://anki.example:8765" },
            transport = { url, _ ->
                urls += url
                """{"result":6,"error":null}"""
            }
        )

        assertEquals(6, http.version())
        assertEquals(6, https.version())
        assertEquals(listOf("http://anki.local:8765", "https://anki.example:8765"), urls)
    }

    @Test
    fun unsupportedSchemesAreRejectedEvenWhenHttpIsEnabled() = runBlocking {
        val backend = AnkiConnectBackend(
            server = { "file:///tmp/anki" },
            transport = { _, _ -> """{"result":6,"error":null}""" },
            allowInsecureHttp = { true }
        )

        val error = runCatching { backend.version() }.exceptionOrNull()
        assertTrue(error is AnkiException)
        assertTrue(error?.message.orEmpty().contains("Unsupported AnkiConnect URL scheme"))
    }

    @Test
    fun httpOptInIsPersistedAndAbsentLegacyValuesStayDisabled() {
        val defaults = AnkiSettings()
        assertFalse(defaults.allowInsecureHttp)
        assertFalse(
            AnkiSettings.fromJson(
                """{"backend":"ANKICONNECT","server":"http://127.0.0.1:8765"}"""
            ).allowInsecureHttp
        )
        assertTrue(
            AnkiSettings.parseOrNull(defaults.copy(allowInsecureHttp = true).toJson().toString())!!
                .allowInsecureHttp
        )
    }
}
