package com.du.mangajisho

import com.du.mangajisho.anki.AnkiCardFormat
import com.du.mangajisho.anki.AnkiField
import com.du.mangajisho.anki.AnkiNoteContext
import com.du.mangajisho.anki.usesAudioField
import com.du.mangajisho.anki.template.AnkiTemplateEngine
import com.du.mangajisho.anki.template.buildTemplateData
import com.du.mangajisho.audio.AudioButtonRenderer
import com.du.mangajisho.audio.AudioCache
import com.du.mangajisho.audio.AudioDebugPageBuilder
import com.du.mangajisho.audio.AudioDownloader
import com.du.mangajisho.audio.AudioManager
import com.du.mangajisho.audio.AudioSourceType
import com.du.mangajisho.audio.audioBaseName
import com.du.mangajisho.audio.coerceAudioTimeoutMs
import com.du.mangajisho.audio.mapParallel
import com.du.mangajisho.dictionary.GlossaryHtmlRenderer
import com.du.mangajisho.dictionary.ResultPageBuilder
import de.manhhao.hoshi.GlossaryEntry
import de.manhhao.hoshi.LookupResult
import de.manhhao.hoshi.TermResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertArrayEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Tests for pronunciation audio: Yomitan-ported URL builders/parsers
 * (`audio-downloader.js`), the play-button link scheme, `{audio}` marker
 * detection, and the dictionary-view play button placement.
 */
class AudioTest {

    // ---- JapanesePod101 ----

    @Test
    fun jpod101UrlCarriesKanjiAndKana() {
        val url = AudioDownloader.jpod101Url("食べる", "たべる")
        assertTrue(url.startsWith("https://assets.languagepod101.com/dictionary/japanese/audiomp3.php?"))
        assertTrue(url.contains("kanji="))
        assertTrue(url.contains("kana="))
        // Encoded (not raw) term/reading.
        assertFalse(url.contains("食べる"))
    }

    @Test
    fun jpod101KanaOnlyTermDropsKanji() {
        // Mirrors `_getInfoJpod101`: pure-kana term moves to kana.
        val url = AudioDownloader.jpod101Url("ねこ", "ねこ")
        assertTrue(url.contains("kana="))
        assertFalse(url.contains("kanji="))
    }

    @Test
    fun entirelyKanaMatchesYomitan() {
        assertTrue(AudioDownloader.isEntirelyKana("ねこ"))
        assertTrue(AudioDownloader.isEntirelyKana("カタカナ"))
        assertFalse(AudioDownloader.isEntirelyKana("猫"))
        assertFalse(AudioDownloader.isEntirelyKana("ねこ!"))
        assertFalse(AudioDownloader.isEntirelyKana(""))
    }

    // ---- Jisho.org ----

    @Test
    fun jishoSearchUrlEncodesTerm() {
        assertEquals(
            "https://jisho.org/search/%E7%8C%AB",
            AudioDownloader.jishoSearchUrl("猫")
        )
    }

    @Test
    fun jishoParseFindsAudioSource() {
        val html = """
            <html><body>
            <div class="concept_light clearfix">
              <audio id="audio_猫：ねこ">
                <source src="//audio.jisho.org/japanese_words/1/ねこ.mp3" type="audio/mpeg">
              </audio>
            </div>
            </body></html>
        """.trimIndent()
        // Exact id form Yomitan looks up: audio_<term>:<reading>.
        val exact = html.replace("猫：", "猫:")
        val url = AudioDownloader.parseJishoAudio(
            exact, "猫", "ねこ", "https://jisho.org/search/%E7%8C%AB"
        )
        assertNotNull(url)
        assertTrue(url!!.startsWith("https://audio.jisho.org/"))
    }

    @Test
    fun jishoParseMissesUnknownReading() {
        val html = """<audio id="audio_猫:ねこ"><source src="//x/y.mp3"></audio>"""
        assertNull(AudioDownloader.parseJishoAudio(html, "猫", "いぬ", "https://jisho.org/search/x"))
        assertNull(AudioDownloader.parseJishoAudio("<div>no audio</div>", "猫", "ねこ", "https://jisho.org/"))
    }

    // ---- Wikimedia Commons ----

    @Test
    fun linguaLibreSearchTargetsJpnCategory() {
        val url = AudioDownloader.linguaLibreSearchUrl("ねこ")
        assertTrue(url.startsWith("https://commons.wikimedia.org/w/api.php"))
        assertTrue(url.contains("Lingua_Libre_pronunciation-jpn"))
        assertTrue(url.contains(".wav"))
    }

    @Test
    fun wiktionarySearchTargetsJaOgg() {
        val url = AudioDownloader.wiktionarySearchUrl("ねこ")
        assertTrue(url.startsWith("https://commons.wikimedia.org/w/api.php"))
        assertTrue(url.contains(".ogg"))
    }

    @Test
    fun linguaLibreFilenameValidation() {
        assertTrue(
            AudioDownloader.isValidLinguaLibreFile(
                "File:LL-Q5287 (jpn)-User123-ねこ.wav", "User123", "ねこ"
            )
        )
        assertFalse(
            AudioDownloader.isValidLinguaLibreFile(
                "File:LL-Q5287 (jpn)-User123-ねこ.wav", "Other", "ねこ"
            )
        )
        assertFalse(
            AudioDownloader.isValidLinguaLibreFile(
                "File:LL-Q5287 (fra)-User123-ねこ.wav", "User123", "ねこ"
            )
        )
    }

