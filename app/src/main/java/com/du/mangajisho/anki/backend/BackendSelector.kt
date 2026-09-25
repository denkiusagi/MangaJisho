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
        // No auto mode: AnkiDroid is the default backend, AnkiConnect the
        // explicit alternative. The setting always names one of the two.
        return when (settings.backend) {
            AnkiBackendKind.ANKIDROID ->
                Selection(droidBackend, AnkiBackendKind.ANKIDROID, "AnkiDroid selected")
            AnkiBackendKind.ANKICONNECT ->
                Selection(connectBackend, AnkiBackendKind.ANKICONNECT, "AnkiConnect selected")
        }
    }
}
