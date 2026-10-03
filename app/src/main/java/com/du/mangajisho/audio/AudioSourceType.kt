package com.du.mangajisho.audio

/**
 * Pronunciation-audio sources, a port of Yomitan's `AudioSourceType`
 * (`types/ext/settings.d.ts`) trimmed to the four online sources this app
 * supports. Order in [DEFAULT_ORDER] is the default priority (index 0 wins).
 *
 * - JPOD101: direct MP3 URL, no search step
 *   (`audio-downloader.js` `_getInfoJpod101`).
 * - JISHO: scrapes `https://jisho.org/search/<term>` for the
 *   `audio_<term>:<reading>` element (`_getInfoJisho`).
 * - LINGUA_LIBRE: Wikimedia Commons API search for
 *   `LL-Q...-jpn` recordings (`_getInfoLinguaLibre`, iso639_3 `jpn`).
 * - WIKTIONARY: Wikimedia Commons API search for `ja-<term>.ogg` files
 *   (`_getInfoWiktionary`, iso `ja`).
 * - JOTOBA: `jotoba.de/api/search/words` JSON API (not a Yomitan source —
 *   Jotoba re-hosts WaniKani CC BY-SA 4.0 + KanjiAlive CC BY 4.0 recordings
 *   and allows fair-use API consumption). Each word carries an `audio` path
 *   when a recording exists.
 */
enum class AudioSourceType(val id: String, val displayName: String, val description: String) {
    JPOD101(
        "jpod101",
        "JapanesePod101",
        "Direct dictionary audio (MP3)"
    ),
    JISHO(
        "jisho",
        "Jisho.org",
        "Audio from jisho.org search pages"
    ),
    LINGUA_LIBRE(
        "lingua-libre",
        "Lingua Libre",
        "Native-speaker recordings via Wikimedia Commons"
    ),
    WIKTIONARY(
        "wiktionary",
        "Wiktionary",
        "Pronunciation files via Wikimedia Commons"
    ),
    JOTOBA(
        "jotoba",
        "Jotoba",
        "WaniKani/KanjiAlive recordings via the Jotoba API"
    );

    companion object {
        /** Default priority: JapanesePod101 first, Wiktionary last. */
        val DEFAULT_ORDER: List<AudioSourceType> =
            listOf(JPOD101, JISHO, JOTOBA, LINGUA_LIBRE, WIKTIONARY)

        fun fromId(id: String?): AudioSourceType? =
            entries.firstOrNull { it.id == id }
    }
}

/** One audio source with its enabled flag (order in the list = priority). */
data class AudioSourceState(
    val type: AudioSourceType,
    val enabled: Boolean = true
)