    @Test
    fun wiktionaryFilenameValidation() {
        assertTrue(AudioDownloader.isValidWiktionaryFile("File:Ja-ねこ.ogg", "ねこ"))
        assertTrue(AudioDownloader.isValidWiktionaryFile("File:Ja-US-ねこ1.ogg", "ねこ"))
        assertFalse(AudioDownloader.isValidWiktionaryFile("File:Ja-いぬ.ogg", "ねこ"))
        assertFalse(AudioDownloader.isValidWiktionaryFile("File:En-ねこ.ogg", "ねこ"))
    }

    @Test
    fun wiktionaryDisplayNamePortsRegion() {
        // Region code becomes a parenthesised display name (Yomitan parity).
        val named = AudioDownloader.wiktionaryDisplayName("File:Ja-US-ねこ.ogg", "ねこ", "SomeUser")
        assertNotNull(named)
        assertTrue(named!!.contains("SomeUser"))
        assertEquals("SomeUser", AudioDownloader.wiktionaryDisplayName("File:Ja-ねこ.ogg", "ねこ", "SomeUser"))
        assertNull(AudioDownloader.wiktionaryDisplayName("File:Ja-いぬ.ogg", "ねこ", "SomeUser"))
    }

    @Test
    fun commonsSearchParsesTitles() {
        val json = """{"query":{"search":[{"title":"File:Ja-ねこ.ogg"},{"title":"File:Ja-いぬ.ogg"}]}}"""
        assertEquals(
            listOf("File:Ja-ねこ.ogg", "File:Ja-いぬ.ogg"),
            AudioDownloader.parseCommonsSearch(json)
        )
        assertTrue(AudioDownloader.parseCommonsSearch("not json").isEmpty())
    }

    @Test
    fun commonsFileInfoParsesBatchedTitles() {
        val json = """{"query":{"pages":{
            "1":{"title":"File:Ja-ねこ.ogg","imageinfo":[{"url":"https://u/x.ogg","user":"A"}]},
            "2":{"title":"File:Ja-いぬ.ogg","imageinfo":[{"url":"https://u/y.ogg","user":"B"}]},
            "3":{"title":"File:Missing.ogg","missing":""}
        }}}"""
        val infos = AudioDownloader.parseCommonsFileInfos(json)
        assertEquals(2, infos.size)
        assertEquals("https://u/x.ogg" to "A", infos["File:Ja-ねこ.ogg"])
        assertEquals("https://u/y.ogg" to "B", infos["File:Ja-いぬ.ogg"])
    }

    @Test
    fun commonsSearchLimitsResults() {
        assertTrue(AudioDownloader.linguaLibreSearchUrl("x").contains("srlimit=20"))
        assertTrue(AudioDownloader.wiktionarySearchUrl("x").contains("srlimit=20"))
        val batch = AudioDownloader.commonsFileInfoUrl(listOf("File:A", "File:B"))
        assertTrue(batch.contains("prop=imageinfo"))
        assertTrue(batch.contains("%7C"))
    }

    @Test
    fun commonsFileInfoParsesUrlAndUser() {
        val json = """{"query":{"pages":{"123":{"title":"File:Ja-ねこ.ogg","imageinfo":[{"url":"https://upload.wikimedia.org/x.ogg","user":"SomeUser"}]}}}}"""
        assertEquals(
            "https://upload.wikimedia.org/x.ogg" to "SomeUser",
            AudioDownloader.parseCommonsFileInfo(json)
        )
        assertNull(AudioDownloader.parseCommonsFileInfo("{}"))
    }

    // ---- Button scheme ----

    @Test
    fun audioActionRoundTripsEntryIndex() {
        val html = AudioButtonRenderer.renderButton(3)
        assertTrue(html.contains("mangajisho-audio://play?entry=3"))
        assertTrue(html.contains("class=\"mj-audio-button\""))
        assertEquals(3, AudioButtonRenderer.parseAudioAction("mangajisho-audio://play?entry=3"))
        assertNull(AudioButtonRenderer.parseAudioAction("mangajisho-anki://add?entry=3&format=0"))
        assertNull(AudioButtonRenderer.parseAudioAction("https://example.test/"))
    }

    // ---- Anki marker ----

    @Test
    fun audioMarkerDetection() {
        assertTrue(AudioManager.usesAudioMarker(listOf("{expression}", "{audio}")))
        assertFalse(AudioManager.usesAudioMarker(listOf("{expression}", "{reading}")))
        assertFalse(AudioManager.usesAudioMarker(emptyList()))
    }

    /**
     * The prefetch that overlaps the screenshot picker and the add that decides
     * whether to upload must agree: when a format has no `{audio}`, nothing may
     * go to the network. Previously the add skipped it but the prefetch did not,
     * so every card add paid up to five source lookups for audio it discarded.
     */
    @Test
    fun formatAudioFieldGateMatchesMarkerDetection() {
        fun format(vararg fields: Pair<String, String>) = AnkiCardFormat(
            deck = "Japanese",
            model = "Jitendex",
            fields = fields.associate { it.first to AnkiField(it.second) }
        )

        // No `{audio}`: the prefetch must be skipped.
        assertFalse(
            format(
                "Expression" to "{expression}",
                "Meaning" to "{glossary}",
                "Picture" to "{screenshot}"
            ).usesAudioField()
        )
        // With `{audio}` anywhere in the format: prefetch runs.
        assertTrue(
            format(
                "Expression" to "{expression}",
                "Audio" to "{audio}",
                "Meaning" to "{glossary}"
            ).usesAudioField()
        )
        // Empty/unconfigured formats must not trigger a download either.
        assertFalse(AnkiCardFormat().usesAudioField())
        assertFalse(format().usesAudioField())
        // Near-misses must not count as the real marker.
        assertFalse(format("X" to "{audio-pronunciation}").usesAudioField())
        assertFalse(format("X" to "audio").usesAudioField())
    }

