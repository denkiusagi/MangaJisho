package com.du.mangajisho.anki.backend

import android.content.Context
import com.du.mangajisho.anki.AnkiBackendKind
import com.du.mangajisho.anki.AnkiSettings

/**
 * Picks the transport: explicit override wins, otherwise AUTO prefers the
 * AnkiDroid provider when installed and falls back to AnkiConnect.
 */
object BackendSelector {

    data class Selection(
        val backend: AnkiBackend,
        val kind: AnkiBackendKind,
        val reason: String
    )

    fun select(
        context: Context,
        settings: AnkiSettings,
        connectBackend: AnkiBackend = AnkiConnectBackend(
            server = { settings.server },
            apiKey = { settings.apiKey }
        ),
        droidBackend: AnkiDroidBackend = AnkiDroidBackend(ContentResolverDroidProvider(context))
    ): Selection {
        // AUTO prefers AnkiDroid when its provider is present, and falls back
        // to AnkiConnect otherwise (explicit override always wins).
        val droidAvailable = droidBackend.isAvailable()
        return when (settings.backend) {
            AnkiBackendKind.ANKIDROID ->
                Selection(droidBackend, AnkiBackendKind.ANKIDROID, "explicit override")
            AnkiBackendKind.ANKICONNECT ->
                Selection(connectBackend, AnkiBackendKind.ANKICONNECT, "explicit override")
            AnkiBackendKind.AUTO ->
                if (droidAvailable) {
                    Selection(droidBackend, AnkiBackendKind.ANKIDROID, "AnkiDroid installed")
                } else {
                    Selection(connectBackend, AnkiBackendKind.ANKICONNECT, "AnkiDroid not installed")
                }
        }
    }
}