    @Test
    fun defaultOrderMatchesSpec() {
        assertEquals(
            listOf(
                AudioSourceType.JPOD101,
                AudioSourceType.JISHO,
                AudioSourceType.JOTOBA,
                AudioSourceType.LINGUA_LIBRE,
                AudioSourceType.WIKTIONARY
            ),
            AudioSourceType.DEFAULT_ORDER
        )
    }

    // ---- Dictionary view placement ----

    private fun sampleResult() = LookupResult(
        matched = "食べる",
        deinflected = "食べる",
        process = arrayOf(),
        term = TermResult(
            expression = "食べる",
            reading = "たべる",
            rules = "",
            score = 0,
            glossaries = arrayOf(GlossaryEntry("Jitendex", "[\"to eat\"]", "", "")),
            frequencies = arrayOf(),
            pitches = arrayOf()
        ),
        preprocessorSteps = 0
    )

    @Test
    fun audioButtonSitsRightOfAnkiButtons() {
        val html = runBlocking {
            ResultPageBuilder.build(
                listOf(sampleResult()),
                emptyMap(),
                { _, _ -> null },
                { title -> listOf(title) },
                darkMode = true,
                backgroundColor = "#1E1E1E",
                mediaLoader = { _, _ -> null },
                anki = com.du.mangajisho.anki.AnkiRenderContext(
                    enabled = true,
                    buttonsForEntry = {
                        listOf(
                            com.du.mangajisho.anki.AnkiButtonRenderer.Button(
                                0,
                                com.du.mangajisho.anki.AnkiButtonState(
                                    0, com.du.mangajisho.anki.ButtonMode.ADD
                                ),
                                "MangaJisho",
                                com.du.mangajisho.anki.AddNoteIcon.FILLED
                            )
                        )
                    }
                ),
                audioEnabled = true
            )
        }
        val ankiAt = html.indexOf("<div class=\"note-actions-container\"")
        val audioAt = html.indexOf("class=\"mj-audio-button\"")
        assertTrue(ankiAt >= 0 && audioAt > ankiAt)
        // Same .actions row, before the headword.
        val actionsAt = html.indexOf("<div class=\"actions\">")
        val headwordAt = html.indexOf("<div class=\"headword-list\"")
        assertTrue(actionsAt >= 0 && actionsAt < ankiAt && audioAt < headwordAt)
        // Widened spacing + audio CSS ship with the page.
        assertTrue(html.contains("gap: 8px;"))
        assertTrue(html.contains(".mj-audio-button {"))
    }

    @Test
    fun audioButtonRendersWithoutAnki() {
        val html = runBlocking {
            ResultPageBuilder.build(
                listOf(sampleResult()),
                emptyMap(),
                { _, _ -> null },
                { title -> listOf(title) },
                darkMode = true,
                backgroundColor = "#1E1E1E",
                mediaLoader = { _, _ -> null },
                audioEnabled = true
            )
        }
        assertTrue(html.contains("mangajisho-audio://play?entry=0"))
    }

    @Test
    fun audioButtonStates() {
        val idle = AudioButtonRenderer.renderButton(0)
        assertTrue(idle.contains("data-mode=\"idle\""))
        assertTrue(idle.contains("mj-audio-glyph"))
        val loading = AudioButtonRenderer.renderButton(
            0, AudioButtonRenderer.AudioPlayState.LOADING
        )
        assertTrue(loading.contains("data-mode=\"loading\""))
        assertTrue(loading.contains("class=\"mj-spinner\""))
        assertFalse(loading.contains("mj-audio-glyph"))
        val error = AudioButtonRenderer.renderButton(
            0, AudioButtonRenderer.AudioPlayState.ERROR
        )
        assertTrue(error.contains("data-mode=\"error\""))
        // Crossed speaker: glyph stays, CSS overlays the cross.
        assertTrue(error.contains("mj-audio-glyph"))
    }

    @Test
    fun audioStatesRenderInPage() {
        val html = runBlocking {
            ResultPageBuilder.build(
                listOf(sampleResult()),
                emptyMap(),
                { _, _ -> null },
                { title -> listOf(title) },
                darkMode = true,
                backgroundColor = "#1E1E1E",
                mediaLoader = { _, _ -> null },
                audioEnabled = true,
                audioStates = mapOf(0 to AudioButtonRenderer.AudioPlayState.ERROR)
            )
        }
        assertTrue(html.contains("data-mode=\"error\""))
        assertTrue(html.contains("@keyframes mj-spin"))
        assertTrue(html.contains(".mj-spinner {"))
        assertTrue(html.contains(".mj-audio-button[data-mode=error]::after"))
    }

    @Test
    fun noAudioButtonByDefault() {
        val html = runBlocking {
            ResultPageBuilder.build(
                listOf(sampleResult()),
                emptyMap(),
                { _, _ -> null },
                { title -> listOf(title) },
                darkMode = true,
                backgroundColor = "#1E1E1E",
                mediaLoader = { _, _ -> null }
            )
        }
        // Default: no audio markup leaks in (base CSS always ships the
        // button styles, like the Anki ones).
        assertFalse(html.contains("mangajisho-audio://"))
        assertFalse(html.contains("<div class=\"audio-button-container\""))
    }

    // ---- AudioCache (temporary disk cache) ----

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun resolvedCacheRoundTrips() = runBlocking {
        val dir = tempFolder.newFolder("audio")
        val cache = AudioCache(dir)
        assertNull(cache.getResolved("ねこ", "ねこ", "jpod101"))
        cache.putResolved(
            "ねこ", "ねこ", "jpod101",
            listOf(AudioCache.ResolvedAudio("jpod101", "https://x/y.mp3", null))
        )
        val hit = cache.getResolved("ねこ", "ねこ", "jpod101")
        assertNotNull(hit)
        assertEquals(listOf("https://x/y.mp3"), hit!!.map { it.url })
        // Other sources/terms miss independently.
        assertNull(cache.getResolved("ねこ", "ねこ", "jisho"))
        assertNull(cache.getResolved("いぬ", "いぬ", "jpod101"))
        // Survives a new instance over the same dir (the restart case).
        val reopened = AudioCache(dir)
        assertEquals(
            listOf("https://x/y.mp3"),
            reopened.getResolved("ねこ", "ねこ", "jpod101")!!.map { it.url }
        )
    }

    @Test
    fun resolvedCacheExpires() = runBlocking {
        val dir = tempFolder.newFolder("audio")
        val cache = AudioCache(dir)
        val old = System.currentTimeMillis() - AudioCache.RESOLVED_TTL_MS - 1000
        cache.putResolved(
            "ねこ", "ねこ", "jpod101",
            listOf(AudioCache.ResolvedAudio("jpod101", "https://x/y.mp3", null)),
            nowMs = old
        )
        assertNull(cache.getResolved("ねこ", "ねこ", "jpod101"))
    }

    @Test
    fun emptyResultsExpireFaster() = runBlocking {
        val cache = AudioCache(tempFolder.newFolder("audio"))
        val now = System.currentTimeMillis()
        cache.putResolved("いぬ", "いぬ", "jisho", emptyList(), nowMs = now)
        // Fresh miss is a hit (empty list): no API call needed.
        assertNotNull(cache.getResolved("いぬ", "いぬ", "jisho", nowMs = now))
        assertTrue(cache.getResolved("いぬ", "いぬ", "jisho", nowMs = now)!!.isEmpty())
        // Past the short miss TTL it resolves again; positives last longer.
        assertNull(
            cache.getResolved("いぬ", "いぬ", "jisho", nowMs = now + AudioCache.EMPTY_TTL_MS + 1000)
        )
        cache.putResolved(
            "ねこ", "ねこ", "jpod101",
            listOf(AudioCache.ResolvedAudio("jpod101", "https://x/y.mp3", null)),
            nowMs = now
        )
        assertNotNull(
            cache.getResolved("ねこ", "ねこ", "jpod101", nowMs = now + AudioCache.EMPTY_TTL_MS + 1000)
        )
    }

    @Test
    fun audioMarkerRendersSoundTag() = runBlocking {
        val source = listOf(
            java.io.File("app/src/main/assets/anki/default-field-templates.handlebars"),
            java.io.File("src/main/assets/anki/default-field-templates.handlebars")
        ).firstOrNull { it.isFile }?.readText()
            ?: throw AssertionError("default template asset not found")
        val engine = AnkiTemplateEngine()
        val context = AnkiNoteContext(fullQuery = "食べる", sentence = "食べる")
        val errors = mutableListOf<String>()
        val withAudio = buildTemplateData(
            sampleResult(), context, audioFileName = "ねこ_ねこ.mp3"
        )
        assertEquals("[sound:ねこ_ねこ.mp3]", engine.renderField("{audio}", source, withAudio, errors))
        assertTrue(errors.isEmpty())
        // No audio resolved: the marker renders empty (never an error).
        val without = buildTemplateData(sampleResult(), context)
        assertEquals("", engine.renderField("{audio}", source, without, errors))
        assertTrue(errors.isEmpty())
    }

    // ---- Per-source resolution (canned fetch, no network) ----

    private fun commonsFetch(searchJson: String, fileJson: String): suspend (String) -> String =
        { url ->
            if ("prop=imageinfo" in url) fileJson else searchJson
        }

    @Test
    fun jishoSourceResolvesSingleUrl() = runBlocking {
        val html = """<audio id="audio_猫:ねこ"><source src="//audio.jisho.org/x.mp3"></audio>"""
        val infos = AudioDownloader.resolveSourceInfos("猫", "ねこ", AudioSourceType.JISHO, fetch = { html })
        assertEquals(listOf("https://audio.jisho.org/x.mp3"), infos.map { it.url })
        val miss = AudioDownloader.resolveSourceInfos("猫", "いぬ", AudioSourceType.JISHO, fetch = { html })
        assertTrue(miss.isEmpty())
    }

    @Test
    fun linguaLibreSourceResolvesUploader() = runBlocking {
        val search = """{"query":{"search":[{"title":"File:LL-Q5287 (jpn)-User123-ねこ.wav"}]}}"""
        val file = """{"query":{"pages":{"1":{"title":"File:LL-Q5287 (jpn)-User123-ねこ.wav","imageinfo":[{"url":"https://upload.wikimedia.org/ねこ.wav","user":"User123"}]}}}}"""
        val infos = AudioDownloader.resolveSourceInfos(
            "ねこ", "ねこ", AudioSourceType.LINGUA_LIBRE, fetch = commonsFetch(search, file)
        )
        assertEquals(1, infos.size)
        assertEquals("https://upload.wikimedia.org/ねこ.wav", infos[0].url)
        assertEquals("User123", infos[0].name)
    }

    @Test
    fun wiktionarySourceResolvesRegionName() = runBlocking {
        val search = """{"query":{"search":[{"title":"File:Ja-US-ねこ.ogg"},{"title":"File:Ja-いぬ.ogg"}]}}"""
        val file = """{"query":{"pages":{"1":{"title":"File:Ja-US-ねこ.ogg","imageinfo":[{"url":"https://upload.wikimedia.org/ねこ.ogg","user":"SomeUser"}]}}}}"""
        val infos = AudioDownloader.resolveSourceInfos(
            "ねこ", "ねこ", AudioSourceType.WIKTIONARY, fetch = commonsFetch(search, file)
        )
        // Only the ねこ file validates; the いぬ title is rejected.
        assertEquals(1, infos.size)
        assertEquals("https://upload.wikimedia.org/ねこ.ogg", infos[0].url)
        assertTrue(infos[0].name!!.contains("SomeUser"))
    }

    // ---- Jotoba (keyless JSON API) ----

    private fun jotobaWord(kana: String, kanji: String, audio: String?): String {
        val audioJson = if (audio == null) "null" else "\"$audio\""
        return """{"reading":{"kana":"$kana","kanji":"$kanji","furigana":""},"common":true,"senses":[],"audio":$audioJson}"""
    }

    @Test
    fun jotobaRequestTargetsWordsEndpoint() {
        assertEquals("https://jotoba.de/api/search/words", AudioDownloader.jotobaSearchUrl())
        val body = AudioDownloader.jotobaRequestBody("猫")
        assertTrue(body.contains("\"query\""))
        assertTrue(body.contains("猫"))
    }

    @Test
    fun jotobaSourceMatchesExpressionAndReading() = runBlocking {
        val json = """{"words":[${jotobaWord("はしる", "走る", "/assets/audio/走る【はしる】.ogg")}]}"""
        val infos = AudioDownloader.resolveSourceInfos(
            "走る", "はしる", AudioSourceType.JOTOBA,
            fetch = { throw AssertionError("jotoba must POST, not GET") },
            post = { _, _ -> json }
        )
        assertEquals(
            listOf("https://jotoba.de/assets/audio/走る【はしる】.ogg"),
            infos.map { it.url }
        )
    }

    @Test
    fun jotobaSourceMatchesKanaOnlyTerm() = runBlocking {
        val json = """{"words":[${jotobaWord("ねこ", "", "/audio/ねこ.ogg")}]}"""
        val infos = AudioDownloader.parseJotobaAudio(json, "ねこ", "ねこ")
        assertEquals(listOf("https://jotoba.de/audio/ねこ.ogg"), infos.map { it.url })
    }

    @Test
    fun jotobaSourceSkipsMismatchesAndMissingAudio() {
        val json = """{"words":[
            ${jotobaWord("はしる", "走る", null)},
            ${jotobaWord("はしる", "走る", "/assets/audio/走る【はしる】.ogg")},
            ${jotobaWord("とぶ", "飛ぶ", "/assets/audio/飛ぶ【とぶ】.ogg")}
        ]}""".replace("\n", "")
        // Wrong reading: nothing matches.
        assertTrue(AudioDownloader.parseJotobaAudio(json, "走る", "よむ").isEmpty())
        // Wrong term: nothing matches.
        assertTrue(AudioDownloader.parseJotobaAudio(json, "猫", "ねこ").isEmpty())
        // Matching entry without audio is skipped; the one with audio wins.
        val infos = AudioDownloader.parseJotobaAudio(json, "走る", "はしる")
        assertEquals(1, infos.size)
        assertTrue(infos[0].url.endsWith("走る【はしる】.ogg"))
    }

    @Test
    fun jotobaSourceToleratesBlankReadingAndBadJson() {
        val json = """{"words":[${jotobaWord("ねこ", "猫", "/audio/ねこ.ogg")}]}"""
        // Blank reading: expression match alone is enough.
        assertEquals(1, AudioDownloader.parseJotobaAudio(json, "猫", "").size)
        assertTrue(AudioDownloader.parseJotobaAudio("not json", "猫", "ねこ").isEmpty())
        assertTrue(AudioDownloader.parseJotobaAudio("{}", "猫", "ねこ").isEmpty())
        assertTrue(AudioDownloader.parseJotobaAudio("""{"words":[]}""", "猫", "ねこ").isEmpty())
    }

    @Test
    fun jpod101SourceNeedsNoFetch() = runBlocking {
        var fetched = false
        val infos = AudioDownloader.resolveSourceInfos("食べる", "たべる", AudioSourceType.JPOD101, fetch = {
            fetched = true
            throw AssertionError("jpod101 must not fetch")
        })
        assertFalse(fetched)
        assertEquals(1, infos.size)
        assertTrue(infos[0].url.startsWith("https://assets.languagepod101.com/"))
    }

    @Test
    fun audioFileNameFollowsScheme() {
        // Yomitan-style: service-stamped + timestamped, never word-named, no extension.
        assertEquals(
            "mangajisho_audio_jpod101_19700101_000000_000",
            audioBaseName("jpod101", 0L)
        )
        assertTrue(audioBaseName("lingua-libre").startsWith("mangajisho_audio_lingua-libre_"))
    }

    // ---- Audio debug view ----

    @Test
    fun debugActionRoundTrips() {
        val open = AudioButtonRenderer.renderDebugButton(2)
        assertTrue(open.contains("mangajisho-audio-debug://open?entry=2"))
        assertTrue(open.contains("class=\"mj-audio-debug-button\""))
        assertEquals(
            AudioButtonRenderer.DebugAction.Open(2),
            AudioButtonRenderer.parseAudioDebugAction("mangajisho-audio-debug://open?entry=2")
        )
        val play = AudioButtonRenderer.renderDebugPlayButton(2, "jisho", 1)
        assertTrue(play.contains("mangajisho-audio-debug://play?entry=2&source=jisho&index=1"))
        assertEquals(
            AudioButtonRenderer.DebugAction.Play(2, "jisho", 1),
            AudioButtonRenderer.parseAudioDebugAction(
                "mangajisho-audio-debug://play?entry=2&source=jisho&index=1"
            )
        )
        assertNull(AudioButtonRenderer.parseAudioDebugAction("mangajisho-audio://play?entry=2"))
        assertNull(
            AudioButtonRenderer.parseAudioDebugAction("mangajisho-audio-debug://play?entry=2")
        )
        assertNull(
            AudioButtonRenderer.parseAudioDebugAction("mangajisho-audio-debug://open?entry=x")
        )
    }

    @Test
    fun debugPageListsAllSourcesPlayable() {
        val html = AudioDebugPageBuilder.build(
            term = "食べる",
            reading = "たべる",
            entryIndex = 0,
            sources = AudioSourceType.DEFAULT_ORDER.mapIndexed { i, type ->
                AudioDebugPageBuilder.DebugSource(
                    type = type,
                    enabled = i < 2,
                    infos = if (type == AudioSourceType.JPOD101) {
                        listOf(AudioDownloader.AudioInfo("https://x/y.mp3", null))
                    } else {
                        emptyList()
                    },
                    error = null
                )
            },
            darkMode = true,
            backgroundColor = "#1E1E1E"
        )
        // Every source has a section, in order, with its display name.
        var lastAt = -1
        AudioSourceType.DEFAULT_ORDER.forEach { type ->
            val at = html.indexOf("data-source=\"${type.id}\"")
            assertTrue(at > lastAt)
            lastAt = at
            assertTrue(html.contains(type.displayName))
        }
        // Playable item links back with entry+source+index; disabled tagged.
        assertTrue(html.contains("mangajisho-audio-debug://play?entry=0&source=jpod101&index=0"))
        assertTrue(html.contains(">disabled<"))
        assertTrue(html.contains("1 recording"))
        assertTrue(html.contains("no recordings"))
    }

    @Test
    fun debugPageShowsErrors() {
        val html = AudioDebugPageBuilder.build(
            term = "x", reading = "", entryIndex = 3,
            sources = listOf(
                AudioDebugPageBuilder.DebugSource(AudioSourceType.JISHO, true, null, "boom")
            ),
            darkMode = false, backgroundColor = "#ffffff"
        )
        assertTrue(html.contains("boom"))
        assertTrue(html.contains("error"))
    }

    @Test
    fun debugButtonSitsLeftOfAnkiButtons() {
        val html = runBlocking {
            ResultPageBuilder.build(
                listOf(sampleResult()),
                emptyMap(),
                { _, _ -> null },
                { title -> listOf(title) },
                darkMode = true,
                backgroundColor = "#1E1E1E",
                mediaLoader = { _, _ -> null },
                anki = com.du.mangajisho.anki.AnkiRenderContext(
                    enabled = true,
                    buttonsForEntry = {
                        listOf(
                            com.du.mangajisho.anki.AnkiButtonRenderer.Button(
                                0,
                                com.du.mangajisho.anki.AnkiButtonState(
                                    0, com.du.mangajisho.anki.ButtonMode.ADD
                                ),
                                "MangaJisho",
                                com.du.mangajisho.anki.AddNoteIcon.FILLED
                            )
                        )
                    }
                ),
                audioDebug = true
            )
        }
        val debugAt = html.indexOf("class=\"mj-audio-debug-button\"")
        val ankiAt = html.indexOf("<div class=\"note-actions-container\"")
        assertTrue(debugAt >= 0 && ankiAt > debugAt)
        assertTrue(html.contains(".mj-audio-debug-button {"))
    }

    @Test
    fun debugButtonRendersOwnLoadingState() {
        val idle = AudioButtonRenderer.renderDebugButton(0)
        assertTrue(idle.contains("class=\"mj-audio-debug-button\""))
        assertTrue(idle.contains("mj-audio-debug-glyph"))
        assertFalse(idle.contains("mj-spinner"))
        val loading = AudioButtonRenderer.renderDebugButton(0, loading = true)
        assertTrue(loading.contains("class=\"mj-audio-debug-button\""))
        assertTrue(loading.contains("mj-spinner"))
        assertFalse(loading.contains("mj-audio-debug-glyph"))
    }

    @Test
    fun playAndDebugButtonsPatchIndependently() = runBlocking {
        // Regression: both buttons used to share `.audio-button-container`,
        // so patching the play state (throbber) overwrote the debug button.
        val html = ResultPageBuilder.build(
            listOf(sampleResult()),
            emptyMap(),
            { _, _ -> null },
            { title -> listOf(title) },
            darkMode = true,
            backgroundColor = "#1E1E1E",
            mediaLoader = { _, _ -> null },
            audioEnabled = true,
            audioDebug = true
        )
        assertEquals(1, html.split("audio-button-container\"").size - 1)
        assertEquals(1, html.split("audio-debug-button-container\"").size - 1)
        // Each patch function targets exactly its own container class.
        val patchAudio = html.substringAfter("window.mjPatchAudio =")
        assertTrue(patchAudio.contains(".audio-button-container"))
        assertFalse(patchAudio.substringBefore("window.mjPatchAudioDebug =").contains("audio-debug-button-container"))
        val patchDebug = html.substringAfter("window.mjPatchAudioDebug =")
        assertTrue(patchDebug.contains(".audio-debug-button-container"))
        assertFalse(patchDebug.contains(".audio-button-container[data-entry"))
    }

    // ---- Script sanitization (JS-off by default, own scripts only) ----

    @Test
    fun sanitizeHrefKeepsSafeLinks() {
        assertEquals("?query=ねこ", GlossaryHtmlRenderer.sanitizeHref("?query=ねこ"))
        assertEquals("https://example.test/x", GlossaryHtmlRenderer.sanitizeHref("https://example.test/x"))
        // Scheme match is case-insensitive; the URL itself is kept verbatim.
        assertEquals("HTTP://example.test/x", GlossaryHtmlRenderer.sanitizeHref("HTTP://example.test/x"))
        assertNull(GlossaryHtmlRenderer.sanitizeHref("javascript:alert(1)"))
        assertNull(GlossaryHtmlRenderer.sanitizeHref("  \tjavascript:alert(1)"))
        assertNull(GlossaryHtmlRenderer.sanitizeHref("JaVaScRiPt:alert(1)"))
        assertNull(GlossaryHtmlRenderer.sanitizeHref("data:text/html,<script>alert(1)</script>"))
        assertNull(GlossaryHtmlRenderer.sanitizeHref("vbscript:msgbox(1)"))
        assertNull(GlossaryHtmlRenderer.sanitizeHref("file:///etc/passwd"))
        assertNull(GlossaryHtmlRenderer.sanitizeHref("//example.test/x"))
        assertNull(GlossaryHtmlRenderer.sanitizeHref(""))
    }

    private fun linkGlossary(href: String): String =
        """[{"type": "structured-content", "content": [{"tag": "a", "href": "$href", "content": "x"}]}]"""

    @Test
    fun renderStripsScriptCapableHrefsByDefault() = runBlocking {
        for (item in GlossaryHtmlRenderer.parseItems(linkGlossary("javascript:alert(1)"))) {
            val html = GlossaryHtmlRenderer.renderGlossContent("D", item) { _, _ -> null }
            assertNotNull(html)
            assertFalse(html!!.contains("javascript:"))
            // Link text survives, href is gone.
            assertTrue(html.contains(">x<"))
            assertFalse(html.contains("href="))
        }
    }

    @Test
    fun renderKeepsHrefsForTrustedDictionaries() = runBlocking {
        for (item in GlossaryHtmlRenderer.parseItems(linkGlossary("javascript:alert(1)"))) {
            val html = GlossaryHtmlRenderer.renderGlossContent(
                "D", item, allowScripts = true, mediaLoader = { _, _ -> null }
            )
            assertNotNull(html)
            assertTrue(html!!.contains("javascript:alert(1)"))
        }
    }

    @Test
    fun renderDropsScriptElementsAndKeepsDatasetInert() = runBlocking {
        val glossary = """[{"type": "structured-content", "content": [
            {"tag": "script", "content": "alert(1)"},
            {"tag": "span", "data": {"onclick": "alert(1)"}, "content": "x"}
        ]}]"""
        val sb = StringBuilder()
        for (item in GlossaryHtmlRenderer.parseItems(glossary)) {
            GlossaryHtmlRenderer.renderGlossContent("D", item) { _, _ -> null }?.let { sb.append(it) }
        }
        val html = sb.toString()
        assertFalse(html.contains("<script"))
        // No executable handler attribute (the value only survives inertly
        // namespaced below); the text content renders.
        assertFalse(html.contains(" onclick="))
        assertTrue(html.contains("data-sc-onclick"))
        assertTrue(html.contains(">x<"))
    }

    @Test
    fun pageShipsOwnPatchScripts() {
        val html = runBlocking {
            ResultPageBuilder.build(
                listOf(sampleResult()),
                emptyMap(),
                { _, _ -> null },
                { title -> listOf(title) },
                darkMode = true,
                backgroundColor = "#1E1E1E",
                mediaLoader = { _, _ -> null }
            )
        }
        assertTrue(html.contains("window.mjPatchAnki"))
        assertTrue(html.contains("window.mjPatchAudio"))
        assertTrue(html.contains("data-entry=\"' + entry + '\""))
    }

    @Test
    fun ankiCardsNeverKeepScriptHrefs() = runBlocking {
        val source = listOf(
            java.io.File("app/src/main/assets/anki/default-field-templates.handlebars"),
            java.io.File("src/main/assets/anki/default-field-templates.handlebars")
        ).firstOrNull { it.isFile }?.readText()
            ?: throw AssertionError("default template asset not found")
        val engine = AnkiTemplateEngine()
        val entry = sampleResult().copy(
            term = sampleResult().term.copy(
                glossaries = arrayOf(
                    de.manhhao.hoshi.GlossaryEntry("D", linkGlossary("javascript:alert(1)"), "", "")
                )
            )
        )
        val build = buildTemplateData(entry, AnkiNoteContext(fullQuery = "x", sentence = "x"))
        val errors = mutableListOf<String>()
        val out = engine.renderField("{glossary}", source, build, errors)
        assertFalse(out.contains("javascript:"))
        assertTrue(out.contains("x"))
    }

    @Test
    fun byteCacheRoundTripsAndEvicts() = runBlocking {
        // Tiny cap forces eviction after two small files.
        val cache = AudioCache(tempFolder.newFolder("audio"), maxBytes = 20)
        val bytes1 = ByteArray(12) { 1 }
        val bytes2 = ByteArray(12) { 2 }
        cache.putBytes("https://x/1.mp3", bytes1)
        assertArrayEquals(bytes1, cache.getBytes("https://x/1.mp3"))
        cache.putBytes("https://x/2.mp3", bytes2)
        // Oldest evicted past the cap, newest kept.
        assertNull(cache.getBytes("https://x/1.mp3"))
        assertArrayEquals(bytes2, cache.getBytes("https://x/2.mp3"))
        assertNull(cache.getBytes("https://x/never.mp3"))
    }

    // ---- Audio settings (timeout + debug toggle) ----

    @Test
    fun audioTimeoutBoundsAreSane() {
        assertTrue(AudioManager.MIN_TIMEOUT_MS < AudioManager.DEFAULT_TIMEOUT_MS)
        assertTrue(AudioManager.DEFAULT_TIMEOUT_MS < AudioManager.MAX_TIMEOUT_MS)
        assertEquals(15_000, AudioManager.DEFAULT_TIMEOUT_MS)
    }

    @Test
    fun audioTimeoutCoercesToBounds() {
        assertEquals(AudioManager.MIN_TIMEOUT_MS, coerceAudioTimeoutMs(0))
        assertEquals(AudioManager.MIN_TIMEOUT_MS, coerceAudioTimeoutMs(-1000))
        assertEquals(AudioManager.MIN_TIMEOUT_MS, coerceAudioTimeoutMs(AudioManager.MIN_TIMEOUT_MS - 1))
        assertEquals(AudioManager.MIN_TIMEOUT_MS, coerceAudioTimeoutMs(AudioManager.MIN_TIMEOUT_MS))
        assertEquals(15_000, coerceAudioTimeoutMs(15_000))
        assertEquals(AudioManager.MAX_TIMEOUT_MS, coerceAudioTimeoutMs(AudioManager.MAX_TIMEOUT_MS))
        assertEquals(AudioManager.MAX_TIMEOUT_MS, coerceAudioTimeoutMs(AudioManager.MAX_TIMEOUT_MS + 1))
        assertEquals(AudioManager.MAX_TIMEOUT_MS, coerceAudioTimeoutMs(Int.MAX_VALUE))
    }

    @Test
    fun audioDebugButtonDefaultsOn() {
        // Preserves the previous always-on behaviour until toggled in Debug.
        assertTrue(AudioManager.DEFAULT_DEBUG_ENABLED)
    }

    @Test
    fun audioLookupDefaultsToSequentialPriority() {
        // Previous behaviour: one-by-one in priority order, first hit wins.
        assertFalse(AudioManager.DEFAULT_PARALLEL)
        assertTrue(AudioManager.DEFAULT_PARALLEL_PREFER_PRIORITY)
    }

    @Test
    fun mapParallelPreservesOrderAndOverlaps() = runBlocking {
        val startMs = System.currentTimeMillis()
        val results = mapParallel(listOf(1, 2, 3)) { i ->
            kotlinx.coroutines.delay(150)
            i * 10
        }
        val elapsedMs = System.currentTimeMillis() - startMs
        assertEquals(listOf(10, 20, 30), results)
        // Sequential would take >= 450ms; overlapped must stay well under.
        assertTrue("parallel took ${elapsedMs}ms", elapsedMs < 400)
    }

    @Test
    fun debugDurationsFormatCompactly() {
        assertEquals("0ms", AudioDebugPageBuilder.formatMs(0))
        assertEquals("850ms", AudioDebugPageBuilder.formatMs(850))
        assertEquals("1.0s", AudioDebugPageBuilder.formatMs(1000))
        assertEquals("8.4s", AudioDebugPageBuilder.formatMs(8430))
    }

    @Test
    fun debugPageShowsResolveTimes() {
        val html = AudioDebugPageBuilder.build(
            term = "ねこ", reading = "ねこ", entryIndex = 0,
            sources = listOf(
                AudioDebugPageBuilder.DebugSource(
                    AudioSourceType.JISHO, true,
                    listOf(AudioDownloader.AudioInfo("https://x/y.mp3")), null,
                    elapsedMs = 8430
                )
            ),
            darkMode = false, backgroundColor = "#ffffff", resolvedMs = 9100
        )
        // Per-source time rides in the count span (count text intact)…
        assertTrue(html.contains("1 recording · 8.4s"))
        // …and the total lands in the footer.
        assertTrue(html.contains("resolved in 9.1s (parallel)"))
    }

    @Test
    fun debugPageOmitsTimesWhenUnknown() {
        // Default elapsed/resolved (0 / null) render exactly the old page.
        val html = AudioDebugPageBuilder.build(
            term = "ねこ", reading = "ねこ", entryIndex = 0,
            sources = listOf(
                AudioDebugPageBuilder.DebugSource(AudioSourceType.JISHO, true, emptyList(), null)
            ),
            darkMode = false, backgroundColor = "#ffffff"
        )
        assertTrue(html.contains("no recordings"))
        assertFalse(html.contains("mj-dbg-time\">resolved"))
    }
}
